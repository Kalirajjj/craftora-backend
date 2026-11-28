package com.craftora.order;

import com.craftora.order.controller.OrderController;
import com.craftora.order.model.Order;
import com.craftora.order.repository.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@Transactional
class OrderInternalEndpointSecurityTests {

    private MockMvc mockMvc;

    @Autowired
    private OrderController orderController;

    @Autowired
    private OrderRepository orderRepository;

    private Order targetOrder;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(orderController).build();
        Order order = new Order("Customer A", "customerA@craftora.com", "123 Elm St", new BigDecimal("2500.00"));
        targetOrder = orderRepository.save(order);
    }

    @Test
    void directCallWithoutInternalToken_confirmPayment_isForbidden() throws Exception {
        String payload = "{\"paymentId\":\"pay_hacker_999\",\"paymentOrderId\":\"order_hacker_999\",\"amount\":2500.00}";

        mockMvc.perform(post("/api/orders/" + targetOrder.getId() + "/confirm-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden());

        // Verify order state unchanged
        Order fresh = orderRepository.findById(targetOrder.getId()).orElseThrow();
        assertEquals("PENDING", fresh.getOrderStatus());
        assertEquals("PENDING", fresh.getPaymentStatus());
        assertNull(fresh.getPaymentTransactionId());
    }

    @Test
    void directCallWithForgedGatewayHeaders_confirmPayment_isForbidden() throws Exception {
        String payload = "{\"paymentId\":\"pay_hacker_999\",\"paymentOrderId\":\"order_hacker_999\",\"amount\":2500.00}";

        // Attacker attempts to forge X-Gateway-Auth and X-User-Role directly contacting order-service
        mockMvc.perform(post("/api/orders/" + targetOrder.getId() + "/confirm-payment")
                        .header("X-Gateway-Auth", "verified")
                        .header("X-User-Role", "ROLE_ADMIN")
                        .header("X-User-Email", "admin@craftora.com")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden());

        Order fresh = orderRepository.findById(targetOrder.getId()).orElseThrow();
        assertEquals("PENDING", fresh.getOrderStatus());
        assertEquals("PENDING", fresh.getPaymentStatus());
    }

    @Test
    void directCallWithCustomerRole_failPayment_isForbidden() throws Exception {
        String payload = "{\"reason\":\"Customer triggered failure\"}";

        mockMvc.perform(post("/api/orders/" + targetOrder.getId() + "/fail-payment")
                        .header("X-Gateway-Auth", "verified")
                        .header("X-User-Role", "ROLE_CUSTOMER")
                        .header("X-User-Email", "customerA@craftora.com")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden());

        Order fresh = orderRepository.findById(targetOrder.getId()).orElseThrow();
        assertEquals("PENDING", fresh.getOrderStatus());
        assertEquals("PENDING", fresh.getPaymentStatus());
    }

    @Test
    void directCallWithoutInternalToken_expire_isForbidden() throws Exception {
        mockMvc.perform(post("/api/orders/" + targetOrder.getId() + "/expire")
                        .header("X-Gateway-Auth", "verified")
                        .header("X-User-Role", "ROLE_CUSTOMER"))
                .andExpect(status().isForbidden());

        Order fresh = orderRepository.findById(targetOrder.getId()).orElseThrow();
        assertEquals("PENDING", fresh.getOrderStatus());
    }

    @Test
    void directCallWithInvalidInternalToken_confirmPayment_isForbidden() throws Exception {
        String payload = "{\"paymentId\":\"pay_hacker_999\",\"paymentOrderId\":\"order_hacker_999\",\"amount\":2500.00}";

        mockMvc.perform(post("/api/orders/" + targetOrder.getId() + "/confirm-payment")
                        .header("X-Internal-Token", "invalid_random_secret_token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden());

        Order fresh = orderRepository.findById(targetOrder.getId()).orElseThrow();
        assertEquals("PENDING", fresh.getOrderStatus());
        assertEquals("PENDING", fresh.getPaymentStatus());
    }

    @Test
    void directCallWithValidInternalToken_confirmPayment_succeeds() throws Exception {
        String payload = "{\"paymentId\":\"pay_legit_001\",\"paymentOrderId\":\"order_legit_001\",\"amount\":2500.00}";

        mockMvc.perform(post("/api/orders/" + targetOrder.getId() + "/confirm-payment")
                        .header("X-Internal-Token", "test-only-internal-secret-not-for-production")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$.paymentStatus").value("PAID"))
                .andExpect(jsonPath("$.paymentTransactionId").value("pay_legit_001"));

        Order fresh = orderRepository.findById(targetOrder.getId()).orElseThrow();
        assertEquals("CONFIRMED", fresh.getOrderStatus());
        assertEquals("PAID", fresh.getPaymentStatus());
        assertEquals("pay_legit_001", fresh.getPaymentTransactionId());
    }
}
