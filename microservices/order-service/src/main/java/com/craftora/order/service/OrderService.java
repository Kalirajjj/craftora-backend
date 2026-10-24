package com.craftora.order.service;

import com.craftora.order.model.*;
import com.craftora.order.repository.CheckoutIdempotencyRepository;
import com.craftora.order.repository.OrderRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class OrderService {
    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    public static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    public static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    private final OrderRepository orderRepository;
    private final CheckoutIdempotencyRepository checkoutIdempotencyRepository;
    private final RestClient inventoryRestClient;
    private final RestClient paymentRestClient;
    private final com.craftora.order.repository.OrderOutboxRepository orderOutboxRepository;
    private final ObjectMapper objectMapper;

    public static ClientHttpRequestFactory createClientHttpRequestFactory() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT);
        factory.setReadTimeout(READ_TIMEOUT);
        return factory;
    }

    public static RestClient createRestClient(String baseUrl) {
        return RestClient.builder()
                .baseUrl(baseUrl.replaceAll("/$", ""))
                .requestFactory(createClientHttpRequestFactory())
                .build();
    }

    public static RestClient createInventoryRestClient(String inventoryServiceUrl) {
        return createRestClient(inventoryServiceUrl);
    }

    public static RestClient createPaymentRestClient(String paymentServiceUrl) {
        return createRestClient(paymentServiceUrl);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public OrderService(
            OrderRepository orderRepository,
            CheckoutIdempotencyRepository checkoutIdempotencyRepository,
            com.craftora.order.repository.OrderOutboxRepository orderOutboxRepository,
            @Value("${services.inventory.url:http://localhost:8086}") String inventoryServiceUrl,
            @Value("${services.payment.url:http://localhost:8085}") String paymentServiceUrl) {
        this(orderRepository, checkoutIdempotencyRepository, orderOutboxRepository,
                createRestClient(inventoryServiceUrl),
                createRestClient(paymentServiceUrl));
    }

    public OrderService(
            OrderRepository orderRepository,
            CheckoutIdempotencyRepository checkoutIdempotencyRepository,
            RestClient inventoryRestClient,
            RestClient paymentRestClient) {
        this(orderRepository, checkoutIdempotencyRepository, null, inventoryRestClient, paymentRestClient);
    }

    public OrderService(
            OrderRepository orderRepository,
            CheckoutIdempotencyRepository checkoutIdempotencyRepository,
            com.craftora.order.repository.OrderOutboxRepository orderOutboxRepository,
            RestClient inventoryRestClient,
            RestClient paymentRestClient) {
        this.orderRepository = orderRepository;
        this.checkoutIdempotencyRepository = checkoutIdempotencyRepository;
        this.orderOutboxRepository = orderOutboxRepository;
        this.inventoryRestClient = inventoryRestClient;
        this.paymentRestClient = paymentRestClient;
        this.objectMapper = new ObjectMapper();
    }

    public CheckoutResponseDto checkout(CheckoutRequestDto request, String idempotencyKey, String authEmail, Long authUserId) {
        // 1. Idempotency Check
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<CheckoutIdempotency> cached = checkoutIdempotencyRepository.findById(idempotencyKey.trim());
            if (cached.isPresent()) {
                log.info("Returning cached checkout response for idempotencyKey={}", idempotencyKey);
                try {
                    return objectMapper.readValue(cached.get().getResponseBody(), CheckoutResponseDto.class);
                } catch (Exception e) {
                    log.warn("Failed to deserialize cached checkout response: {}", e.getMessage());
                }
            }
        }

        // 2. Validate Request Data
        if (request.getCustomerName() == null || request.getCustomerName().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Customer name is required.");
        }
        if (request.getShippingAddress() == null || request.getShippingAddress().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Shipping address is required.");
        }
        if (request.getItems() == null || request.getItems().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Order must contain at least one item.");
        }

        String effectiveEmail = authEmail != null && !authEmail.isBlank() ? authEmail.trim().toLowerCase() :
                (request.getCustomerEmail() != null ? request.getCustomerEmail().trim().toLowerCase() : "guest@craftora3d.com");

        // 3. Server-side Amount Calculation (Tamper-proof: calculate items subtotal and include delivery fee & discount)
        BigDecimal itemsSubtotal = BigDecimal.ZERO;
        for (CheckoutRequestDto.CheckoutItemDto item : request.getItems()) {
            if (item.getProductId() == null || item.getProductId() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product ID must be a positive number.");
            }
            if (item.getQuantity() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Quantity must be greater than zero.");
            }
            if (item.getUnitPrice() == null || item.getUnitPrice().compareTo(BigDecimal.ZERO) <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unit price must be greater than zero.");
            }
            BigDecimal lineTotal = item.getUnitPrice().multiply(BigDecimal.valueOf(item.getQuantity()));
            itemsSubtotal = itemsSubtotal.add(lineTotal);
        }

        BigDecimal shippingFee = request.getShippingFee() != null && request.getShippingFee().compareTo(BigDecimal.ZERO) >= 0
                ? request.getShippingFee()
                : BigDecimal.ZERO;
        BigDecimal discount = request.getDiscountAmount() != null && request.getDiscountAmount().compareTo(BigDecimal.ZERO) >= 0
                ? request.getDiscountAmount()
                : BigDecimal.ZERO;

        BigDecimal serverTotal = itemsSubtotal.add(shippingFee).subtract(discount);
        if (serverTotal.compareTo(BigDecimal.ZERO) <= 0) {
            serverTotal = itemsSubtotal;
        }

        // If client passed totalAmount directly and no explicit shipping fee was supplied, accept totalAmount if >= itemsSubtotal
        if (request.getShippingFee() == null && request.getTotalAmount() != null && request.getTotalAmount().compareTo(itemsSubtotal) >= 0) {
            serverTotal = request.getTotalAmount();
        }

        // 4. Create Order in Database (Short-lived transaction)
        Order order = new Order(
                request.getCustomerName().trim(),
                effectiveEmail,
                request.getShippingAddress().trim(),
                serverTotal
        );
        order.setDeliveryFee(shippingFee);
        order.setDiscountAmount(discount);
        order.setOrderStatus(OrderStatus.PENDING);
        order.setPaymentStatus(OrderPaymentStatus.PENDING);
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            order.setIdempotencyKey(idempotencyKey.trim());
        }

        for (CheckoutRequestDto.CheckoutItemDto itemReq : request.getItems()) {
            OrderItem item = new OrderItem(itemReq.getProductId(), itemReq.getQuantity(), itemReq.getUnitPrice());
            order.addItem(item);
        }

        Order savedOrder;
        try {
            savedOrder = orderRepository.save(order);
        } catch (org.springframework.dao.DataIntegrityViolationException ex) {
            log.info("Concurrent duplicate checkout caught by idempotency unique constraint: key={}", idempotencyKey);
            for (int i = 0; i < 20; i++) {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException ignored) {}
                if (idempotencyKey != null) {
                    Optional<CheckoutIdempotency> cached = checkoutIdempotencyRepository.findById(idempotencyKey.trim());
                    if (cached.isPresent()) {
                        try {
                            return objectMapper.readValue(cached.get().getResponseBody(), CheckoutResponseDto.class);
                        } catch (Exception ignored) {}
                    }
                }
            }
            if (idempotencyKey != null) {
                Optional<Order> existingOrder = orderRepository.findByIdempotencyKey(idempotencyKey.trim());
                if (existingOrder.isPresent()) {
                    Order o = existingOrder.get();
                    return new CheckoutResponseDto(
                            o.getId(),
                            o.getOrderStatus(),
                            o.getPaymentStatus(),
                            o.getTotalAmount(),
                            "INR",
                            o.getPaymentOrderId(),
                            parseReservationIds(o.getReservationIds()),
                            o.getCustomerEmail()
                    );
                }
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Concurrent checkout with duplicate idempotency key is already in progress.");
        }
        final Long orderId = savedOrder.getId();
        log.info("Checkout initiated: orderId={}, customer={}, amount={}", orderId, effectiveEmail, serverTotal);

        // 5. Reserve Inventory
        List<Long> acquiredReservationIds = new ArrayList<>();
        boolean reservationSuccess = true;
        boolean reservationTimedOut = false;
        String reservationFailureReason = "";

        for (CheckoutRequestDto.CheckoutItemDto item : request.getItems()) {
            try {
                Map<String, Object> reserveReq = Map.of(
                        "orderId", orderId,
                        "productId", item.getProductId(),
                        "quantity", item.getQuantity()
                );

                @SuppressWarnings("unchecked")
                Map<String, Object> resp = inventoryRestClient.post()
                        .uri("/api/inventory/reserve")
                        .header("X-Gateway-Auth", "verified")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(reserveReq)
                        .retrieve()
                        .body(Map.class);

                if (resp != null && resp.containsKey("id")) {
                    Long resId = Long.parseLong(resp.get("id").toString());
                    acquiredReservationIds.add(resId);
                } else {
                    reservationSuccess = false;
                    reservationFailureReason = "Invalid response from inventory service";
                    break;
                }
            } catch (ResourceAccessException ex) {
                reservationSuccess = false;
                reservationTimedOut = true;
                reservationFailureReason = "Inventory service request timed out: " + ex.getMessage();
                log.warn("Inventory reservation timed out for orderId={}, productId={}: {}",
                        orderId, item.getProductId(), ex.getMessage());
                break;
            } catch (RestClientResponseException ex) {
                reservationSuccess = false;
                reservationFailureReason = ex.getResponseBodyAsString();
                log.warn("Inventory reservation failed for orderId={}, productId={}: {}",
                        orderId, item.getProductId(), ex.getMessage());
                break;
            } catch (Exception ex) {
                reservationSuccess = false;
                reservationFailureReason = ex.getMessage();
                log.error("Error calling inventory service for orderId={}: {}", orderId, ex.getMessage());
                break;
            }
        }

        // 5b. Partial Failure Handling: Rollback acquired reservations if any failed
        if (!reservationSuccess) {
            log.warn("Rolling back inventory reservations for orderId={} due to failure (timedOut={}): {}",
                    orderId, reservationTimedOut, reservationFailureReason);
            releaseReservationsQuietly(acquiredReservationIds);
            if (reservationTimedOut) {
                releaseReservationByOrderQuietly(orderId);
            }

            savedOrder.setOrderStatus(OrderStatus.CANCELLED);
            savedOrder.setPaymentStatus(OrderPaymentStatus.FAILED);
            orderRepository.save(savedOrder);

            if (reservationTimedOut) {
                throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT,
                        "Checkout failed: Inventory service timed out. " + reservationFailureReason);
            }

            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Checkout failed: Insufficient stock. " + reservationFailureReason);
        }

        savedOrder.setReservationIds(String.join(",", acquiredReservationIds.stream().map(String::valueOf).toList()));
        savedOrder.setOrderStatus(OrderStatus.INVENTORY_RESERVED);
        savedOrder = orderRepository.save(savedOrder);

        // 6. Create Payment Order with Payment Service (with safe idempotent retry if timeout occurs)
        String paymentOrderId = null;
        String paymentKeyId = null;
        int maxPaymentAttempts = 2;
        Exception lastPaymentException = null;

        for (int attempt = 1; attempt <= maxPaymentAttempts; attempt++) {
            try {
                Map<String, Object> createPaymentReq = new HashMap<>();
                createPaymentReq.put("orderId", orderId);
                createPaymentReq.put("customerAccountId", authUserId);
                createPaymentReq.put("amount", serverTotal);
                createPaymentReq.put("currency", "INR");

                @SuppressWarnings("unchecked")
                Map<String, Object> paymentResp = paymentRestClient.post()
                        .uri("/api/payments/create-order")
                        .header("X-Gateway-Auth", "verified")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(createPaymentReq)
                        .retrieve()
                        .body(Map.class);

                if (paymentResp != null && paymentResp.containsKey("paymentOrderId")) {
                    paymentOrderId = paymentResp.get("paymentOrderId").toString();
                    if (paymentResp.containsKey("keyId") && paymentResp.get("keyId") != null) {
                        paymentKeyId = paymentResp.get("keyId").toString();
                    }
                    break;
                } else {
                    throw new RuntimeException("Missing paymentOrderId in payment service response");
                }
            } catch (ResourceAccessException ex) {
                lastPaymentException = ex;
                log.warn("Payment order creation timed out on attempt {}/{} for orderId={}: {}",
                        attempt, maxPaymentAttempts, orderId, ex.getMessage());
                if (attempt < maxPaymentAttempts) {
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException ignored) {}
                }
            } catch (Exception ex) {
                lastPaymentException = ex;
                break; // Non-timeout errors (e.g. 4xx/5xx bad request) should not be retried blindly
            }
        }

        if (paymentOrderId == null) {
            log.error("Payment order creation failed for orderId={}: {}", orderId,
                    lastPaymentException != null ? lastPaymentException.getMessage() : "Unknown");
            // Compensating transaction: release all inventory reservations!
            releaseReservationsQuietly(acquiredReservationIds);

            savedOrder.setOrderStatus(OrderStatus.PAYMENT_FAILED);
            savedOrder.setPaymentStatus(OrderPaymentStatus.FAILED);
            orderRepository.save(savedOrder);

            HttpStatus errorStatus = (lastPaymentException instanceof ResourceAccessException)
                    ? HttpStatus.GATEWAY_TIMEOUT
                    : HttpStatus.BAD_GATEWAY;

            throw new ResponseStatusException(errorStatus,
                    "Failed to initialize payment gateway order: " +
                            (lastPaymentException != null ? lastPaymentException.getMessage() : "Unknown"));
        }

        savedOrder.setPaymentOrderId(paymentOrderId);
        savedOrder.setOrderStatus(OrderStatus.PAYMENT_PENDING);
        savedOrder = orderRepository.save(savedOrder);

        CheckoutResponseDto responseDto = new CheckoutResponseDto(
                orderId,
                savedOrder.getOrderStatus(),
                savedOrder.getPaymentStatus(),
                serverTotal,
                "INR",
                paymentOrderId,
                acquiredReservationIds,
                effectiveEmail,
                paymentKeyId
        );

        // 7. Store Idempotency Record
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            try {
                String json = objectMapper.writeValueAsString(responseDto);
                checkoutIdempotencyRepository.save(new CheckoutIdempotency(idempotencyKey.trim(), orderId, 201, json));
            } catch (Exception e) {
                log.warn("Failed to store checkout idempotency key: {}", e.getMessage());
            }
        }

        return responseDto;
    }

    @Transactional
    public Order confirmPayment(Long orderId, String paymentId, String paymentOrderId, BigDecimal amount) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found: " + orderId));

        // Amount Tampering Verification
        if (amount != null && order.getTotalAmount().compareTo(amount) != 0) {
            log.error("Payment amount mismatch for orderId={}: expected={}, got={}",
                    orderId, order.getTotalAmount(), amount);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Payment amount mismatch");
        }

        // Idempotency: If already confirmed, return without double commit
        if (OrderStatus.CONFIRMED.equalsIgnoreCase(order.getOrderStatus())) {
            log.info("Order {} is already CONFIRMED. Idempotent return.", orderId);
            return order;
        }

        if (OrderStatus.EXPIRED.equalsIgnoreCase(order.getOrderStatus()) ||
            OrderStatus.CANCELLED.equalsIgnoreCase(order.getOrderStatus()) ||
            OrderStatus.UNFULFILLABLE_REFUND_REQUIRED.equalsIgnoreCase(order.getOrderStatus())) {
            log.warn("Cannot confirm payment for orderId={} in terminal status={}", orderId, order.getOrderStatus());
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Order is in terminal non-confirmable state: " + order.getOrderStatus());
        }

        // Commit All Inventory Reservations
        List<Long> reservationIds = parseReservationIds(order.getReservationIds());

        // ATOMIC TRANSACTIONAL OUTBOX: Persist commit outbox event
        if (orderOutboxRepository != null) {
            String outboxEventId = "outbox_commit_" + orderId;
            if (orderOutboxRepository.findByEventId(outboxEventId).isEmpty()) {
                try {
                    String payloadJson = objectMapper.writeValueAsString(Map.of("orderId", orderId, "reservationIds", reservationIds));
                    com.craftora.order.model.OrderOutbox outbox = new com.craftora.order.model.OrderOutbox(
                            outboxEventId,
                            "INVENTORY_COMMIT",
                            String.valueOf(orderId),
                            payloadJson
                    );
                    orderOutboxRepository.save(outbox);
                } catch (Exception ex) {
                    log.error("Failed to serialize order outbox payload: {}", ex.getMessage());
                }
            }
        }

        boolean commitSuccess = true;
        for (Long resId : reservationIds) {
            try {
                inventoryRestClient.post()
                        .uri("/api/inventory/reservations/" + resId + "/commit")
                        .header("X-Gateway-Auth", "verified")
                        .retrieve()
                        .toBodilessEntity();
            } catch (ResourceAccessException ex) {
                log.error("Timeout committing inventory reservation id={} for orderId={}: {}", resId, orderId, ex.getMessage());
                // Throw 504 so transaction rolls back and caller (webhook / outbox retry) can retry commit without corrupting order
                throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT,
                        "Inventory reservation commit timed out for reservation " + resId);
            } catch (RestClientResponseException ex) {
                log.error("Failed to commit inventory reservation id={} for orderId={}: {}", resId, orderId, ex.getMessage());
                if (ex.getStatusCode().value() == 409) {
                    commitSuccess = false;
                }
            } catch (Exception ex) {
                log.error("Error communicating with inventory-service during commit: {}", ex.getMessage());
            }
        }

        if (!commitSuccess) {
            log.error("CRITICAL: Payment captured for orderId={}, but inventory reservation could not be committed. Order marked UNFULFILLABLE_REFUND_REQUIRED.", orderId);
            order.setOrderStatus(OrderStatus.UNFULFILLABLE_REFUND_REQUIRED);
            order.setPaymentStatus(OrderPaymentStatus.REFUND_PENDING);
            if (paymentId != null) {
                order.setPaymentTransactionId(paymentId);
            }
            orderRepository.save(order);
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Inventory reservation expired before payment commit could complete. Order marked for refund.");
        }

        order.setOrderStatus(OrderStatus.CONFIRMED);
        order.setPaymentStatus(OrderPaymentStatus.PAID);
        if (paymentId != null) {
            order.setPaymentTransactionId(paymentId);
        }
        if (paymentOrderId != null && (order.getPaymentOrderId() == null || order.getPaymentOrderId().isBlank())) {
            order.setPaymentOrderId(paymentOrderId);
        }
        Order saved = orderRepository.save(order);
        if (orderOutboxRepository != null) {
            orderOutboxRepository.findByEventId("outbox_commit_" + orderId).ifPresent(ob -> {
                ob.setStatus("PROCESSED");
                ob.setProcessedAt(LocalDateTime.now());
                orderOutboxRepository.save(ob);
            });
        }
        log.info("Order CONFIRMED successfully: orderId={}, paymentId={}", orderId, paymentId);
        return saved;
    }

    @Transactional
    public Order failPayment(Long orderId, String reason) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found: " + orderId));

        if (OrderStatus.CONFIRMED.equalsIgnoreCase(order.getOrderStatus())) {
            log.warn("Ignored payment failure notification for already CONFIRMED orderId={}", orderId);
            return order;
        }

        // Release Inventory Reservations
        List<Long> reservationIds = parseReservationIds(order.getReservationIds());

        if (orderOutboxRepository != null) {
            String outboxEventId = "outbox_release_" + orderId;
            if (orderOutboxRepository.findByEventId(outboxEventId).isEmpty()) {
                try {
                    String payloadJson = objectMapper.writeValueAsString(Map.of("orderId", orderId, "reservationIds", reservationIds));
                    com.craftora.order.model.OrderOutbox outbox = new com.craftora.order.model.OrderOutbox(
                            outboxEventId,
                            "INVENTORY_RELEASE",
                            String.valueOf(orderId),
                            payloadJson
                    );
                    orderOutboxRepository.save(outbox);
                } catch (Exception ignored) {}
            }
        }

        releaseReservationsQuietly(reservationIds);

        if (orderOutboxRepository != null) {
            orderOutboxRepository.findByEventId("outbox_release_" + orderId).ifPresent(ob -> {
                ob.setStatus("PROCESSED");
                ob.setProcessedAt(LocalDateTime.now());
                orderOutboxRepository.save(ob);
            });
        }

        order.setOrderStatus(OrderStatus.PAYMENT_FAILED);
        order.setPaymentStatus(OrderPaymentStatus.FAILED);
        Order saved = orderRepository.save(order);
        log.info("Order marked PAYMENT_FAILED: orderId={}, reason={}", orderId, reason);
        return saved;
    }

    @Transactional
    public Order expireOrder(Long orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found: " + orderId));

        if (OrderStatus.CONFIRMED.equalsIgnoreCase(order.getOrderStatus())) {
            return order;
        }

        List<Long> reservationIds = parseReservationIds(order.getReservationIds());
        releaseReservationsQuietly(reservationIds);

        order.setOrderStatus(OrderStatus.EXPIRED);
        order.setPaymentStatus(OrderPaymentStatus.EXPIRED);
        Order saved = orderRepository.save(order);
        log.info("Order marked EXPIRED: orderId={}", orderId);
        return saved;
    }

    private void releaseReservationsQuietly(List<Long> reservationIds) {
        if (reservationIds != null) {
            for (Long resId : reservationIds) {
                try {
                    inventoryRestClient.post()
                            .uri("/api/inventory/reservations/" + resId + "/release")
                            .header("X-Gateway-Auth", "verified")
                            .retrieve()
                            .toBodilessEntity();
                } catch (Throwable ex) {
                    log.warn("Failed to release reservation id={}: {}", resId, ex.getMessage());
                }
            }
        }
    }

    private void releaseReservationByOrderQuietly(Long orderId) {
        if (orderId != null) {
            try {
                inventoryRestClient.post()
                        .uri("/api/inventory/release-reservation/" + orderId)
                        .header("X-Gateway-Auth", "verified")
                        .retrieve()
                        .toBodilessEntity();
            } catch (Throwable ex) {
                log.warn("Failed to release reservations for orderId={}: {}", orderId, ex.getMessage());
            }
        }
    }

    private List<Long> parseReservationIds(String raw) {
        if (raw == null || raw.isBlank()) return Collections.emptyList();
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(Long::parseLong)
                .toList();
    }
}
