package com.craftora.payment.controller;

import com.craftora.payment.model.PaymentTransaction;
import com.craftora.payment.service.PaymentService;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/**
 * Service-to-service payment endpoints. The gateway never routes /api/internal/** from the internet,
 * and every call must carry the internal token (enforced by InternalAuthFilter).
 */
@RestController
@RequestMapping("/api/internal/payments")
public class InternalPaymentController {
    private final PaymentService paymentService;

    public InternalPaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    /** Called by order-service when an admin refunds a cancelled paid order. */
    @PostMapping("/orders/{orderId}/refund")
    public Map<String, Object> refundOrder(
            @PathVariable Long orderId,
            @RequestHeader(value = "X-User-Role", required = false) String userRole,
            @RequestBody(required = false) Map<String, Object> body) {
        if (userRole != null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Internal endpoint");
        }
        BigDecimal amount = body != null && body.get("amount") != null ? new BigDecimal(body.get("amount").toString()) : null;
        PaymentTransaction tx = paymentService.refundByOrderId(orderId, amount);
        Map<String, Object> result = new HashMap<>();
        result.put("orderId", orderId);
        result.put("status", tx.getStatus().name());
        result.put("refundId", PaymentService.refundIdOf(tx));
        return result;
    }
}
