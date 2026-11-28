package com.craftora.payment;

import com.craftora.payment.controller.PaymentController;
import com.craftora.payment.model.CreatePaymentOrderDto;
import com.craftora.payment.model.PaymentTransaction;
import com.craftora.payment.repository.PaymentTransactionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
class PaymentControllerSecurityTests {

    @Autowired
    private PaymentController paymentController;

    @Autowired
    private PaymentTransactionRepository paymentRepository;

    private PaymentTransaction customerBPayment;

    @BeforeEach
    void setUp() {
        PaymentTransaction tx = new PaymentTransaction(1001L, 102L, new BigDecimal("499.00"), "CARD");
        customerBPayment = paymentRepository.save(tx);
    }

    @Test
    void testCustomerCannotCreatePaymentOrderDirectly() {
        // Only checkout (order-service) may create payment orders, with the server-calculated total.
        CreatePaymentOrderDto dto = new CreatePaymentOrderDto();
        dto.setOrderId(1002L);
        dto.setAmount(new BigDecimal("1.00"));
        dto.setCurrency("INR");

        ResponseEntity<?> response = paymentController.createPaymentOrder("ROLE_CUSTOMER", dto);
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
    }

    @Test
    void testProcessPaymentEndpointRemoved() {
        boolean exists = java.util.Arrays.stream(PaymentController.class.getDeclaredMethods())
                .anyMatch(m -> m.getName().equals("processPayment"));
        assertFalse(exists, "POST /api/payments/process must not exist: it let customers mark orders paid for free");
    }

    @Test
    void testCustomerACannotAccessCustomerBPayment() {
        ResponseEntity<?> response = paymentController.getById(customerBPayment.getId(), "101", "ROLE_CUSTOMER");
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
    }

    @Test
    void testCustomerACannotQueryCustomerBPaymentsByCustomerId() {
        ResponseEntity<?> response = paymentController.getByCustomer(102L, "101", "ROLE_CUSTOMER");
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
    }

    @Test
    void testNonAdminCannotRefundPayment() {
        ResponseEntity<?> response = paymentController.refundPayment(customerBPayment.getId(), "ROLE_CUSTOMER");
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
    }
}
