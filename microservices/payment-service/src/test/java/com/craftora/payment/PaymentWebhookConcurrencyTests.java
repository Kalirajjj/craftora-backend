package com.craftora.payment;

import com.craftora.payment.model.CreatePaymentOrderDto;
import com.craftora.payment.model.PaymentOrderResponseDto;
import com.craftora.payment.model.PaymentStatus;
import com.craftora.payment.model.PaymentTransaction;
import com.craftora.payment.repository.PaymentEventRepository;
import com.craftora.payment.repository.PaymentTransactionRepository;
import com.craftora.payment.service.PaymentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class PaymentWebhookConcurrencyTests {

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private PaymentTransactionRepository paymentTransactionRepository;

    @Autowired
    private PaymentEventRepository paymentEventRepository;

    @Value("${payment.webhook.secret:craftora_webhook_secret_dev}")
    private String webhookSecret;

    @BeforeEach
    void setUp() {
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
    void test1_invalidSignatureIsRejected() {
        String payload = "{\"event_id\":\"evt_101\",\"event\":\"payment.success\",\"order_id\":999}";
        byte[] rawBytes = payload.getBytes(StandardCharsets.UTF_8);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            paymentService.processWebhook(rawBytes, "invalid_signature_hex");
        });
        assertEquals(400, ex.getStatusCode().value());
        assertTrue(paymentEventRepository.findAll().isEmpty(), "No payment event should be persisted");
    }

    @Test
    void test2_validSignatureProcessesSuccessfully() throws Exception {
        Long orderId = 8801L;
        PaymentOrderResponseDto orderResp = paymentService.createPaymentOrder(
                new CreatePaymentOrderDto(orderId, 1L, new BigDecimal("1499.00"), "INR", "RAZORPAY"));

        String eventId = "evt_test_" + UUID.randomUUID().toString().substring(0, 8);
        String payload = String.format(
                "{\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_test_1\",\"order_id\":\"%3$s\",\"amount\":149900}}}}",
                eventId, orderId, orderResp.getPaymentOrderId());
        byte[] rawBytes = payload.getBytes(StandardCharsets.UTF_8);
        String validSig = calculateSignature(rawBytes);

        var result = paymentService.processWebhook(rawBytes, validSig, eventId);
        assertEquals("SUCCESS", result.get("status"));

        assertTrue(paymentEventRepository.findByEventId(eventId).isPresent());
        PaymentTransaction tx = paymentTransactionRepository.findByPaymentOrderId(orderResp.getPaymentOrderId()).orElseThrow();
        assertEquals(PaymentStatus.COMPLETED, tx.getStatus());
    }

    @Test
    void test3_duplicateWebhookIsIdempotent() throws Exception {
        Long orderId = 8802L;
        PaymentOrderResponseDto orderResp = paymentService.createPaymentOrder(
                new CreatePaymentOrderDto(orderId, 1L, new BigDecimal("999.00"), "INR", "RAZORPAY"));

        String eventId = "evt_dup_" + UUID.randomUUID().toString().substring(0, 8);
        String payload = String.format(
                "{\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_dup_1\",\"order_id\":\"%3$s\",\"amount\":99900}}}}",
                eventId, orderId, orderResp.getPaymentOrderId());
        byte[] rawBytes = payload.getBytes(StandardCharsets.UTF_8);
        String validSig = calculateSignature(rawBytes);

        // First delivery
        var res1 = paymentService.processWebhook(rawBytes, validSig, eventId);
        assertEquals("SUCCESS", res1.get("status"));

        // Duplicate delivery
        var res2 = paymentService.processWebhook(rawBytes, validSig, eventId);
        assertEquals("SUCCESS", res2.get("status"));
        assertTrue(res2.get("message").toString().contains("already processed"));

        // Verify only ONE event row exists
        assertEquals(1, paymentEventRepository.findAll().stream().filter(e -> eventId.equals(e.getEventId())).count());
    }

    @Test
    void test4_concurrentDuplicateWebhooksProcessOnlyOnce() throws Exception {
        Long orderId = 8803L;
        PaymentOrderResponseDto orderResp = paymentService.createPaymentOrder(
                new CreatePaymentOrderDto(orderId, 1L, new BigDecimal("2500.00"), "INR", "RAZORPAY"));

        String eventId = "evt_conc_" + UUID.randomUUID().toString().substring(0, 8);
        String payload = String.format(
                "{\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_conc_1\",\"order_id\":\"%3$s\",\"amount\":250000}}}}",
                eventId, orderId, orderResp.getPaymentOrderId());
        byte[] rawBytes = payload.getBytes(StandardCharsets.UTF_8);
        String validSig = calculateSignature(rawBytes);

        int concurrency = 2;
        ExecutorService executor = Executors.newFixedThreadPool(concurrency);
        CountDownLatch readyLatch = new CountDownLatch(concurrency);
        CountDownLatch startLatch = new CountDownLatch(1);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger failureCount = new AtomicInteger(0);

        for (int i = 0; i < concurrency; i++) {
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    paymentService.processWebhook(rawBytes, validSig, eventId);
                    successCount.incrementAndGet();
                } catch (Exception e) {
                    failureCount.incrementAndGet();
                }
            });
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown(); // Fire both threads concurrently

        executor.shutdown();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));

        assertEquals(2, successCount.get(), "Both concurrent webhook threads must resolve with success");
        assertEquals(0, failureCount.get(), "No thread should fail unexpectedly");

        // Exactly one event row must be persisted in the database
        assertEquals(1, paymentEventRepository.findAll().stream().filter(e -> eventId.equals(e.getEventId())).count(),
                "Database constraint must guarantee exactly one event row exists");

        PaymentTransaction tx = paymentTransactionRepository.findByPaymentOrderId(orderResp.getPaymentOrderId()).orElseThrow();
        assertEquals(PaymentStatus.COMPLETED, tx.getStatus());
    }

    @Test
    void test5_paymentFailureWebhookMarksTransactionFailed() throws Exception {
        Long orderId = 8804L;
        PaymentOrderResponseDto orderResp = paymentService.createPaymentOrder(
                new CreatePaymentOrderDto(orderId, 1L, new BigDecimal("800.00"), "INR", "RAZORPAY"));

        String eventId = "evt_fail_" + UUID.randomUUID().toString().substring(0, 8);
        String payload = String.format(
                "{\"event\":\"payment.failed\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_fail_1\",\"order_id\":\"%3$s\",\"amount\":80000}}}}",
                eventId, orderId, orderResp.getPaymentOrderId());
        byte[] rawBytes = payload.getBytes(StandardCharsets.UTF_8);
        String validSig = calculateSignature(rawBytes);

        paymentService.processWebhook(rawBytes, validSig, eventId);

        PaymentTransaction tx = paymentTransactionRepository.findByPaymentOrderId(orderResp.getPaymentOrderId()).orElseThrow();
        assertEquals(PaymentStatus.FAILED, tx.getStatus());
    }

    @Test
    void test6_paymentFailureDoesNotOverwriteCompletedPayment() throws Exception {
        Long orderId = 8805L;
        PaymentOrderResponseDto orderResp = paymentService.createPaymentOrder(
                new CreatePaymentOrderDto(orderId, 1L, new BigDecimal("1200.00"), "INR", "RAZORPAY"));

        // 1. Success event
        String successEventId = "evt_succ_" + UUID.randomUUID().toString().substring(0, 8);
        String successPayload = String.format(
                "{\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_ok_1\",\"order_id\":\"%3$s\",\"amount\":120000}}}}",
                successEventId, orderId, orderResp.getPaymentOrderId());
        byte[] successBytes = successPayload.getBytes(StandardCharsets.UTF_8);
        paymentService.processWebhook(successBytes, calculateSignature(successBytes), successEventId);

        PaymentTransaction txAfterSuccess = paymentTransactionRepository.findByPaymentOrderId(orderResp.getPaymentOrderId()).orElseThrow();
        assertEquals(PaymentStatus.COMPLETED, txAfterSuccess.getStatus());

        // 2. Late failure event arriving afterwards
        String failEventId = "evt_late_fail_" + UUID.randomUUID().toString().substring(0, 8);
        String failPayload = String.format(
                "{\"event\":\"payment.failed\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_ok_1\",\"order_id\":\"%3$s\",\"amount\":120000}}}}",
                failEventId, orderId, orderResp.getPaymentOrderId());
        byte[] failBytes = failPayload.getBytes(StandardCharsets.UTF_8);
        paymentService.processWebhook(failBytes, calculateSignature(failBytes), failEventId);

        // State must remain COMPLETED
        PaymentTransaction txAfterLateFail = paymentTransactionRepository.findByPaymentOrderId(orderResp.getPaymentOrderId()).orElseThrow();
        assertEquals(PaymentStatus.COMPLETED, txAfterLateFail.getStatus(), "Completed payment state must not be overwritten by late failure webhook");
    }
}
