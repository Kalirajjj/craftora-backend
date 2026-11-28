package com.craftora.payment.controller;

import com.craftora.payment.model.PaymentTransaction;
import com.craftora.payment.service.PaymentService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/payments")
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        return ResponseEntity.ok(Map.of(
                "service", "payment-service",
                "status", "UP",
                "port", 8085
        ));
    }

    @GetMapping("/config")
    public ResponseEntity<Map<String, String>> getPaymentConfig() {
        return ResponseEntity.ok(Map.of(
                "keyId", paymentService.getRazorpayKeyId() != null ? paymentService.getRazorpayKeyId() : "",
                "provider", paymentService.getProvider() != null ? paymentService.getProvider() : "RAZORPAY"
        ));
    }

    @PostMapping("/verify")
    public ResponseEntity<?> verifyPayment(
            @RequestHeader(value = "X-User-Id", required = false) String userIdHeader,
            @Valid @RequestBody com.craftora.payment.model.PaymentVerificationRequestDto request) {
        if (userIdHeader == null || userIdHeader.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Unauthorized: Valid customer identity required to verify payment"));
        }
        Long authenticatedUserId;
        try {
            authenticatedUserId = Long.parseLong(userIdHeader);
        } catch (NumberFormatException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("error", "Invalid user ID format"));
        }
        var response = paymentService.verifyPayment(request, authenticatedUserId);
        return ResponseEntity.ok(response);
    }

    /** Internal: only order-service creates payment orders (with the server-calculated amount). */
    @PostMapping("/create-order")
    public ResponseEntity<?> createPaymentOrder(
            @RequestHeader(value = "X-User-Role", required = false) String userRoleHeader,
            @Valid @RequestBody com.craftora.payment.model.CreatePaymentOrderDto request) {
        if (userRoleHeader != null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "Forbidden: payment orders are created by checkout only"));
        }
        var response = paymentService.createPaymentOrder(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/webhook")
    public ResponseEntity<?> handleWebhook(
            @RequestHeader(value = "X-Razorpay-Signature", required = false) String rzpSignature,
            @RequestHeader(value = "X-Webhook-Signature", required = false) String customSignature,
            @RequestHeader(value = "X-Razorpay-Event-Id", required = false) String eventIdHeader,
            @RequestBody byte[] rawPayload) {
        String signature = rzpSignature != null && !rzpSignature.isBlank() ? rzpSignature : customSignature;
        var result = paymentService.processWebhook(rawPayload, signature, eventIdHeader);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getById(
            @PathVariable Long id,
            @RequestHeader(value = "X-User-Id", required = false) String userIdHeader,
            @RequestHeader(value = "X-User-Role", required = false) String userRoleHeader) {
        if (userIdHeader == null || userIdHeader.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Unauthorized"));
        }
        boolean isAdmin = userRoleHeader != null && userRoleHeader.contains("ROLE_ADMIN");
        Long authenticatedUserId = null;
        try {
            authenticatedUserId = Long.parseLong(userIdHeader);
        } catch (NumberFormatException ignored) {}

        var opt = paymentService.getById(id);
        if (opt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        PaymentTransaction tx = opt.get();
        if (!isAdmin && (authenticatedUserId == null || !authenticatedUserId.equals(tx.getCustomerAccountId()))) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "Forbidden: You can only access your own payment transactions"));
        }
        return ResponseEntity.ok(tx);
    }

    @GetMapping("/order/{orderId}")
    public ResponseEntity<?> getByOrderId(
            @PathVariable Long orderId,
            @RequestHeader(value = "X-User-Id", required = false) String userIdHeader,
            @RequestHeader(value = "X-User-Role", required = false) String userRoleHeader) {
        if (userIdHeader == null || userIdHeader.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Unauthorized"));
        }
        boolean isAdmin = userRoleHeader != null && userRoleHeader.contains("ROLE_ADMIN");
        Long authenticatedUserId = null;
        try {
            authenticatedUserId = Long.parseLong(userIdHeader);
        } catch (NumberFormatException ignored) {}

        List<PaymentTransaction> txs = paymentService.getByOrderId(orderId);
        if (!isAdmin) {
            final Long finalAuthId = authenticatedUserId;
            txs = txs.stream()
                    .filter(t -> t.getCustomerAccountId() != null && t.getCustomerAccountId().equals(finalAuthId))
                    .toList();
        }
        return ResponseEntity.ok(txs);
    }

    @GetMapping("/order/{orderId}/status")
    public ResponseEntity<?> getPaymentStatusByOrderId(
            @PathVariable Long orderId,
            @RequestHeader(value = "X-User-Id", required = false) String userIdHeader,
            @RequestHeader(value = "X-User-Role", required = false) String userRoleHeader) {
        var opt = paymentService.getPaymentStatusByOrderId(orderId);
        if (opt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        PaymentTransaction tx = opt.get();
        // Internal callers (no user role) and admins may read any order; customers only their own.
        if (userRoleHeader != null && !userRoleHeader.contains("ROLE_ADMIN")) {
            if (userIdHeader == null || tx.getCustomerAccountId() == null
                    || !userIdHeader.trim().equals(String.valueOf(tx.getCustomerAccountId()))) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(Map.of("error", "Forbidden: not your order"));
            }
        }
        return ResponseEntity.ok(Map.of(
                "orderId", tx.getOrderId(),
                "paymentOrderId", tx.getPaymentOrderId() != null ? tx.getPaymentOrderId() : "",
                "paymentId", tx.getTransactionReference() != null ? tx.getTransactionReference() : "",
                "paymentMethod", tx.getPaymentMethod() != null ? tx.getPaymentMethod() : "",
                "status", tx.getStatus().name(),
                "amount", tx.getAmount(),
                "currency", tx.getCurrency()
        ));
    }

    @GetMapping("/customer/{customerAccountId}")
    public ResponseEntity<?> getByCustomer(
            @PathVariable Long customerAccountId,
            @RequestHeader(value = "X-User-Id", required = false) String userIdHeader,
            @RequestHeader(value = "X-User-Role", required = false) String userRoleHeader) {
        if (userIdHeader == null || userIdHeader.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Unauthorized"));
        }
        boolean isAdmin = userRoleHeader != null && userRoleHeader.contains("ROLE_ADMIN");
        try {
            Long authenticatedUserId = Long.parseLong(userIdHeader);
            if (!isAdmin && !authenticatedUserId.equals(customerAccountId)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(Map.of("error", "Forbidden: You cannot access another customer's payments"));
            }
        } catch (NumberFormatException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("error", "Invalid user ID format"));
        }
        return ResponseEntity.ok(paymentService.getByCustomerAccountId(customerAccountId));
    }

    @PostMapping("/{id}/refund")
    public ResponseEntity<?> refundPayment(
            @PathVariable Long id,
            @RequestHeader(value = "X-User-Role", required = false) String userRoleHeader) {
        if (userRoleHeader == null || !userRoleHeader.contains("ROLE_ADMIN")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "Forbidden: Admin role required for refunding payments"));
        }
        return ResponseEntity.ok(paymentService.refundPayment(id));
    }
}
