package com.craftora.order;

import com.craftora.order.model.Order;
import com.craftora.order.model.OrderOutbox;
import com.craftora.order.model.OrderPaymentStatus;
import com.craftora.order.model.OrderStatus;
import com.craftora.order.repository.CheckoutIdempotencyRepository;
import com.craftora.order.repository.OrderOutboxRepository;
import com.craftora.order.repository.OrderRepository;
import com.craftora.order.service.OrderOutboxWorker;
import com.craftora.order.service.OrderReconciliationService;
import com.craftora.order.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

@SpringBootTest(properties = {"order.outbox.poll-interval-ms=600000"})
class OrderPhase4FailureInjectionTests {

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderOutboxRepository orderOutboxRepository;

    @Autowired
    private CheckoutIdempotencyRepository checkoutIdempotencyRepository;

    @Autowired
    private OrderOutboxWorker orderOutboxWorker;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void setUp() {
        orderOutboxRepository.deleteAll();
        checkoutIdempotencyRepository.deleteAll();
        orderRepository.deleteAll();
    }

    @Test
    void test01_outboxAtomicity_transactionRollbackRollsBackOutbox() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        assertThrows(RuntimeException.class, () -> {
            tx.execute(status -> {
                Order order = new Order("Customer Atom", "atom@craftora.com", "Address 1", new BigDecimal("500.00"));
                order.setOrderStatus(OrderStatus.PAYMENT_PENDING);
                Order saved = orderRepository.save(order);

                OrderOutbox outbox = new OrderOutbox(
                        "outbox_atom_" + saved.getId(),
                        "INVENTORY_COMMIT",
                        String.valueOf(saved.getId()),
                        "{\"orderId\":" + saved.getId() + "}"
                );
                orderOutboxRepository.save(outbox);

                // Simulate failure before commit
                throw new RuntimeException("Simulated failure triggering rollback");
            });
        });

        // Verify neither Order nor OrderOutbox persisted
        assertTrue(orderRepository.findAll().isEmpty(), "Transaction rollback must roll back Order");
        assertTrue(orderOutboxRepository.findAll().isEmpty(), "Transaction rollback must roll back OrderOutbox event");
    }

    @Test
    void test02_workerLeaseRecovery_expiredClaimReclaimedByNextWorker() {
        OrderOutbox crashedEvent = new OrderOutbox(
                "evt_crashed_order_outbox",
                "INVENTORY_COMMIT",
                "8001",
                "{\"orderId\":8001,\"reservationIds\":[101]}"
        );
        crashedEvent.setStatus("PROCESSING");
        crashedEvent.setLockedAt(LocalDateTime.now().minusMinutes(5));
        crashedEvent.setLockExpiresAt(LocalDateTime.now().minusMinutes(4)); // Expired lease
        crashedEvent.setAttempts(1);
        orderOutboxRepository.save(crashedEvent);

        List<Long> claimed = orderOutboxWorker.claimEvents(10);
        assertTrue(claimed.contains(crashedEvent.getId()),
                "Worker must reclaim event whose lease expired after worker crash");

        OrderOutbox reloaded = orderOutboxRepository.findById(crashedEvent.getId()).orElseThrow();
        assertEquals("PROCESSING", reloaded.getStatus());
        assertEquals(2, reloaded.getAttempts());
        assertNotNull(reloaded.getLockExpiresAt());
        assertTrue(reloaded.getLockExpiresAt().isAfter(LocalDateTime.now()));
    }

    @Test
    void test03_concurrentWorkerClaims_noDoubleClaiming() throws Exception {
        for (int i = 1; i <= 20; i++) {
            OrderOutbox ev = new OrderOutbox(
                    "evt_order_conc_" + i,
                    "INVENTORY_COMMIT",
                    String.valueOf(7000 + i),
                    "{\"orderId\":" + (7000 + i) + "}"
            );
            orderOutboxRepository.save(ev);
        }

        ExecutorService executor = Executors.newFixedThreadPool(2);
        Future<List<Long>> future1 = executor.submit(() -> orderOutboxWorker.claimEvents(10));
        Future<List<Long>> future2 = executor.submit(() -> orderOutboxWorker.claimEvents(10));

        List<Long> claimed1 = future1.get(5, TimeUnit.SECONDS);
        List<Long> claimed2 = future2.get(5, TimeUnit.SECONDS);
        executor.shutdown();

        assertFalse(claimed1.isEmpty());
        assertFalse(claimed2.isEmpty());

        Set<Long> set1 = new HashSet<>(claimed1);
        for (Long id : claimed2) {
            assertFalse(set1.contains(id), "Double claim detected for id=" + id);
        }
        assertEquals(20, claimed1.size() + claimed2.size());
    }

    @Test
    void test04_lostHttpResponse_inventoryCommitTimeoutRollsBackWithGatewayTimeout() {
        RestClient.Builder invBuilder = RestClient.builder().baseUrl("http://localhost:8086");
        MockRestServiceServer invServer = MockRestServiceServer.bindTo(invBuilder).build();
        RestClient invClient = invBuilder.build();

        RestClient.Builder payBuilder = RestClient.builder().baseUrl("http://localhost:8085");
        RestClient payClient = payBuilder.build();

        OrderService customOrderService = new OrderService(
                orderRepository,
                checkoutIdempotencyRepository,
                orderOutboxRepository,
                invClient,
                payClient
        );

        Order order = new Order("Timeout Customer", "timeout@craftora.com", "Address 1", new BigDecimal("350.00"));
        order.setOrderStatus(OrderStatus.PAYMENT_PENDING);
        order.setPaymentStatus(OrderPaymentStatus.PENDING);
        order.setReservationIds("999");
        Order saved = orderRepository.save(order);

        // Simulate network timeout (lost response) on commit
        invServer.expect(requestTo("http://localhost:8086/api/inventory/reservations/999/commit"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withException(new java.net.SocketTimeoutException("Read timed out committing reservation")));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            customOrderService.confirmPayment(saved.getId(), "pay_timeout_1", "pay_ord_timeout_1", new BigDecimal("350.00"));
        });

        assertEquals(HttpStatus.GATEWAY_TIMEOUT, ex.getStatusCode());

        // Verify order is NOT marked CONFIRMED — remains PAYMENT_PENDING so webhook / outbox retry can safely retry
        Order reloaded = orderRepository.findById(saved.getId()).orElseThrow();
        assertEquals(OrderStatus.PAYMENT_PENDING, reloaded.getOrderStatus());
        assertEquals(OrderPaymentStatus.PENDING, reloaded.getPaymentStatus());

        invServer.verify();
    }

    @Test
    void test05_paymentSuccess_afterReservationExpiry_marksUnfulfillableRefundRequired() {
        RestClient.Builder invBuilder = RestClient.builder().baseUrl("http://localhost:8086");
        MockRestServiceServer invServer = MockRestServiceServer.bindTo(invBuilder).build();
        RestClient invClient = invBuilder.build();

        RestClient.Builder payBuilder = RestClient.builder().baseUrl("http://localhost:8085");
        RestClient payClient = payBuilder.build();

        OrderService customOrderService = new OrderService(
                orderRepository,
                checkoutIdempotencyRepository,
                orderOutboxRepository,
                invClient,
                payClient
        );

        Order order = new Order("Late Customer", "late@craftora.com", "Address 1", new BigDecimal("400.00"));
        order.setOrderStatus(OrderStatus.PAYMENT_PENDING);
        order.setPaymentStatus(OrderPaymentStatus.PENDING);
        order.setReservationIds("888");
        Order saved = orderRepository.save(order);

        // Reservation expired and stock was claimed by another customer -> returns 409 CONFLICT
        invServer.expect(requestTo("http://localhost:8086/api/inventory/reservations/888/commit"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.CONFLICT).body("{\"error\":\"Reservation expired and stock unavailable\"}"));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            customOrderService.confirmPayment(saved.getId(), "pay_late_1", "pay_ord_late_1", new BigDecimal("400.00"));
        });

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());

        // Verify order is placed into UNFULFILLABLE_REFUND_REQUIRED with REFUND_PENDING (never CONFIRMED)
        Order reloaded = orderRepository.findById(saved.getId()).orElseThrow();
        assertEquals(OrderStatus.UNFULFILLABLE_REFUND_REQUIRED, reloaded.getOrderStatus());
        assertEquals(OrderPaymentStatus.REFUND_PENDING, reloaded.getPaymentStatus());
        assertEquals("pay_late_1", reloaded.getPaymentTransactionId());

        invServer.verify();
    }

    @Test
    void test06_reconciliationService_autoConfirmsWhenPaymentReportsCompleted() {
        RestClient.Builder payBuilder = RestClient.builder().baseUrl("http://localhost:8085");
        MockRestServiceServer payServer = MockRestServiceServer.bindTo(payBuilder).build();
        RestClient payClient = payBuilder.build();

        RestClient.Builder invBuilder = RestClient.builder().baseUrl("http://localhost:8086");
        MockRestServiceServer invServer = MockRestServiceServer.bindTo(invBuilder).build();
        RestClient invClient = invBuilder.build();

        OrderService customOrderService = new OrderService(
                orderRepository,
                checkoutIdempotencyRepository,
                orderOutboxRepository,
                invClient,
                payClient
        );

        OrderReconciliationService reconciliationService = new OrderReconciliationService(
                orderRepository,
                customOrderService,
                payClient
        );

        Order order = new Order("Recon Customer", "recon@craftora.com", "Address 1", new BigDecimal("250.00"));
        order.setOrderStatus(OrderStatus.PAYMENT_PENDING);
        order.setPaymentStatus(OrderPaymentStatus.PENDING);
        order.setReservationIds("777");
        order.setCreatedAt(LocalDateTime.now().minusMinutes(5)); // Older than 2 min cutoff
        Order saved = orderRepository.save(order);

        // Payment service reports COMPLETED
        payServer.expect(requestTo("http://localhost:8085/api/payments/order/" + saved.getId() + "/status"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"status\":\"COMPLETED\",\"paymentId\":\"pay_recon_99\",\"paymentOrderId\":\"po_recon_99\",\"amount\":250.00}", MediaType.APPLICATION_JSON));

        // Inventory commit succeeds
        invServer.expect(requestTo("http://localhost:8086/api/inventory/reservations/777/commit"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"status\":\"COMMITTED\"}", MediaType.APPLICATION_JSON));

        int reconciled = reconciliationService.reconcilePendingOrders();
        assertEquals(1, reconciled);

        Order reloaded = orderRepository.findById(saved.getId()).orElseThrow();
        assertEquals(OrderStatus.CONFIRMED, reloaded.getOrderStatus());
        assertEquals(OrderPaymentStatus.PAID, reloaded.getPaymentStatus());

        payServer.verify();
        invServer.verify();

        // Repeated run is a complete no-op (idempotent)
        int repeatReconciled = reconciliationService.reconcilePendingOrders();
        assertEquals(0, repeatReconciled, "Repeated reconciliation run must find 0 pending orders");
    }
}
