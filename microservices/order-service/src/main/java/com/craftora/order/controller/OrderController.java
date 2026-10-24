package com.craftora.order.controller;

import com.craftora.order.model.Order;
import com.craftora.order.model.OrderItem;
import com.craftora.order.repository.OrderRepository;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
public class OrderController {
    private final OrderRepository orderRepository;
    private final com.craftora.order.service.OrderService orderService;
    private final String internalSecret;

    public OrderController(
            OrderRepository orderRepository,
            com.craftora.order.service.OrderService orderService,
            @Value("${internal.service.secret:craftora_internal_secret_dev}") String internalSecret) {
        this.orderRepository = orderRepository;
        this.orderService = orderService;
        this.internalSecret = internalSecret;
    }

    private void validateInternalAccess(String internalToken) {
        if (internalToken == null || internalToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied: Internal service authorization required.");
        }
        byte[] tokenBytes = internalToken.getBytes(StandardCharsets.UTF_8);
        byte[] secretBytes = internalSecret.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(tokenBytes, secretBytes)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied: Invalid internal service credentials.");
        }
    }

    @PostMapping("/orders/checkout")
    public ResponseEntity<com.craftora.order.model.CheckoutResponseDto> checkout(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-User-Email", required = false) String authEmail,
            @RequestHeader(value = "X-User-Id", required = false) Long authUserId,
            @RequestBody com.craftora.order.model.CheckoutRequestDto request) {
        var response = orderService.checkout(request, idempotencyKey, authEmail, authUserId);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PostMapping("/orders/{id}/confirm-payment")
    public ResponseEntity<Order> confirmPayment(
            @PathVariable Long id,
            @RequestHeader(value = "X-Internal-Token", required = false) String internalToken,
            @RequestBody com.craftora.order.model.PaymentConfirmationRequestDto request) {
        validateInternalAccess(internalToken);
        Order confirmed = orderService.confirmPayment(id, request.getPaymentId(), request.getPaymentOrderId(), request.getAmount());
        return ResponseEntity.ok(confirmed);
    }

    @PostMapping("/orders/{id}/fail-payment")
    public ResponseEntity<Order> failPayment(
            @PathVariable Long id,
            @RequestHeader(value = "X-Internal-Token", required = false) String internalToken,
            @RequestBody(required = false) com.craftora.order.model.PaymentFailureRequestDto request) {
        validateInternalAccess(internalToken);
        String reason = request != null ? request.getReason() : "Payment failed";
        Order failed = orderService.failPayment(id, reason);
        return ResponseEntity.ok(failed);
    }

    @PostMapping("/orders/{id}/expire")
    public ResponseEntity<Order> expireOrder(
            @PathVariable Long id,
            @RequestHeader(value = "X-Internal-Token", required = false) String internalToken) {
        validateInternalAccess(internalToken);
        Order expired = orderService.expireOrder(id);
        return ResponseEntity.ok(expired);
    }

    @PostMapping("/orders")
    public ResponseEntity<Order> createOrder(
            @RequestHeader(value = "X-User-Email", required = false) String authEmail,
            @RequestHeader(value = "X-User-Id", required = false) Long authUserId,
            @RequestBody CreateOrderRequest request) {
        if (authEmail == null || authEmail.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User authentication required to place an order.");
        }
        if (request.customerName() == null || request.customerName().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Customer name is required.");
        }
        if (request.shippingAddress() == null || request.shippingAddress().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Shipping address is required.");
        }
        if (request.totalAmount() == null || request.totalAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Total amount must be greater than zero.");
        }

        Order order = new Order(
                request.customerName().trim(),
                authEmail.trim().toLowerCase(),
                request.shippingAddress().trim(),
                request.totalAmount()
        );

        if (request.items() != null) {
            for (OrderItemRequest itemReq : request.items()) {
                OrderItem item = new OrderItem(itemReq.productId(), itemReq.quantity(), itemReq.unitPrice());
                order.addItem(item);
            }
        }

        Order saved = orderRepository.save(order);
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    @GetMapping("/orders/{id}")
    public Order getOrderById(
            @PathVariable Long id,
            @RequestHeader(value = "X-User-Email", required = false) String authEmail,
            @RequestHeader(value = "X-User-Role", required = false) String authRole) {
        Order order = orderRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found."));

        boolean isAdmin = "ROLE_ADMIN".equals(authRole);
        boolean isOwner = authEmail != null && authEmail.trim().equalsIgnoreCase(order.getCustomerEmail());

        if (!isAdmin && !isOwner) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied: You do not own this order.");
        }
        return order;
    }

    @GetMapping("/customer/orders")
    public List<Order> getCustomerOrders(
            @RequestHeader(value = "X-User-Email", required = false) String authEmail) {
        if (authEmail == null || authEmail.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required to view orders.");
        }
        return orderRepository.findAllByCustomerEmailIgnoreCaseOrderByCreatedAtDesc(authEmail.trim());
    }

    @GetMapping("/admin/orders")
    public List<Order> getAllOrders(
            @RequestHeader(value = "X-User-Role", required = false) String authRole) {
        if (!"ROLE_ADMIN".equals(authRole)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin access required.");
        }
        return orderRepository.findAllByOrderByCreatedAtDesc();
    }

    @PatchMapping("/admin/orders/{id}/status")
    public Order updateOrderStatus(
            @PathVariable Long id,
            @RequestHeader(value = "X-User-Role", required = false) String authRole,
            @RequestBody Map<String, String> body) {
        if (!"ROLE_ADMIN".equals(authRole)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin access required.");
        }
        Order order = orderRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found."));

        if (body.containsKey("orderStatus")) {
            order.setOrderStatus(body.get("orderStatus"));
        }
        if (body.containsKey("paymentStatus")) {
            order.setPaymentStatus(body.get("paymentStatus"));
        }

        return orderRepository.save(order);
    }

    public record CreateOrderRequest(
            String customerName,
            String customerEmail,
            String shippingAddress,
            BigDecimal totalAmount,
            List<OrderItemRequest> items
    ) {}

    public record OrderItemRequest(
            Long productId,
            int quantity,
            BigDecimal unitPrice
    ) {}
}
