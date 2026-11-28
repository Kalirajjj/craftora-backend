package com.craftora.order;

import com.craftora.order.model.*;
import com.craftora.order.repository.CheckoutIdempotencyRepository;
import com.craftora.order.repository.OrderRepository;
import com.craftora.order.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

@SpringBootTest
class OrderTimeoutHardeningTests {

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
    void test1_restClientTimeoutConfiguration_connectAndReadTimeouts() throws Exception {
        ClientHttpRequestFactory factory = OrderService.createClientHttpRequestFactory();
        assertInstanceOf(SimpleClientHttpRequestFactory.class, factory);

        Field connectField = SimpleClientHttpRequestFactory.class.getDeclaredField("connectTimeout");
        connectField.setAccessible(true);
        int connectTimeout = (int) connectField.get(factory);
        assertEquals(3000, connectTimeout, "Connection timeout must be 3 seconds (3000ms)");

        Field readField = SimpleClientHttpRequestFactory.class.getDeclaredField("readTimeout");
        readField.setAccessible(true);
        int readTimeout = (int) readField.get(factory);
        assertEquals(5000, readTimeout, "Read timeout must be 5 seconds (5000ms)");
    }

    @Test
    void test2_inventoryReservation_timeout_rollsBackAndReturnsGatewayTimeout() {
        // Inventory reservation times out
        inventoryMockServer.expect(requestTo("http://localhost:8086/api/inventory/reserve"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(request -> {
                    throw new ResourceAccessException("Read timed out", new SocketTimeoutException("Read timed out"));
                });

        // Compensating release for orderId must be triggered to prevent orphan reservation
        inventoryMockServer.expect(requestTo(org.hamcrest.Matchers.startsWith("http://localhost:8086/api/inventory/release-reservation/")))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withSuccess());

        CheckoutRequestDto req = new CheckoutRequestDto();

        req.setCustomerPhone("9876543210");
        req.setCustomerName("Timeout User");
        req.setCustomerEmail("timeout@craftora3d.com");
        req.setShippingAddress("123 Socket Lane");
        req.setItems(List.of(new CheckoutRequestDto.CheckoutItemDto(10L, 2, new BigDecimal("150.00"))));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            orderService.checkout(req, null, "timeout@craftora3d.com", 1L);
        });

        assertEquals(HttpStatus.GATEWAY_TIMEOUT, ex.getStatusCode());
        assertTrue(ex.getReason().contains("Inventory service timed out"));

        List<Order> orders = orderRepository.findAll();
        assertEquals(1, orders.size());
        Order saved = orders.get(0);
        assertEquals(OrderStatus.CANCELLED, saved.getOrderStatus());
        assertEquals(OrderPaymentStatus.FAILED, saved.getPaymentStatus());

        inventoryMockServer.verify();
    }

    @Test
    void test3_paymentOrderCreation_timeout_retriesIdempotentlyAndSucceeds() {
        // 1. Inventory reservation succeeds
        inventoryMockServer.expect(requestTo("http://localhost:8086/api/inventory/reserve"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.CREATED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"id\":601,\"orderId\":1,\"productId\":10,\"quantity\":1,\"status\":\"RESERVED\"}"));

        // 2. Payment creation attempt 1 times out
        paymentMockServer.expect(requestTo("http://localhost:8085/api/payments/create-order"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(request -> {
                    throw new ResourceAccessException("Read timed out", new SocketTimeoutException("Read timed out"));
                });

        // 3. Payment creation attempt 2 succeeds with idempotent response
        paymentMockServer.expect(requestTo("http://localhost:8085/api/payments/create-order"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.CREATED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"id\":55,\"paymentOrderId\":\"order_rzp_retry_ok\",\"amount\":200.00,\"status\":\"PENDING\"}"));

        CheckoutRequestDto req = new CheckoutRequestDto();

        req.setCustomerPhone("9876543210");
        req.setCustomerName("Retry Customer");
        req.setCustomerEmail("retry@craftora3d.com");
        req.setShippingAddress("456 Retry Blvd");
        req.setItems(List.of(new CheckoutRequestDto.CheckoutItemDto(10L, 1, new BigDecimal("200.00"))));

        CheckoutResponseDto response = orderService.checkout(req, "idem_retry_test", "retry@craftora3d.com", 2L);

        assertNotNull(response);
        assertEquals("order_rzp_retry_ok", response.getPaymentOrderId());
        assertEquals(OrderStatus.PAYMENT_PENDING, response.getOrderStatus());

        Order saved = orderRepository.findById(response.getOrderId()).orElseThrow();
        assertEquals("order_rzp_retry_ok", saved.getPaymentOrderId());
        assertEquals(OrderStatus.PAYMENT_PENDING, saved.getOrderStatus());

        inventoryMockServer.verify();
        paymentMockServer.verify();
    }

    @Test
    void test4_paymentOrderCreation_exhaustedTimeout_rollsBackAndReleasesReservations() {
        // 1. Inventory reservation succeeds
        inventoryMockServer.expect(requestTo("http://localhost:8086/api/inventory/reserve"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.CREATED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"id\":602,\"orderId\":1,\"productId\":10,\"quantity\":2,\"status\":\"RESERVED\"}"));

        // 2. Payment creation attempt 1 times out
        paymentMockServer.expect(requestTo("http://localhost:8085/api/payments/create-order"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(request -> {
                    throw new ResourceAccessException("Connection timed out");
                });

        // 3. Payment creation attempt 2 also times out
        paymentMockServer.expect(requestTo("http://localhost:8085/api/payments/create-order"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(request -> {
                    throw new ResourceAccessException("Connection timed out");
                });

        // 4. Compensating release must release acquired reservation 602
        inventoryMockServer.expect(requestTo("http://localhost:8086/api/inventory/reservations/602/release"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withSuccess());

        CheckoutRequestDto req = new CheckoutRequestDto();

        req.setCustomerPhone("9876543210");
        req.setCustomerName("Failed Payment User");
        req.setCustomerEmail("failpay@craftora3d.com");
        req.setShippingAddress("789 Downstream St");
        req.setItems(List.of(new CheckoutRequestDto.CheckoutItemDto(10L, 2, new BigDecimal("100.00"))));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            orderService.checkout(req, null, "failpay@craftora3d.com", 3L);
        });

        assertEquals(HttpStatus.GATEWAY_TIMEOUT, ex.getStatusCode());

        List<Order> orders = orderRepository.findAll();
        assertEquals(1, orders.size());
        assertEquals(OrderStatus.PAYMENT_FAILED, orders.get(0).getOrderStatus());

        inventoryMockServer.verify();
        paymentMockServer.verify();
    }

    @Test
    void test5_inventoryCommit_timeout_throwsGatewayTimeout_preservesReservationsAndAllowsRetry() {
        Order order = new Order("Commit Tester", "committer@craftora3d.com", "12 Commit Way", new BigDecimal("500.00"));
        order.setOrderStatus(OrderStatus.PAYMENT_PENDING);
        order.setPaymentStatus(OrderPaymentStatus.PENDING);
        order.setPaymentOrderId("order_rzp_commit_test");
        order.setReservationIds("701");
        Order savedOrder = orderRepository.save(order);

        // First attempt to commit reservation 701 times out
        inventoryMockServer.expect(requestTo("http://localhost:8086/api/inventory/reservations/701/commit"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(request -> {
                    throw new ResourceAccessException("Read timed out committing reservation");
                });

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            orderService.confirmPayment(savedOrder.getId(), "pay_txn_1", "order_rzp_commit_test", new BigDecimal("500.00"));
        });

        assertEquals(HttpStatus.GATEWAY_TIMEOUT, ex.getStatusCode());

        // Order remains in PAYMENT_PENDING without marking FAILED or releasing reservations
        Order unconfirmed = orderRepository.findById(savedOrder.getId()).orElseThrow();
        assertNotEquals(OrderStatus.PAYMENT_FAILED, unconfirmed.getOrderStatus());
        assertNotEquals(OrderPaymentStatus.FAILED, unconfirmed.getPaymentStatus());
        assertEquals("701", unconfirmed.getReservationIds(), "Reservations must remain preserved");

        inventoryMockServer.verify();

        // Second attempt (retry from webhook) succeeds
        inventoryMockServer.reset();
        inventoryMockServer.expect(requestTo("http://localhost:8086/api/inventory/reservations/701/commit"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withSuccess());

        Order confirmedOrder = orderService.confirmPayment(savedOrder.getId(), "pay_txn_1", "order_rzp_commit_test", new BigDecimal("500.00"));

        assertEquals(OrderStatus.CONFIRMED, confirmedOrder.getOrderStatus());
        assertEquals(OrderPaymentStatus.PAID, confirmedOrder.getPaymentStatus());
        assertEquals("pay_txn_1", confirmedOrder.getPaymentTransactionId());

        inventoryMockServer.verify();
    }

    @Test
    void test6_duplicateCheckoutRequestFollowingTimeout_usesExistingIdempotencyRecord() {
        String idempotencyKey = "idem_timeout_recovery_" + UUID.randomUUID();

        // 1. Initial checkout succeeds after retry
        inventoryMockServer.expect(requestTo("http://localhost:8086/api/inventory/reserve"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.CREATED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"id\":801,\"orderId\":1,\"productId\":10,\"quantity\":1,\"status\":\"RESERVED\"}"));

        paymentMockServer.expect(requestTo("http://localhost:8085/api/payments/create-order"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(request -> {
                    throw new ResourceAccessException("Read timed out");
                });

        paymentMockServer.expect(requestTo("http://localhost:8085/api/payments/create-order"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.CREATED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"id\":88,\"paymentOrderId\":\"order_rzp_idempotent_1\",\"amount\":350.00,\"status\":\"PENDING\"}"));

        CheckoutRequestDto req = new CheckoutRequestDto();

        req.setCustomerPhone("9876543210");
        req.setCustomerName("Idem Customer");
        req.setCustomerEmail("idem@craftora3d.com");
        req.setShippingAddress("999 Safe Lane");
        req.setItems(List.of(new CheckoutRequestDto.CheckoutItemDto(10L, 1, new BigDecimal("350.00"))));

        CheckoutResponseDto firstResp = orderService.checkout(req, idempotencyKey, "idem@craftora3d.com", 5L);
        assertNotNull(firstResp);
        assertEquals("order_rzp_idempotent_1", firstResp.getPaymentOrderId());

        inventoryMockServer.verify();
        paymentMockServer.verify();

        // 2. Duplicate checkout request with same key should return cached response without hitting downstream services
        CheckoutResponseDto secondResp = orderService.checkout(req, idempotencyKey, "idem@craftora3d.com", 5L);
        assertEquals(firstResp.getOrderId(), secondResp.getOrderId());
        assertEquals(firstResp.getPaymentOrderId(), secondResp.getPaymentOrderId());
        assertEquals(firstResp.getOrderStatus(), secondResp.getOrderStatus());
    }
}
