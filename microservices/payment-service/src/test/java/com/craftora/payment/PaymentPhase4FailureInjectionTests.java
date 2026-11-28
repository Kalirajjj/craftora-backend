package com.craftora.payment;

import com.craftora.payment.model.CreatePaymentOrderDto;
import com.craftora.payment.model.PaymentOrderResponseDto;
import com.craftora.payment.model.PaymentOutbox;
import com.craftora.payment.model.PaymentStatus;
import com.craftora.payment.model.PaymentTransaction;
import com.craftora.payment.repository.PaymentEventRepository;
import com.craftora.payment.repository.PaymentOutboxRepository;
import com.craftora.payment.repository.PaymentTransactionRepository;
import com.craftora.payment.service.PaymentOutboxWorker;
import com.craftora.payment.service.PaymentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class PaymentPhase4FailureInjectionTests {

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private PaymentTransactionRepository paymentTransactionRepository;

    @Autowired
    private PaymentEventRepository paymentEventRepository;

    @Autowired
    private PaymentOutboxRepository paymentOutboxRepository;

    @Autowired
    private PaymentOutboxWorker paymentOutboxWorker;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Value("${payment.webhook.secret:craftora_webhook_secret_dev}")
    private String webhookSecret;

    @BeforeEach
    void setUp() {
        paymentOutboxRepository.deleteAll();
        paymentEventRepository.deleteAll();
        paymentTransactionRepository.deleteAll();
    }

    private String calculateSignature(byte[] payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] hash = mac.doFinal(payload);
        StringBuilder sb = new StringBuilder();
        for (byte b : hash) {
            String hex = Integer.toHexString(0xff & b);
            if (hex.length() == 1) sb.append('0');
            sb.append(hex);
        }
        return sb.toString();
    }

    @Test
    void test01_outboxAtomicity_transactionRollbackRollsBackOutbox() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        assertThrows(RuntimeException.class, () -> {
            tx.execute(status -> {
                PaymentTransaction transaction = new PaymentTransaction(
                        9001L,
                        1L,
                        new BigDecimal("500.00"),
                        "INR",
                        "order_rzp_atom_test",
                        "RAZORPAY"
                );
                transaction.setStatus(PaymentStatus.PENDING);
                paymentTransactionRepository.save(transaction);

                PaymentOutbox outbox = new PaymentOutbox(
                        "outbox_atom_test",
                        "PAYMENT_CONFIRMED",
                        "9001",
                        "{\"amount\":500.00}"
                );
                paymentOutboxRepository.save(outbox);

                // Simulate business exception before transaction commits
                throw new RuntimeException("Simulated failure triggering rollback");
            });
        });

        // Verify that transaction rollback rolled back BOTH the business state and the outbox event
        assertTrue(paymentTransactionRepository.findByOrderId(9001L).isEmpty(),
                "Transaction rollback must remove PaymentTransaction");
        assertTrue(paymentOutboxRepository.findByEventId("outbox_atom_test").isEmpty(),
                "Transaction rollback must remove PaymentOutbox event");
    }

    @Test
    void test02_workerLeaseRecovery_expiredClaimReclaimedByNextWorker() {
        // Create an event that was claimed by a crashed worker 5 minutes ago (lease expired)
        PaymentOutbox crashedEvent = new PaymentOutbox(
                "evt_crashed_worker",
                "PAYMENT_CONFIRMED",
                "9002",
                "{\"paymentId\":\"pay_crash_1\",\"amount\":450.00}"
        );
        crashedEvent.setStatus("PROCESSING");
        crashedEvent.setLockedAt(LocalDateTime.now().minusMinutes(5));
        crashedEvent.setLockExpiresAt(LocalDateTime.now().minusMinutes(4)); // expired lease!
        crashedEvent.setAttempts(1);
        paymentOutboxRepository.save(crashedEvent);

        // Next worker claims events
        List<Long> claimed = paymentOutboxWorker.claimEvents(10);
        assertTrue(claimed.contains(crashedEvent.getId()),
                "Worker must reclaim event whose lease expired after worker crash");

        PaymentOutbox reloaded = paymentOutboxRepository.findById(crashedEvent.getId()).orElseThrow();
        assertEquals("PROCESSING", reloaded.getStatus());
        assertEquals(2, reloaded.getAttempts());
        assertNotNull(reloaded.getLockExpiresAt());
        assertTrue(reloaded.getLockExpiresAt().isAfter(LocalDateTime.now()));
    }

    @Test
    void test03_concurrentWorkerClaims_noDoubleClaiming() throws Exception {
        // Insert 20 pending events
        for (int i = 1; i <= 20; i++) {
            PaymentOutbox ev = new PaymentOutbox(
                    "evt_conc_" + i,
                    "PAYMENT_CONFIRMED",
                    String.valueOf(1000 + i),
                    "{\"amount\":100.00}"
            );
            paymentOutboxRepository.save(ev);
        }

        ExecutorService executor = Executors.newFixedThreadPool(2);
        Future<List<Long>> claimFuture1 = executor.submit(() -> paymentOutboxWorker.claimEvents(10));
        Future<List<Long>> claimFuture2 = executor.submit(() -> paymentOutboxWorker.claimEvents(10));

        List<Long> claimed1 = claimFuture1.get(5, TimeUnit.SECONDS);
        List<Long> claimed2 = claimFuture2.get(5, TimeUnit.SECONDS);
        executor.shutdown();

        assertFalse(claimed1.isEmpty(), "Worker 1 should claim events");
        assertFalse(claimed2.isEmpty(), "Worker 2 should claim events");

        // Verify DISJOINT sets — FOR UPDATE SKIP LOCKED guarantees no double claiming
        Set<Long> set1 = new HashSet<>(claimed1);
        for (Long id : claimed2) {
            assertFalse(set1.contains(id), "Double claim detected for id=" + id);
        }
        assertEquals(20, claimed1.size() + claimed2.size());
    }

    @Test
    void test04_workerExponentialBackoffAndDeadLetterOnRepeatedFailures() {
        PaymentOutbox event = new PaymentOutbox(
                "evt_fail_backoff",
                "PAYMENT_CONFIRMED",
                "9004",
                "{\"paymentId\":\"pay_fail_1\",\"amount\":100.00}"
        );
        event.setStatus("PROCESSING");
        event.setAttempts(1);
        event.setMaxAttempts(3);
        paymentOutboxRepository.save(event);

        // Attempt 1 failure -> reschedule with exponential backoff
        paymentOutboxWorker.recordFailure(event.getId(), "HTTP 500 downstream error");

        PaymentOutbox afterFail1 = paymentOutboxRepository.findById(event.getId()).orElseThrow();
        assertEquals("PENDING", afterFail1.getStatus());
        assertNotNull(afterFail1.getNextAttemptAt());
        assertTrue(afterFail1.getNextAttemptAt().isAfter(LocalDateTime.now()));
        assertEquals("HTTP 500 downstream error", afterFail1.getLastError());

        // Simulate reaching max attempts (attempt 3)
        afterFail1.setAttempts(3);
        paymentOutboxRepository.save(afterFail1);

        paymentOutboxWorker.recordFailure(afterFail1.getId(), "HTTP 500 permanent downstream error");

        PaymentOutbox deadLetter = paymentOutboxRepository.findById(event.getId()).orElseThrow();
        assertEquals("FAILED", deadLetter.getStatus(), "Should transition to FAILED / dead-letter");
        assertEquals("HTTP 500 permanent downstream error", deadLetter.getLastError());
    }

    @Test
    void test05_duplicateWebhookDelivery_idempotentHandling() throws Exception {
        Long orderId = 9005L;
        PaymentOrderResponseDto orderResp = paymentService.createPaymentOrder(
                new CreatePaymentOrderDto(orderId, 1L, new BigDecimal("120.00"), "INR", "RAZORPAY"));

        String eventId = "evt_dup_phase4_" + UUID.randomUUID().toString().substring(0, 8);
        String payload = String.format(
                "{\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_dup_p4\",\"order_id\":\"%3$s\",\"amount\":12000}}}}",
                eventId, orderId, orderResp.getPaymentOrderId());

        byte[] rawBytes = payload.getBytes(StandardCharsets.UTF_8);
        String validSig = calculateSignature(rawBytes);

        // First delivery
        paymentService.processWebhook(rawBytes, validSig, eventId);

        // Second duplicate delivery
        paymentService.processWebhook(rawBytes, validSig, eventId);

        // Verify only 1 outbox event exists for this webhook event
        List<PaymentOutbox> outboxList = paymentOutboxRepository.findByAggregateId(String.valueOf(orderId));
        assertEquals(1, outboxList.size(), "Duplicate webhook must not produce duplicate outbox records");
    }

    @Test
    void test06_paymentProviderOrderUncertainty_preventsDuplicatePending() {
        paymentService.createPaymentOrder(
                new CreatePaymentOrderDto(9006L, 1L, new BigDecimal("80.00"), "INR", "RAZORPAY"));

        // Second creation attempt for the same orderId while first is PENDING must return existing or fail gracefully
        List<PaymentTransaction> list = paymentTransactionRepository.findByOrderId(9006L);
        assertFalse(list.isEmpty());
        PaymentTransaction existing = list.get(0);
        assertEquals(PaymentStatus.PENDING, existing.getStatus());

        // Attempting to create duplicate pending transaction directly in repository violates partial unique index
        PaymentTransaction duplicate = new PaymentTransaction(
                9006L,
                1L,
                new BigDecimal("80.00"),
                "INR",
                "order_rzp_duplicate_pending",
                "RAZORPAY"
        );
        duplicate.setStatus(PaymentStatus.PENDING);

        assertThrows(DataIntegrityViolationException.class, () -> {
            paymentTransactionRepository.saveAndFlush(duplicate);
        }, "Database unique index uq_payment_transactions_pending_order_id must reject duplicate pending transaction");
    }
}
