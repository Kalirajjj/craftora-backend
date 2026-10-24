package com.craftora.payment;

import com.craftora.payment.controller.PaymentController;
import com.craftora.payment.model.PaymentRequestDto;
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
    void testUnauthenticatedCannotProcessPayment() {
        PaymentRequestDto dto = new PaymentRequestDto();
        dto.setOrderId(1002L);
        dto.setAmount(new BigDecimal("199.00"));
        dto.setPaymentMethod("CARD");

        ResponseEntity<?> response = paymentController.processPayment(null, null, dto);
        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
    }

    @Test
    void testPaymentBindsToAuthenticatedUserIdNotSpoofedBodyId() {
        PaymentRequestDto dto = new PaymentRequestDto();
        dto.setOrderId(1003L);
        dto.setCustomerAccountId(999L); // Spoofed ID in body
        dto.setAmount(new BigDecimal("299.00"));
        dto.setPaymentMethod("UPI");

        ResponseEntity<?> response = paymentController.processPayment("101", "ROLE_CUSTOMER", dto);
        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        PaymentTransaction created = (PaymentTransaction) response.getBody();
        assertNotNull(created);
        assertEquals(101L, created.getCustomerAccountId(), "Customer account ID must be enforced as authenticated user ID 101, ignoring body spoof 999");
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
