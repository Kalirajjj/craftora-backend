package com.craftora.order;

import com.craftora.order.model.*;
import com.craftora.order.repository.CheckoutIdempotencyRepository;
import com.craftora.order.repository.OrderRepository;
import com.craftora.order.service.OrderService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

@SpringBootTest
class OrderLifecycleAndConcurrencyTests {

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private CheckoutIdempotencyRepository checkoutIdempotencyRepository;

    private OrderService orderService;
    @Autowired
    private com.craftora.order.service.OfferService offerService;

    private MockRestServiceServer inventoryMockServer;
    private MockRestServiceServer paymentMockServer;

    @BeforeEach
    void setUp() {
        checkoutIdempotencyRepository.deleteAll();
        orderRepository.deleteAll();

        RestClient.Builder invBuilder = RestClient.builder().baseUrl("http://localhost:8086");
        inventoryMockServer = MockRestServiceServer.bindTo(invBuilder).build();

        RestClient.Builder payBuilder = RestClient.builder().baseUrl("http://localhost:8085");
        paymentMockServer = MockRestServiceServer.bindTo(payBuilder).build();

        orderService = new OrderService(
                orderRepository,
                checkoutIdempotencyRepository,
                invBuilder.build(),
                payBuilder.build()
        );
        // Checkout prices come from product-service; use a test catalogue
        orderService.setPricingDependencies(TestProductCatalog.client(), offerService);
    }

    @Test
    void test1_orderStateTransitionsValidation() {
        // Valid transitions
        assertTrue(OrderStatus.canTransition(OrderStatus.PENDING, OrderStatus.INVENTORY_RESERVED));
        assertTrue(OrderStatus.canTransition(OrderStatus.INVENTORY_RESERVED, OrderStatus.PAYMENT_PENDING));
        assertTrue(OrderStatus.canTransition(OrderStatus.PAYMENT_PENDING, OrderStatus.CONFIRMED));
        assertTrue(OrderStatus.canTransition(OrderStatus.PAYMENT_PENDING, OrderStatus.PAYMENT_FAILED));
        assertTrue(OrderStatus.canTransition(OrderStatus.PAYMENT_PENDING, OrderStatus.EXPIRED));
        assertTrue(OrderStatus.canTransition(OrderStatus.PAYMENT_PENDING, OrderStatus.CANCELLED));

        // Terminal & forbidden transitions
        assertFalse(OrderStatus.canTransition(OrderStatus.CONFIRMED, OrderStatus.PAYMENT_PENDING));
        assertFalse(OrderStatus.canTransition(OrderStatus.EXPIRED, OrderStatus.CONFIRMED));
        assertFalse(OrderStatus.canTransition(OrderStatus.CANCELLED, OrderStatus.CONFIRMED));
    }

    @Test
    void test2_paymentAmountMismatchRejection() {
        Order order = new Order("Customer A", "customer@example.com", "Address 1", new BigDecimal("1500.00"));
        order.setOrderStatus(OrderStatus.PAYMENT_PENDING);
        order.setPaymentStatus(OrderPaymentStatus.PENDING);
        order = orderRepository.save(order);

        Long orderId = order.getId();

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            orderService.confirmPayment(orderId, "pay_xyz", "pay_order_123", new BigDecimal("10.00")); // Tampered amount
        });

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertTrue(ex.getReason().contains("Payment amount mismatch"));

        Order reloaded = orderRepository.findById(orderId).orElseThrow();
        assertEquals(OrderStatus.PAYMENT_PENDING, reloaded.getOrderStatus());
    }

    @Test
    void test3_paymentConfirmationUpdatesStatusAndCommits() {
        Order order = new Order("Customer B", "customerB@example.com", "Address 2", new BigDecimal("750.00"));
        order.setOrderStatus(OrderStatus.PAYMENT_PENDING);
        order.setPaymentStatus(OrderPaymentStatus.PENDING);
        order.setReservationIds("101,102");
        order = orderRepository.save(order);

        inventoryMockServer.expect(requestTo("http://localhost:8086/api/inventory/reservations/101/commit"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withSuccess());

        inventoryMockServer.expect(requestTo("http://localhost:8086/api/inventory/reservations/102/commit"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withSuccess());

        orderService.confirmPayment(order.getId(), "pay_valid_1", "pay_ord_1", new BigDecimal("750.00"));

        Order updated = orderRepository.findById(order.getId()).orElseThrow();
        assertEquals(OrderStatus.CONFIRMED, updated.getOrderStatus());
        assertEquals(OrderPaymentStatus.PAID, updated.getPaymentStatus());
        assertEquals("pay_valid_1", updated.getPaymentTransactionId());
        assertEquals("pay_ord_1", updated.getPaymentOrderId());

        inventoryMockServer.verify();
    }

    @Test
    void test4_duplicatePaymentConfirmationIsIdempotent() {
        Order order = new Order("Customer C", "customerC@example.com", "Address 3", new BigDecimal("500.00"));
        order.setOrderStatus(OrderStatus.CONFIRMED);
        order.setPaymentStatus(OrderPaymentStatus.PAID);
        Order saved = orderRepository.save(order);

        // Second confirmation call
        assertDoesNotThrow(() -> orderService.confirmPayment(saved.getId(), "pay_dup_conf", "pay_ord_dup", new BigDecimal("500.00")));

        Order reloaded = orderRepository.findById(saved.getId()).orElseThrow();
        assertEquals(OrderStatus.CONFIRMED, reloaded.getOrderStatus());
        assertEquals(OrderPaymentStatus.PAID, reloaded.getPaymentStatus());
    }

    @Test
    void test5_paymentFailureReleasesReservationsAndMarksFailed() {
        Order order = new Order("Customer D", "customerD@example.com", "Address 4", new BigDecimal("1200.00"));
        order.setOrderStatus(OrderStatus.PAYMENT_PENDING);
        order.setPaymentStatus(OrderPaymentStatus.PENDING);
        order.setReservationIds("201");
        order = orderRepository.save(order);

        inventoryMockServer.expect(requestTo("http://localhost:8086/api/inventory/reservations/201/release"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withSuccess());

        orderService.failPayment(order.getId(), "Insufficient funds");

        Order updated = orderRepository.findById(order.getId()).orElseThrow();
        assertEquals(OrderStatus.PAYMENT_FAILED, updated.getOrderStatus());
        assertEquals(OrderPaymentStatus.FAILED, updated.getPaymentStatus());

        inventoryMockServer.verify();
    }

    @Test
    void test6_orderExpiryReleasesReservationsAndMarksExpired() {
        Order order = new Order("Customer E", "customerE@example.com", "Address 5", new BigDecimal("900.00"));
        order.setOrderStatus(OrderStatus.PAYMENT_PENDING);
        order.setPaymentStatus(OrderPaymentStatus.PENDING);
        order.setReservationIds("301");
        order = orderRepository.save(order);

        inventoryMockServer.expect(requestTo("http://localhost:8086/api/inventory/reservations/301/release"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withSuccess());

        orderService.expireOrder(order.getId());

        Order updated = orderRepository.findById(order.getId()).orElseThrow();
        assertEquals(OrderStatus.EXPIRED, updated.getOrderStatus());
        assertEquals(OrderPaymentStatus.EXPIRED, updated.getPaymentStatus());

        inventoryMockServer.verify();
    }

    @Test
    void test7_checkoutIdempotencyWithSameKeyReturnsSameOrder() {
        String idemKey = "idem_" + UUID.randomUUID().toString().substring(0, 8);

        inventoryMockServer.expect(requestTo("http://localhost:8086/api/inventory/reserve"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withSuccess("{\"id\":101,\"status\":\"RESERVED\"}", MediaType.APPLICATION_JSON));

        paymentMockServer.expect(requestTo("http://localhost:8085/api/payments/create-order"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withSuccess("{\"paymentOrderId\":\"order_rzp_mock1\",\"amount\":450.00,\"currency\":\"INR\",\"provider\":\"RAZORPAY\"}", MediaType.APPLICATION_JSON));

        CheckoutRequestDto req = new CheckoutRequestDto();

        req.setCustomerPhone("9876543210");
        req.setCustomerName("David");
        req.setCustomerEmail("david@example.com");
        req.setShippingAddress("789 Craft St");
        req.setItems(List.of(new CheckoutRequestDto.CheckoutItemDto(1L, 1, new BigDecimal("450.00"))));

        // First checkout
        CheckoutResponseDto res1 = orderService.checkout(req, idemKey, "david@example.com", 1L);
        assertNotNull(res1);
        assertEquals(OrderStatus.PAYMENT_PENDING, res1.getOrderStatus());

        // Second checkout with identical idempotency key (no new inventory/payment calls made)
        CheckoutResponseDto res2 = orderService.checkout(req, idemKey, "david@example.com", 1L);
        assertNotNull(res2);
        assertEquals(res1.getOrderId(), res2.getOrderId());
        assertEquals(res1.getPaymentOrderId(), res2.getPaymentOrderId());

        // Verify only ONE order in database
        assertEquals(1, orderRepository.findAll().size());
    }

    @Test
    void test8_concurrentDuplicateCheckoutsWithSameKey() throws Exception {
        String idemKey = "idem_conc_" + UUID.randomUUID().toString().substring(0, 8);

        inventoryMockServer.expect(requestTo("http://localhost:8086/api/inventory/reserve"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withSuccess("{\"id\":202,\"status\":\"RESERVED\"}", MediaType.APPLICATION_JSON));

        paymentMockServer.expect(requestTo("http://localhost:8085/api/payments/create-order"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withSuccess("{\"paymentOrderId\":\"order_rzp_conc1\",\"amount\":600.00,\"currency\":\"INR\",\"provider\":\"RAZORPAY\"}", MediaType.APPLICATION_JSON));

        CheckoutRequestDto req = new CheckoutRequestDto();

        req.setCustomerPhone("9876543210");
        req.setCustomerName("Eve");
        req.setCustomerEmail("eve@example.com");
        req.setShippingAddress("999 Willow Rd");
        req.setItems(List.of(new CheckoutRequestDto.CheckoutItemDto(2L, 2, new BigDecimal("300.00"))));

        int concurrency = 2;
        ExecutorService executor = Executors.newFixedThreadPool(concurrency);
        CountDownLatch readyLatch = new CountDownLatch(concurrency);
        CountDownLatch startLatch = new CountDownLatch(1);

        AtomicInteger successCount = new AtomicInteger(0);
        List<CheckoutResponseDto> responses = Collections.synchronizedList(new java.util.ArrayList<>());

        for (int i = 0; i < concurrency; i++) {
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    CheckoutResponseDto res = orderService.checkout(req, idemKey, "eve@example.com", 2L);
                    responses.add(res);
                    successCount.incrementAndGet();
                } catch (Exception e) {
                    // ignore
                }
            });
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();

        executor.shutdown();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));

        assertEquals(2, successCount.get());
        assertEquals(1, orderRepository.findAll().size(), "Only ONE order must be created in the database");
        assertEquals(responses.get(0).getOrderId(), responses.get(1).getOrderId(), "Both responses must return identical orderId");
    }

    @Test
    void test9_failureInjection_orderCreated_inventoryReservationFails() {
        inventoryMockServer.expect(requestTo("http://localhost:8086/api/inventory/reserve"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.CONFLICT).body("{\"error\":\"Insufficient available stock\"}"));

        CheckoutRequestDto req = new CheckoutRequestDto();

        req.setCustomerPhone("9876543210");
        req.setCustomerName("Failure Tester A");
        req.setCustomerEmail("failA@example.com");
        req.setShippingAddress("123 Error Lane");
        req.setItems(List.of(new CheckoutRequestDto.CheckoutItemDto(99L, 5, new BigDecimal("100.00"))));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            orderService.checkout(req, null, "failA@example.com", 10L);
        });

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());

        List<Order> orders = orderRepository.findAll();
        assertEquals(1, orders.size());
        Order failedOrder = orders.get(0);
        assertEquals(OrderStatus.CANCELLED, failedOrder.getOrderStatus(), "Order must be CANCELLED, not PAYMENT_PENDING");
        assertEquals(OrderPaymentStatus.FAILED, failedOrder.getPaymentStatus());
        assertNull(failedOrder.getPaymentOrderId(), "Payment order must not have been created");

        inventoryMockServer.verify();
        paymentMockServer.verify();
    }

    @Test
    void test10_failureInjection_inventoryReserved_paymentCreationFails() {
        inventoryMockServer.expect(requestTo("http://localhost:8086/api/inventory/reserve"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withSuccess("{\"id\":777,\"status\":\"RESERVED\"}", MediaType.APPLICATION_JSON));

        // Payment gateway returns 502 Bad Gateway
        paymentMockServer.expect(requestTo("http://localhost:8085/api/payments/create-order"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.BAD_GATEWAY).body("{\"error\":\"Payment provider unavailable\"}"));

        // Compensating transaction must release reservation 777
        inventoryMockServer.expect(requestTo("http://localhost:8086/api/inventory/reservations/777/release"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withSuccess());

        CheckoutRequestDto req = new CheckoutRequestDto();

        req.setCustomerPhone("9876543210");
        req.setCustomerName("Failure Tester B");
        req.setCustomerEmail("failB@example.com");
        req.setShippingAddress("456 Rollback Rd");
        req.setItems(List.of(new CheckoutRequestDto.CheckoutItemDto(88L, 2, new BigDecimal("250.00"))));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            orderService.checkout(req, null, "failB@example.com", 11L);
        });

        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatusCode());

        List<Order> orders = orderRepository.findAll();
        assertEquals(1, orders.size());
        Order rolledBackOrder = orders.get(0);
        assertEquals(OrderStatus.PAYMENT_FAILED, rolledBackOrder.getOrderStatus());
        assertEquals(OrderPaymentStatus.FAILED, rolledBackOrder.getPaymentStatus());
        assertNull(rolledBackOrder.getPaymentOrderId());

        inventoryMockServer.verify();
        paymentMockServer.verify();
    }

    @Test
    void test11_failureInjection_paymentCommitRaceWithReservationExpiry() {
        Order order = new Order("Customer Race", "race@example.com", "Address 99", new BigDecimal("300.00"));
        order.setOrderStatus(OrderStatus.PAYMENT_PENDING);
        order.setPaymentStatus(OrderPaymentStatus.PENDING);
        order.setReservationIds("888");
        Order saved = orderRepository.save(order);

        // Inventory commit returns 409 Conflict because reservation expired
        inventoryMockServer.expect(requestTo("http://localhost:8086/api/inventory/reservations/888/commit"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.CONFLICT).body("{\"error\":\"Cannot commit reservation because status is EXPIRED\"}"));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            orderService.confirmPayment(saved.getId(), "pay_late_1", "pay_ord_late_1", new BigDecimal("300.00"));
        });

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());

        Order reloaded = orderRepository.findById(saved.getId()).orElseThrow();
        assertEquals(OrderStatus.UNFULFILLABLE_REFUND_REQUIRED, reloaded.getOrderStatus(), "Order must be marked UNFULFILLABLE_REFUND_REQUIRED, never CONFIRMED");
        assertEquals(OrderPaymentStatus.REFUND_PENDING, reloaded.getPaymentStatus());

        inventoryMockServer.verify();
    }

    @Test
    void test12_amountTamperingMatrix() {
        Order order = new Order("Customer Tamper", "tamper@example.com", "Address 100", new BigDecimal("100.00"));
        order.setOrderStatus(OrderStatus.PAYMENT_PENDING);
        order.setPaymentStatus(OrderPaymentStatus.PENDING);
        Order saved = orderRepository.save(order);
        Long id = saved.getId();

        // 99.00
        assertThrows(ResponseStatusException.class, () ->
                orderService.confirmPayment(id, "p1", "po1", new BigDecimal("99.00")));

        // 101.00
        assertThrows(ResponseStatusException.class, () ->
                orderService.confirmPayment(id, "p2", "po2", new BigDecimal("101.00")));

        // 0.00
        assertThrows(ResponseStatusException.class, () ->
                orderService.confirmPayment(id, "p3", "po3", BigDecimal.ZERO));

        // Negative amount
        assertThrows(ResponseStatusException.class, () ->
                orderService.confirmPayment(id, "p4", "po4", new BigDecimal("-50.00")));

        Order reloaded = orderRepository.findById(id).orElseThrow();
        assertEquals(OrderStatus.PAYMENT_PENDING, reloaded.getOrderStatus());
    }

    @Test
    void test13_invalidProductIdRejectionMatrix() {
        CheckoutRequestDto reqNullId = new CheckoutRequestDto(
                "Customer Valid", "test@example.com", "Address 1", new BigDecimal("100.00"),
                List.of(new CheckoutRequestDto.CheckoutItemDto(null, 1, new BigDecimal("100.00")))
        );
        reqNullId.setCustomerPhone("9876543210");
        ResponseStatusException exNull = assertThrows(ResponseStatusException.class, () ->
                orderService.checkout(reqNullId, UUID.randomUUID().toString(), "test@example.com", 1L));
        assertEquals(HttpStatus.BAD_REQUEST, exNull.getStatusCode());

        CheckoutRequestDto reqZeroId = new CheckoutRequestDto(
                "Customer Valid", "test@example.com", "Address 1", new BigDecimal("100.00"),
                List.of(new CheckoutRequestDto.CheckoutItemDto(0L, 1, new BigDecimal("100.00")))
        );

        reqZeroId.setCustomerPhone("9876543210");
        ResponseStatusException exZero = assertThrows(ResponseStatusException.class, () ->
                orderService.checkout(reqZeroId, UUID.randomUUID().toString(), "test@example.com", 1L));
        assertEquals(HttpStatus.BAD_REQUEST, exZero.getStatusCode());

        CheckoutRequestDto reqNegId = new CheckoutRequestDto(
                "Customer Valid", "test@example.com", "Address 1", new BigDecimal("100.00"),
                List.of(new CheckoutRequestDto.CheckoutItemDto(-10L, 1, new BigDecimal("100.00")))
        );

        reqNegId.setCustomerPhone("9876543210");
        ResponseStatusException exNeg = assertThrows(ResponseStatusException.class, () ->
                orderService.checkout(reqNegId, UUID.randomUUID().toString(), "test@example.com", 1L));
        assertEquals(HttpStatus.BAD_REQUEST, exNeg.getStatusCode());
    }
}
