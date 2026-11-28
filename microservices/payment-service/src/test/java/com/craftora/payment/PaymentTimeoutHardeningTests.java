package com.craftora.payment;

import com.craftora.payment.model.*;
import com.craftora.payment.repository.PaymentEventRepository;
import com.craftora.payment.repository.PaymentTransactionRepository;
import com.craftora.payment.service.PaymentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

@SpringBootTest
class PaymentTimeoutHardeningTests {

    @Autowired
    private PaymentTransactionRepository paymentTransactionRepository;

    @Autowired
    private PaymentEventRepository paymentEventRepository;

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Value("${payment.webhook.secret:craftora_webhook_secret_dev}")
    private String webhookSecret;

    private PaymentService paymentServiceWithMockOrderClient;
    private MockRestServiceServer orderMockServer;

    @BeforeEach
    void setUp() {
        paymentEventRepository.deleteAll();
        paymentTransactionRepository.deleteAll();

        RestClient.Builder orderBuilder = RestClient.builder().baseUrl("http://localhost:8084");
        orderMockServer = MockRestServiceServer.bindTo(orderBuilder).build();

        paymentServiceWithMockOrderClient = new PaymentService(
                paymentTransactionRepository,
                paymentEventRepository,
                webhookSecret,
                "RAZORPAY",
                orderBuilder.build()
        );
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
    void test1_restClientTimeoutConfiguration_connectAndReadTimeouts() throws Exception {
        ClientHttpRequestFactory factory = PaymentService.createClientHttpRequestFactory();
        assertInstanceOf(SimpleClientHttpRequestFactory.class, factory);

        Field connectField = SimpleClientHttpRequestFactory.class.getDeclaredField("connectTimeout");
        connectField.setAccessible(true);
        int connectTimeout = (int) connectField.get(factory);
        assertEquals(3000, connectTimeout, "PaymentService connect timeout must be 3 seconds (3000ms)");

        Field readField = SimpleClientHttpRequestFactory.class.getDeclaredField("readTimeout");
        readField.setAccessible(true);
        int readTimeout = (int) readField.get(factory);
        assertEquals(5000, readTimeout, "PaymentService read timeout must be 5 seconds (5000ms)");
    }

    @Test
    void test2_createPaymentOrder_idempotentOnDuplicateOrRetry() {
        Long orderId = 9901L;
        CreatePaymentOrderDto dto = new CreatePaymentOrderDto(orderId, 10L, new BigDecimal("899.00"), "INR", "RAZORPAY");

        // Initial creation
        PaymentOrderResponseDto resp1 = paymentServiceWithMockOrderClient.createPaymentOrder(dto);
        assertNotNull(resp1);
        assertNotNull(resp1.getPaymentOrderId());

        // Duplicate call (e.g. following a read timeout from calling order-service)
        PaymentOrderResponseDto resp2 = paymentServiceWithMockOrderClient.createPaymentOrder(dto);
        assertNotNull(resp2);

        // Verify exact same payment order ID returned
        assertEquals(resp1.getPaymentOrderId(), resp2.getPaymentOrderId());
        assertEquals(resp1.getTransactionId(), resp2.getTransactionId());

        // Verify only 1 pending transaction row exists in database
        List<PaymentTransaction> txs = paymentTransactionRepository.findByOrderId(orderId);
        assertEquals(1, txs.size());
    }

    @Test
    void test3_downstreamOrderNotificationTimeout_preservesCompletedPayment() throws Exception {
        Long orderId = 9902L;
        PaymentOrderResponseDto orderResp = paymentServiceWithMockOrderClient.createPaymentOrder(
                new CreatePaymentOrderDto(orderId, 10L, new BigDecimal("1299.00"), "INR", "RAZORPAY"));

        String eventId = "evt_timeout_" + UUID.randomUUID().toString().substring(0, 8);
        // Razorpay's real webhook format: details under payload.payment.entity, amount in paise.
        // The event id arrives in the X-Razorpay-Event-Id header.
        String payload = String.format(
                "{\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_timeout_1\",\"order_id\":\"%s\",\"amount\":129900,\"status\":\"captured\"}}}}",
                orderResp.getPaymentOrderId());
        byte[] rawBytes = payload.getBytes(StandardCharsets.UTF_8);
        String validSig = calculateSignature(rawBytes);

        // Downstream order confirmation times out
        orderMockServer.expect(requestTo("http://localhost:8084/api/orders/" + orderId + "/confirm-payment"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(request -> {
                    throw new ResourceAccessException("Read timed out", new SocketTimeoutException("Read timed out"));
                });

        Map<String, Object> result = new org.springframework.transaction.support.TransactionTemplate(transactionManager)
                .execute(status -> paymentServiceWithMockOrderClient.processWebhook(rawBytes, validSig, eventId));
        assertEquals("SUCCESS", result.get("status"));

        // CRITICAL: Payment transaction MUST remain COMPLETED! Do not mark failed solely because downstream response timed out.
        PaymentTransaction tx = paymentTransactionRepository.findByPaymentOrderId(orderResp.getPaymentOrderId()).orElseThrow();
        assertEquals(PaymentStatus.COMPLETED, tx.getStatus(), "Payment transaction must remain COMPLETED");
        assertEquals("pay_timeout_1", tx.getTransactionReference());

        assertTrue(paymentEventRepository.findByEventId(eventId).isPresent());
        orderMockServer.verify();
    }

    @Test
    void test4_webhookRetryFollowingDownstreamTimeout_reNotifiesDownstreamOrderService() throws Exception {
        Long orderId = 9903L;
        PaymentOrderResponseDto orderResp = paymentServiceWithMockOrderClient.createPaymentOrder(
                new CreatePaymentOrderDto(orderId, 10L, new BigDecimal("750.00"), "INR", "RAZORPAY"));

        String eventId = "evt_retry_" + UUID.randomUUID().toString().substring(0, 8);
        String payload = String.format(
                "{\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_retry_1\",\"order_id\":\"%s\",\"amount\":75000,\"status\":\"captured\"}}}}",
                orderResp.getPaymentOrderId());
        byte[] rawBytes = payload.getBytes(StandardCharsets.UTF_8);
        String validSig = calculateSignature(rawBytes);

        // 1. Initial webhook delivery times out downstream
        orderMockServer.expect(requestTo("http://localhost:8084/api/orders/" + orderId + "/confirm-payment"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(request -> {
                    throw new ResourceAccessException("Connection timed out");
                });

        new org.springframework.transaction.support.TransactionTemplate(transactionManager)
                .execute(status -> paymentServiceWithMockOrderClient.processWebhook(rawBytes, validSig, eventId));
        orderMockServer.verify();

        // 2. Duplicate retry webhook delivery arrives with same eventId; downstream responds 200 OK
        orderMockServer.reset();
        orderMockServer.expect(requestTo("http://localhost:8084/api/orders/" + orderId + "/confirm-payment"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withSuccess());

        Map<String, Object> retryResult = new org.springframework.transaction.support.TransactionTemplate(transactionManager)
                .execute(status -> paymentServiceWithMockOrderClient.processWebhook(rawBytes, validSig, eventId));
        assertEquals("SUCCESS", retryResult.get("status"));
        assertTrue(retryResult.get("message").toString().contains("already processed"));

        orderMockServer.verify();

        PaymentTransaction tx = paymentTransactionRepository.findByPaymentOrderId(orderResp.getPaymentOrderId()).orElseThrow();
        assertEquals(PaymentStatus.COMPLETED, tx.getStatus());
    }
}
