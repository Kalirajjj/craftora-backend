package com.craftora.payment;

import com.craftora.payment.controller.PaymentController;
import com.craftora.payment.model.*;
import com.craftora.payment.repository.PaymentEventRepository;
import com.craftora.payment.repository.PaymentOutboxRepository;
import com.craftora.payment.repository.PaymentTransactionRepository;
import com.craftora.payment.service.PaymentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

@SpringBootTest
@Transactional
class PaymentRazorpayIntegrationTests {

    @Autowired
    private PaymentTransactionRepository paymentTransactionRepository;

    @Autowired
    private PaymentEventRepository paymentEventRepository;

    @Autowired
    private PaymentOutboxRepository paymentOutboxRepository;

    private final String testKeyId = "rzp_test_SampleKey123";
    private final String testKeySecret = "testSecret456KeyXYZ";
    private final String testWebhookSecret = "webhookSecretTest123";
    private final String testInternalSecret = "internalSecretTest123";

    private RestClient.Builder razorpayBuilder;
    private MockRestServiceServer razorpayMockServer;

    private RestClient.Builder orderBuilder;
    private MockRestServiceServer orderMockServer;

    private PaymentService realModePaymentService;

    @BeforeEach
    void setUp() {
        paymentTransactionRepository.deleteAll();
        paymentEventRepository.deleteAll();
        paymentOutboxRepository.deleteAll();

        razorpayBuilder = RestClient.builder().baseUrl("https://api.razorpay.com/v1");
        razorpayMockServer = MockRestServiceServer.bindTo(razorpayBuilder).build();

        orderBuilder = RestClient.builder().baseUrl("http://localhost:8084");
        orderMockServer = MockRestServiceServer.bindTo(orderBuilder).build();

        realModePaymentService = new PaymentService(
                paymentTransactionRepository,
                paymentEventRepository,
                paymentOutboxRepository,
                testWebhookSecret,
                "RAZORPAY",
                orderBuilder.build(),
                testInternalSecret,
                testKeyId,
                testKeySecret,
                "https://api.razorpay.com/v1",
                false, // mockEnabled = false (Real Provider Mode)
                razorpayBuilder.build()
        );
    }

    private String generateSignature(String orderId, String paymentId, String secret) throws Exception {
        String data = orderId + "|" + paymentId;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] hash = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : hash) {
            String hex = Integer.toHexString(0xff & b);
            if (hex.length() == 1) sb.append('0');
            sb.append(hex);
        }
        return sb.toString();
    }

    @Test
    void testCreateRazorpayOrderViaApiSuccess() {
        Long orderId = 2001L;
        CreatePaymentOrderDto dto = new CreatePaymentOrderDto(orderId, 101L, new BigDecimal("899.00"), "INR", "RAZORPAY");

        razorpayMockServer.expect(requestTo("https://api.razorpay.com/v1/orders"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andRespond(withStatus(HttpStatus.CREATED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"id\":\"order_EKwxwAgItmmXdp\",\"amount\":89900,\"currency\":\"INR\",\"status\":\"created\"}"));

        PaymentOrderResponseDto response = realModePaymentService.createPaymentOrder(dto);

        assertNotNull(response);
        assertEquals("order_EKwxwAgItmmXdp", response.getPaymentOrderId());
        assertEquals("PENDING", response.getStatus());
        assertEquals(testKeyId, response.getKeyId());

        PaymentTransaction tx = paymentTransactionRepository.findByPaymentOrderId("order_EKwxwAgItmmXdp").orElse(null);
        assertNotNull(tx);
        assertEquals(orderId, tx.getOrderId());
        assertEquals(PaymentStatus.PENDING, tx.getStatus());
        razorpayMockServer.verify();
    }

    @Test
    void testCreateRazorpayOrderFailureThrowsBadGatewayAndNeverMock() {
        Long orderId = 2002L;
        CreatePaymentOrderDto dto = new CreatePaymentOrderDto(orderId, 101L, new BigDecimal("499.00"), "INR", "RAZORPAY");

        razorpayMockServer.expect(requestTo("https://api.razorpay.com/v1/orders"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andRespond(withBadRequest().body("{\"error\":{\"description\":\"Bad Request\"}}"));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            realModePaymentService.createPaymentOrder(dto);
        });

        assertEquals(HttpStatus.BAD_GATEWAY, ex.getStatusCode());
        assertTrue(paymentTransactionRepository.findByOrderId(orderId).isEmpty(),
                "No payment transaction should be persisted if provider order creation fails");
        razorpayMockServer.verify();
    }

    @Test
    void testCreateRazorpayOrderFailsWhenKeysMissingAndMockDisabled() {
        PaymentService unconfiguredService = new PaymentService(
                paymentTransactionRepository,
                paymentEventRepository,
                paymentOutboxRepository,
                testWebhookSecret,
                "RAZORPAY",
                orderBuilder.build(),
                testInternalSecret,
                "", // missing key id
                "", // missing secret
                "https://api.razorpay.com/v1",
                false, // mockEnabled = false
                null
        );

        CreatePaymentOrderDto dto = new CreatePaymentOrderDto(2003L, 101L, new BigDecimal("299.00"), "INR", "RAZORPAY");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            unconfiguredService.createPaymentOrder(dto);
        });

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, ex.getStatusCode());
    }

    @Test
    void testVerifyPaymentSuccess() throws Exception {
        Long orderId = 2004L;
        String rzpOrderId = "order_RZP_VERIFY_101";
        String rzpPaymentId = "pay_TEST_PAY_888";

        PaymentTransaction tx = new PaymentTransaction(orderId, 101L, new BigDecimal("1299.00"), "INR", rzpOrderId, "RAZORPAY");
        paymentTransactionRepository.saveAndFlush(tx);

        String validSignature = generateSignature(rzpOrderId, rzpPaymentId, testKeySecret);
        PaymentVerificationRequestDto verifyDto = new PaymentVerificationRequestDto(orderId, rzpPaymentId, rzpOrderId, validSignature);

        orderMockServer.expect(requestTo("http://localhost:8084/api/orders/" + orderId + "/confirm-payment"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andExpect(header("X-Gateway-Auth", "verified"))
                .andExpect(header("X-Internal-Token", testInternalSecret))
                .andRespond(withSuccess());

        PaymentVerificationResponseDto result = realModePaymentService.verifyPayment(verifyDto, 101L);

        assertTrue(result.isSuccess());
        assertEquals("COMPLETED", result.getStatus());
        assertEquals("CONFIRMED", result.getOrderStatus());
        assertEquals(rzpPaymentId, result.getPaymentId());

        PaymentTransaction updated = paymentTransactionRepository.findByPaymentOrderId(rzpOrderId).orElseThrow();
        assertEquals(PaymentStatus.COMPLETED, updated.getStatus());
        assertEquals(rzpPaymentId, updated.getTransactionReference());
        orderMockServer.verify();
    }

    @Test
    void testVerifyPaymentRejectsTamperedSignature() {
        Long orderId = 2005L;
        String rzpOrderId = "order_RZP_TAMPER_202";
        String rzpPaymentId = "pay_TEST_PAY_999";

        PaymentTransaction tx = new PaymentTransaction(orderId, 101L, new BigDecimal("799.00"), "INR", rzpOrderId, "RAZORPAY");
        paymentTransactionRepository.saveAndFlush(tx);

        String tamperedSignature = "invalid_tampered_signature_hex_123456";
        PaymentVerificationRequestDto verifyDto = new PaymentVerificationRequestDto(orderId, rzpPaymentId, rzpOrderId, tamperedSignature);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            realModePaymentService.verifyPayment(verifyDto, 101L);
        });

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertEquals(PaymentStatus.PENDING, paymentTransactionRepository.findByPaymentOrderId(rzpOrderId).get().getStatus());
    }

    @Test
    void testVerifyPaymentRejectsUnownedCustomerOrder() throws Exception {
        Long orderId = 2006L;
        String rzpOrderId = "order_RZP_OTHER_303";
        String rzpPaymentId = "pay_TEST_PAY_777";

        // Owned by user 101
        PaymentTransaction tx = new PaymentTransaction(orderId, 101L, new BigDecimal("199.00"), "INR", rzpOrderId, "RAZORPAY");
        paymentTransactionRepository.saveAndFlush(tx);

        String validSignature = generateSignature(rzpOrderId, rzpPaymentId, testKeySecret);
        PaymentVerificationRequestDto verifyDto = new PaymentVerificationRequestDto(orderId, rzpPaymentId, rzpOrderId, validSignature);

        // Attacker is user 999
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            realModePaymentService.verifyPayment(verifyDto, 999L);
        });

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
    }

    @Test
    void testVerifyPaymentIdempotent() throws Exception {
        Long orderId = 2007L;
        String rzpOrderId = "order_RZP_IDEMP_404";
        String rzpPaymentId = "pay_TEST_PAY_666";

        PaymentTransaction tx = new PaymentTransaction(orderId, 101L, new BigDecimal("350.00"), "INR", rzpOrderId, "RAZORPAY");
        tx.setStatus(PaymentStatus.COMPLETED);
        tx.setTransactionReference(rzpPaymentId);
        paymentTransactionRepository.saveAndFlush(tx);

        String validSignature = generateSignature(rzpOrderId, rzpPaymentId, testKeySecret);
        PaymentVerificationRequestDto verifyDto = new PaymentVerificationRequestDto(orderId, rzpPaymentId, rzpOrderId, validSignature);

        // Does not call order-service because payment is already COMPLETED
        PaymentVerificationResponseDto result = realModePaymentService.verifyPayment(verifyDto, 101L);

        assertTrue(result.isSuccess());
        assertEquals("COMPLETED", result.getStatus());
        assertEquals("CONFIRMED", result.getOrderStatus());
    }

    @Test
    void testControllerConfigEndpointReturnsKeyIdOnly() {
        PaymentController controller = new PaymentController(realModePaymentService);
        ResponseEntity<Map<String, String>> config = controller.getPaymentConfig();

        assertEquals(HttpStatus.OK, config.getStatusCode());
        assertNotNull(config.getBody());
        assertEquals(testKeyId, config.getBody().get("keyId"));
        assertEquals("RAZORPAY", config.getBody().get("provider"));
        assertFalse(config.getBody().containsKey("secret"));
        assertFalse(config.getBody().containsKey("keySecret"));
    }
}
