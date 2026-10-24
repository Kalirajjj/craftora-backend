package com.craftora.payment;

import com.craftora.payment.model.PaymentRequestDto;
import com.craftora.payment.model.PaymentStatus;
import com.craftora.payment.model.PaymentTransaction;
import com.craftora.payment.service.PaymentService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class PaymentServiceApplicationTests {

    @Autowired
    private PaymentService paymentService;

    @Test
    void contextLoads() {
        assertNotNull(paymentService);
    }

    @Test
    void testProcessPaymentAndRefund() {
        PaymentRequestDto dto = new PaymentRequestDto();
        dto.setOrderId(9999L);
        dto.setCustomerAccountId(1L);
        dto.setAmount(new BigDecimal("1499.00"));
        dto.setPaymentMethod("CARD");

        PaymentTransaction tx = paymentService.processPayment(dto);
        assertNotNull(tx.getId());
        assertEquals(PaymentStatus.COMPLETED, tx.getStatus());
        assertNotNull(tx.getTransactionReference());

        Optional<PaymentTransaction> refunded = paymentService.refundPayment(tx.getId());
        assertTrue(refunded.isPresent());
        assertEquals(PaymentStatus.REFUNDED, refunded.get().getStatus());
    }
}
