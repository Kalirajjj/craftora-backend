package com.craftora.payment;

import com.craftora.payment.repository.PaymentTransactionRepository;
import org.springframework.web.server.ResponseStatusException;
import com.craftora.payment.model.PaymentStatus;
import com.craftora.payment.model.PaymentTransaction;
import com.craftora.payment.service.PaymentService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
// The refund test checks the real-Razorpay path, so mock mode must be off for this class
@org.springframework.test.context.TestPropertySource(properties = "payment.mock-enabled=false")
class PaymentServiceApplicationTests {

    @Autowired
    private PaymentService paymentService;

    @Test
    void contextLoads() {
        assertNotNull(paymentService);
    }

    @Autowired
    private PaymentTransactionRepository paymentTransactionRepository;

    @Test
    void testNoFakePaymentShortcutExists() {
        // The old processPayment() created a COMPLETED payment without any money moving.
        boolean exists = java.util.Arrays.stream(PaymentService.class.getDeclaredMethods())
                .anyMatch(m -> m.getName().equals("processPayment"));
        assertFalse(exists, "There must be no way to mark a payment completed without Razorpay");
    }

    @Test
    void testRefundNeverSucceedsWithoutReachingRazorpay() {
        // No Razorpay credentials are configured in tests, so a refund must fail loudly
        // instead of quietly marking the payment as refunded.
        PaymentTransaction tx = new PaymentTransaction(9999L, 1L, new BigDecimal("1499.00"), "CARD");
        tx.setStatus(PaymentStatus.COMPLETED);
        tx.setTransactionReference("pay_TEST_REFUND");
        tx = paymentTransactionRepository.save(tx);
        Long id = tx.getId();

        assertThrows(ResponseStatusException.class, () -> paymentService.refundPayment(id));
        assertEquals(PaymentStatus.COMPLETED, paymentTransactionRepository.findById(id).orElseThrow().getStatus());
    }
}
