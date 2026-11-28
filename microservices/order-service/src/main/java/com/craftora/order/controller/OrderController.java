package com.craftora.order.controller;

import com.craftora.order.config.InternalAuthFilter;
import com.craftora.order.model.Order;
import com.craftora.order.repository.OrderRepository;
import com.craftora.order.service.OrderService;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
public class OrderController {
    private final OrderRepository orderRepository;
    private final OrderService orderService;

    public OrderController(OrderRepository orderRepository, OrderService orderService) {
        this.orderRepository = orderRepository;
        this.orderService = orderService;
    }

    /**
     * Endpoints that only other services may call (payment-service callbacks). The gateway refuses
     * these paths from the internet, and here we additionally require that the call did not come
     * through the gateway on behalf of a user (no X-User-Role) and carries the internal token.
     */
    private void validateInternalAccess(String internalToken, String userRole) {
        if (internalToken == null || internalToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied: Internal service authorization required.");
        }
        if (!InternalAuthFilter.matches(internalToken)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied: Invalid internal service credentials.");
        }
        if (userRole != null) {
            // Came through the gateway on behalf of a user: never allowed on internal endpoints
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied: internal endpoint.");
        }
    }

    private static void requireAdmin(String role) {
        if (!"ROLE_ADMIN".equals(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin access required.");
        }
    }

    private static String requireCustomer(String email) {
        if (email == null || email.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in.");
        }
        return email.trim();
    }

    @PostMapping("/orders/checkout")
    public ResponseEntity<com.craftora.order.model.CheckoutResponseDto> checkout(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-User-Email", required = false) String authEmail,
            @RequestHeader(value = "X-User-Id", required = false) Long authUserId,
            @RequestHeader(value = "X-User-Role", required = false) String authRole,
            @RequestBody com.craftora.order.model.CheckoutRequestDto request) {
        if (!"ROLE_CUSTOMER".equals(authRole)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in with a customer account to place an order.");
        }
        var response = orderService.checkout(request, idempotencyKey, authEmail, authUserId);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/orders/{id}/confirm-payment")
    public ResponseEntity<Order> confirmPayment(
            @PathVariable Long id,
            @RequestHeader(value = "X-Internal-Token", required = false) String internalToken,
            @RequestHeader(value = "X-User-Role", required = false) String userRole,
            @RequestBody com.craftora.order.model.PaymentConfirmationRequestDto request) {
        validateInternalAccess(internalToken, userRole);
        Order confirmed = orderService.confirmPayment(id, request.getPaymentId(), request.getPaymentOrderId(), request.getAmount());
        return ResponseEntity.ok(confirmed);
    }

    @PostMapping("/orders/{id}/fail-payment")
    public ResponseEntity<Order> failPayment(
            @PathVariable Long id,
            @RequestHeader(value = "X-Internal-Token", required = false) String internalToken,
            @RequestHeader(value = "X-User-Role", required = false) String userRole,
            @RequestBody(required = false) com.craftora.order.model.PaymentFailureRequestDto request) {
        validateInternalAccess(internalToken, userRole);
        String reason = request != null ? request.getReason() : "Payment failed";
        Order failed = orderService.failPayment(id, reason);
        return ResponseEntity.ok(failed);
    }

    @PostMapping("/orders/{id}/expire")
    public ResponseEntity<Order> expireOrder(
            @PathVariable Long id,
            @RequestHeader(value = "X-Internal-Token", required = false) String internalToken,
            @RequestHeader(value = "X-User-Role", required = false) String userRole) {
        validateInternalAccess(internalToken, userRole);
        Order expired = orderService.expireOrder(id);
        return ResponseEntity.ok(expired);
    }

    // NOTE: the old "POST /api/orders" endpoint was removed. It created orders with a client-supplied
    // total and no payment or stock reservation. All orders now go through /api/orders/checkout.

    @GetMapping("/orders/{id}")
    public Order getOrderById(
            @PathVariable Long id,
            @RequestHeader(value = "X-User-Email", required = false) String authEmail,
            @RequestHeader(value = "X-User-Role", required = false) String authRole) {
        Order order = orderRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found."));

        boolean isAdmin = "ROLE_ADMIN".equals(authRole);
        boolean isOwner = "ROLE_CUSTOMER".equals(authRole) && authEmail != null
                && authEmail.trim().equalsIgnoreCase(order.getCustomerEmail());

        if (!isAdmin && !isOwner) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied: You do not own this order.");
        }
        return order;
    }

    @GetMapping("/customer/orders")
    public List<Order> getCustomerOrders(
            @RequestHeader(value = "X-User-Email", required = false) String authEmail) {
        return orderRepository.findAllByCustomerEmailIgnoreCaseAndAccountDeletedAtIsNullOrderByCreatedAtDesc(requireCustomer(authEmail));
    }

    /** Customer cancels their own order (only before production starts). */
    @PostMapping("/customer/orders/{id}/cancel")
    public Order cancelOwnOrder(
            @PathVariable Long id,
            @RequestHeader(value = "X-User-Email", required = false) String authEmail,
            @RequestBody(required = false) Map<String, String> body) {
        String email = requireCustomer(authEmail);
        String reason = body == null ? null : body.get("reason");
        return orderService.cancelOrder(id, email, "CUSTOMER", reason);
    }

    @GetMapping("/admin/orders")
    public List<Order> getAllOrders(
            @RequestHeader(value = "X-User-Role", required = false) String authRole) {
        requireAdmin(authRole);
        return orderRepository.findAllByOrderByCreatedAtDesc();
    }

    /** Admin moves an order to PRINTING / SHIPPED / DELIVERED / CANCELLED, following the allowed flow. */
    @PatchMapping("/admin/orders/{id}/status")
    public Order updateOrderStatus(
            @PathVariable Long id,
            @RequestHeader(value = "X-User-Role", required = false) String authRole,
            @RequestBody Map<String, String> body) {
        requireAdmin(authRole);
        if (body.containsKey("paymentStatus")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Payment status cannot be edited by hand. Use the refund action for cancelled paid orders.");
        }
        return orderService.adminUpdateStatus(id, body.get("orderStatus"), body.get("note"));
    }

    /** Admin records courier, tracking number and estimated delivery. */
    @PatchMapping("/admin/orders/{id}/logistics")
    public Order updateLogistics(
            @PathVariable Long id,
            @RequestHeader(value = "X-User-Role", required = false) String authRole,
            @RequestBody Map<String, String> body) {
        requireAdmin(authRole);
        return orderService.updateLogistics(id, body);
    }

    /** Admin refunds a cancelled paid order through Razorpay. */
    @PostMapping("/admin/orders/{id}/refund")
    public Order refundOrder(
            @PathVariable Long id,
            @RequestHeader(value = "X-User-Role", required = false) String authRole) {
        requireAdmin(authRole);
        return orderService.refundOrder(id);
    }

    /** Internal: has this customer bought this product? Used by product-service for review badges. */
    @GetMapping("/internal/orders/purchased")
    public Map<String, Boolean> hasPurchased(
            @RequestHeader(value = "X-Internal-Token", required = false) String internalToken,
            @RequestHeader(value = "X-User-Role", required = false) String userRole,
            @RequestParam String email,
            @RequestParam Long productId) {
        validateInternalAccess(internalToken, userRole);
        return Map.of("purchased", orderService.hasPurchased(email, productId));
    }
}
