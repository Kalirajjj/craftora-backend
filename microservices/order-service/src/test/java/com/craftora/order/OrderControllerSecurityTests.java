package com.craftora.order;

import com.craftora.order.controller.OrderController;
import com.craftora.order.model.Order;
import com.craftora.order.repository.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
class OrderControllerSecurityTests {

    @Autowired
    private OrderController orderController;

    @Autowired
    private OrderRepository orderRepository;

    private Order customerBOrder;

    @BeforeEach
    void setUp() {
        Order order = new Order("Customer B", "customerB@craftora.com", "Address B", new BigDecimal("1500.00"));
        customerBOrder = orderRepository.save(order);
    }

    @Test
    void testNormalCustomerCannotAccessAdminOrders() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            orderController.getAllOrders("ROLE_CUSTOMER");
        });
        assertEquals(403, ex.getStatusCode().value());
    }

    @Test
    void testNormalCustomerCannotUpdateOrderStatus() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            orderController.updateOrderStatus(customerBOrder.getId(), "ROLE_CUSTOMER", Map.of("status", "SHIPPED"));
        });
        assertEquals(403, ex.getStatusCode().value());
    }

    @Test
    void testUnauthenticatedGetCustomerOrdersThrowsUnauthorized() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            orderController.getCustomerOrders(null);
        });
        assertEquals(401, ex.getStatusCode().value());
    }

    @Test
    void testCustomerACannotAccessCustomerBOrder() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            orderController.getOrderById(customerBOrder.getId(), "customerA@craftora.com", "ROLE_CUSTOMER");
        });
        assertEquals(403, ex.getStatusCode().value());
    }

    @Test
    void testOwnerCanAccessTheirOwnOrder() {
        Order retrieved = orderController.getOrderById(customerBOrder.getId(), "customerB@craftora.com", "ROLE_CUSTOMER");
        assertNotNull(retrieved);
        assertEquals(customerBOrder.getId(), retrieved.getId());
    }

    @Test
    void testAdminCanAccessAnyOrder() {
        Order retrieved = orderController.getOrderById(customerBOrder.getId(), "admin@craftora.com", "ROLE_ADMIN");
        assertNotNull(retrieved);
        assertEquals(customerBOrder.getId(), retrieved.getId());
    }

    @Test
    void testCustomerCannotConfirmPaymentWithoutValidInternalToken() {
        com.craftora.order.model.PaymentConfirmationRequestDto req = new com.craftora.order.model.PaymentConfirmationRequestDto();
        req.setPaymentId("pay_malicious_123");
        req.setPaymentOrderId("order_fake_456");
        req.setAmount(new BigDecimal("1500.00"));

        // Missing internal token
        ResponseStatusException ex1 = assertThrows(ResponseStatusException.class, () -> {
            orderController.confirmPayment(customerBOrder.getId(), null, null, req);
        });
        assertEquals(403, ex1.getStatusCode().value());
        assertTrue(ex1.getReason().contains("Internal service authorization required"));

        // Verify order remains unchanged
        Order fresh = orderRepository.findById(customerBOrder.getId()).orElseThrow();
        assertEquals("PENDING", fresh.getOrderStatus());
        assertEquals("PENDING", fresh.getPaymentStatus());
        assertNull(fresh.getPaymentTransactionId());
    }

    @Test
    void testCustomerCannotFailPaymentWithoutValidInternalToken() {
        com.craftora.order.model.PaymentFailureRequestDto req = new com.craftora.order.model.PaymentFailureRequestDto();
        req.setReason("Malicious failure trigger");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            orderController.failPayment(customerBOrder.getId(), null, null, req);
        });
        assertEquals(403, ex.getStatusCode().value());

        // Verify order remains unchanged
        Order fresh = orderRepository.findById(customerBOrder.getId()).orElseThrow();
        assertEquals("PENDING", fresh.getOrderStatus());
        assertEquals("PENDING", fresh.getPaymentStatus());
    }

    @Test
    void testCustomerCannotExpireOrderWithoutValidInternalToken() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            orderController.expireOrder(customerBOrder.getId(), null, null);
        });
        assertEquals(403, ex.getStatusCode().value());

        // Verify order remains unchanged
        Order fresh = orderRepository.findById(customerBOrder.getId()).orElseThrow();
        assertEquals("PENDING", fresh.getOrderStatus());
    }

    @Test
    void testForgedInternalTokenRejectedWith403() {
        com.craftora.order.model.PaymentConfirmationRequestDto req = new com.craftora.order.model.PaymentConfirmationRequestDto();
        req.setPaymentId("pay_malicious_123");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            orderController.confirmPayment(customerBOrder.getId(), "wrong_forged_secret", null, req);
        });
        assertEquals(403, ex.getStatusCode().value());
        assertTrue(ex.getReason().contains("Invalid internal service credentials"));

        Order fresh = orderRepository.findById(customerBOrder.getId()).orElseThrow();
        assertEquals("PENDING", fresh.getOrderStatus());
        assertEquals("PENDING", fresh.getPaymentStatus());
    }

    @Test
    void testValidInternalTokenAllowsInternalTransitions() {
        String validSecret = "test-only-internal-secret-not-for-production"; // see src/test/resources/config/application.properties

        // 1. Legitimate payment confirmation succeeds
        com.craftora.order.model.PaymentConfirmationRequestDto confirmReq = new com.craftora.order.model.PaymentConfirmationRequestDto();
        confirmReq.setPaymentId("pay_legit_789");
        confirmReq.setPaymentOrderId("order_legit_456");
        confirmReq.setAmount(new BigDecimal("1500.00"));

        var response = orderController.confirmPayment(customerBOrder.getId(), validSecret, null, confirmReq);
        assertEquals(200, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertEquals("PAID", response.getBody().getPaymentStatus());
        assertEquals("CONFIRMED", response.getBody().getOrderStatus());
        assertEquals("pay_legit_789", response.getBody().getPaymentTransactionId());

        // 2. Create another order to test failPayment with valid secret
        Order anotherOrder = orderRepository.save(new Order("Customer C", "customerC@craftora.com", "Address C", new BigDecimal("800.00")));
        com.craftora.order.model.PaymentFailureRequestDto failReq = new com.craftora.order.model.PaymentFailureRequestDto();
        failReq.setReason("Insufficient funds");
        var failResp = orderController.failPayment(anotherOrder.getId(), validSecret, null, failReq);
        assertEquals(200, failResp.getStatusCode().value());
        assertEquals("FAILED", failResp.getBody().getPaymentStatus());

        // 3. Create another order to test expireOrder with valid secret
        Order expOrder = orderRepository.save(new Order("Customer D", "customerD@craftora.com", "Address D", new BigDecimal("500.00")));
        var expResp = orderController.expireOrder(expOrder.getId(), validSecret, null);
        assertEquals(200, expResp.getStatusCode().value());
        assertEquals("EXPIRED", expResp.getBody().getOrderStatus());
    }

    @Test
    void testValidTokenForwardedOnBehalfOfUserIsRejected() {
        // A request that reached the service through the gateway carries the internal token AND a
        // user role. Internal endpoints must refuse it even though the token is valid.
        com.craftora.order.model.PaymentConfirmationRequestDto req = new com.craftora.order.model.PaymentConfirmationRequestDto();
        req.setPaymentId("pay_via_gateway");
        req.setAmount(new BigDecimal("1500.00"));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            orderController.confirmPayment(customerBOrder.getId(), "test-only-internal-secret-not-for-production", "ROLE_CUSTOMER", req);
        });
        assertEquals(403, ex.getStatusCode().value());

        Order fresh = orderRepository.findById(customerBOrder.getId()).orElseThrow();
        assertEquals("PENDING", fresh.getPaymentStatus());
    }
}
