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
    private RestClient productRestClient;
    private OfferService offerService;
    /** Store settings (COD_STATES). Optional so the test constructors keep working. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private StoreSettingService storeSettings;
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
                .requestInterceptor(com.craftora.order.config.InternalAuthFilter.outgoingInterceptor())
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
            @Value("${services.payment.url:http://localhost:8085}") String paymentServiceUrl,
            @Value("${services.product.url:http://localhost:8082}") String productServiceUrl,
            OfferService offerService) {
        this(orderRepository, checkoutIdempotencyRepository, orderOutboxRepository,
                createRestClient(inventoryServiceUrl),
                createRestClient(paymentServiceUrl));
        this.productRestClient = createRestClient(productServiceUrl);
        this.offerService = offerService;
    }

    /** Test hook: supply the product-service client and offer rules. */
    public void setPricingDependencies(RestClient productRestClient, OfferService offerService) {
        this.productRestClient = productRestClient;
        this.offerService = offerService;
    }

    /** A product as the product service currently prices it. */
    public record PricedProduct(Long id, String name, BigDecimal price, boolean inStock, String image,
                                List<FieldRule> customizationFields) {
        public PricedProduct(Long id, String name, BigDecimal price, boolean inStock, String image) {
            this(id, name, price, inStock, image, List.of());
        }
    }

    /** A customization field the admin set on the product (e.g. "Key Chain Name", text, max 20). */
    public record FieldRule(String label, String type, boolean required, Integer maxLength, List<String> options,
                            String showWhenField, String showWhenValue) {}

    /**
     * Accepts Indian mobile numbers in common formats (+91 98765 43210, 098765-43210, 9876543210)
     * and returns the 10-digit number, or null if it isn't valid.
     */
    static String normalisePhone(String raw) {
        if (raw == null) return null;
        String digits = raw.replaceAll("\\D", "");
        if (digits.length() == 12 && digits.startsWith("91")) digits = digits.substring(2);
        else if (digits.length() == 11 && digits.startsWith("0")) digits = digits.substring(1);
        return digits.matches("[6-9]\\d{9}") ? digits : null;
    }

    /** Looks up the live price for a product. Never trusts prices sent by the browser. */
    PricedProduct fetchProduct(Long productId) {
        if (productRestClient == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Product pricing is unavailable.");
        }
        Map<?, ?> body;
        try {
            body = productRestClient.get()
                    .uri("/api/products/{id}", productId)
                    .retrieve()
                    .body(Map.class);
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 404) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product " + productId + " is no longer available.");
            }
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not load product " + productId + " for pricing.");
        } catch (ResourceAccessException ex) {
            throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "Product service timed out while pricing your order.");
        }
        if (body == null || body.get("price") == null) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Product " + productId + " has no price.");
        }
        BigDecimal price = new BigDecimal(body.get("price").toString());
        if (price.signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product " + productId + " is not for sale.");
        }
        boolean inStock = !Boolean.FALSE.equals(body.get("inStock"));
        String name = body.get("name") == null ? null : body.get("name").toString();
        Object img = body.get("image") != null ? body.get("image") : body.get("imageUrl");
        String image = img == null ? null : img.toString();
        if (image != null && image.length() > 1000) image = null;
        return new PricedProduct(productId, name, price, inStock, image, parseFieldRules(body.get("customizationFields")));
    }

    private static List<FieldRule> parseFieldRules(Object raw) {
        if (!(raw instanceof List<?> list)) return List.of();
        List<FieldRule> rules = new ArrayList<>();
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m) || m.get("label") == null) continue;
            String type = m.get("type") == null ? "TEXT" : m.get("type").toString().toUpperCase();
            boolean required = !Boolean.FALSE.equals(m.get("required"));
            Integer maxLength = m.get("maxLength") instanceof Number n ? n.intValue() : null;
            List<String> options = m.get("options") instanceof List<?> ol
                    ? ol.stream().filter(Objects::nonNull).map(Object::toString).toList()
                    : List.of();
            String whenField = m.get("showWhenField") == null ? null : m.get("showWhenField").toString().trim();
            String whenValue = m.get("showWhenValue") == null ? null : m.get("showWhenValue").toString().trim();
            rules.add(new FieldRule(m.get("label").toString().trim(), type, required, maxLength, options,
                    whenField == null || whenField.isEmpty() ? null : whenField, whenValue));
        }
        return rules;
    }

    /**
     * Checks what the customer entered against the product's customization fields: required fields
     * filled, text within its max length, dropdown values from the allowed list. Unknown fields are dropped.
     */
    static List<OrderItemCustomization> validateCustomization(PricedProduct product,
                                                              List<CheckoutRequestDto.CustomizationEntryDto> entered,
                                                              int quantity) {
        List<OrderItemCustomization> result = new ArrayList<>();
        List<FieldRule> rules = product.customizationFields() == null ? List.of() : product.customizationFields();
        if (rules.isEmpty()) return result;
        // Values tagged with a unit number are per item ("Item 2: Name = Ravi"); untagged values apply to all.
        boolean perUnit = entered != null && entered.stream().anyMatch(e -> e != null && e.getUnit() != null);
        String productName = product.name() != null ? product.name() : "Product " + product.id();
        if (!perUnit) {
            result.addAll(validateUnit(rules, entered, null, productName));
            return result;
        }
        for (int unit = 1; unit <= quantity; unit++) {
            final int u = unit;
            List<CheckoutRequestDto.CustomizationEntryDto> forUnit = entered.stream()
                    .filter(e -> e != null && e.getUnit() != null && e.getUnit() == u).toList();
            result.addAll(validateUnit(rules, forUnit, u, productName + " (item " + u + ")"));
        }
        return result;
    }

    private static List<OrderItemCustomization> validateUnit(List<FieldRule> rules,
                                                             List<CheckoutRequestDto.CustomizationEntryDto> entered,
                                                             Integer unit, String productName) {
        List<OrderItemCustomization> result = new ArrayList<>();
        Map<String, String> given = new HashMap<>();
        if (entered != null) {
            for (CheckoutRequestDto.CustomizationEntryDto e : entered) {
                if (e == null || e.getLabel() == null) continue;
                given.put(e.getLabel().trim().toLowerCase(), e.getValue() == null ? "" : e.getValue().trim());
            }
        }
        for (FieldRule rule : rules) {
            // Conditional field (e.g. "Colour 2" only for "Dual colour"): skip it when its condition isn't met.
            if (rule.showWhenField() != null
                    && !String.valueOf(rule.showWhenValue()).equals(given.getOrDefault(rule.showWhenField().toLowerCase(), ""))) {
                continue;
            }
            String value = given.getOrDefault(rule.label().toLowerCase(), "");
            if (value.isEmpty()) {
                if (rule.required()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            productName + ": please enter \"" + rule.label() + "\".");
                }
                continue;
            }
            if ("SELECT".equals(rule.type())) {
                if (rule.options().stream().noneMatch(opt -> opt.equals(value))) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            productName + ": \"" + value + "\" is not a valid choice for \"" + rule.label() + "\".");
                }
            } else {
                int max = rule.maxLength() != null && rule.maxLength() > 0 ? Math.min(rule.maxLength(), 500) : 500;
                if (value.length() > max) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            productName + ": \"" + rule.label() + "\" can be at most " + max + " characters.");
                }
            }
            result.add(new OrderItemCustomization(rule.label(), value, unit));
        }
        return result;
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
        // 0. Store paused by the owner: no new orders (customers can still browse and use the cart)
        if (storeSettings != null && !storeSettings.storeOnline()) {
            String msg = storeSettings.text(StoreSettingService.STORE_OFFLINE_MESSAGE, "");
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    msg == null || msg.isBlank() ? "Sorry, we're not taking orders right now. Please try again later." : msg.trim());
        }
        // 0b. Cash on Delivery only for allowed states (checked first, before anything is saved or reserved)
        if (request != null && "COD".equalsIgnoreCase(request.getPaymentMethod() == null ? null : request.getPaymentMethod().trim())) {
            requireCodState(request.getShippingState());
        }
        // 1. Idempotency Check
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<CheckoutIdempotency> cached = checkoutIdempotencyRepository.findById(idempotencyKey.trim());
            if (cached.isPresent()) {
                log.info("Returning cached checkout response for idempotencyKey={}", idempotencyKey);
                CheckoutResponseDto replay = null;
                try {
                    replay = objectMapper.readValue(cached.get().getResponseBody(), CheckoutResponseDto.class);
                } catch (Exception e) {
                    log.warn("Failed to deserialize cached checkout response: {}", e.getMessage());
                }
                if (replay != null) {
                    // Only replay a checkout to the customer who created it
                    if (authEmail == null || replay.getCustomerEmail() == null
                            || !replay.getCustomerEmail().equalsIgnoreCase(authEmail.trim())) {
                        throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key already used.");
                    }
                    return replay;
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
        String phone = normalisePhone(request.getCustomerPhone());
        if (phone == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A valid 10-digit mobile number is required for delivery.");
        }
        if (request.getItems() == null || request.getItems().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Order must contain at least one item.");
        }

        if (authEmail == null || authEmail.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in to place an order.");
        }
        String effectiveEmail = authEmail.trim().toLowerCase();
        if (request.getItems().size() > 50) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Too many items in one order.");
        }

        // 3. Server-side pricing. Prices come from the product service and the shipping fee and
        //    coupon discount are calculated here. Any prices or totals sent by the browser are ignored.
        BigDecimal itemsSubtotal = BigDecimal.ZERO;
        Map<Long, PricedProduct> priced = new HashMap<>();
        for (CheckoutRequestDto.CheckoutItemDto item : request.getItems()) {
            if (item.getProductId() == null || item.getProductId() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product ID must be a positive number.");
            }
            if (item.getQuantity() <= 0 || item.getQuantity() > 100) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Quantity must be between 1 and 100.");
            }
            PricedProduct product = priced.computeIfAbsent(item.getProductId(), this::fetchProduct);
            // Fail early (before any stock is reserved) if personalisation details are missing or invalid.
            validateCustomization(product, item.getCustomization(), Math.max(1, item.getQuantity()));
            if (!product.inStock()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        (product.name() != null ? product.name() : "Product " + product.id()) + " is out of stock.");
            }
            itemsSubtotal = itemsSubtotal.add(product.price().multiply(BigDecimal.valueOf(item.getQuantity())));
        }

        if (offerService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Pricing rules are unavailable.");
        }
        OfferService.Quote quote = offerService.quote(itemsSubtotal, request.getShippingMethod(),
                request.getCouponCode(), effectiveEmail, phone);
        BigDecimal shippingFee = quote.shippingFee();
        BigDecimal discount = quote.discount();
        // Gift wrap: product rows the customer ticked, charged per unit (store setting GIFT_WRAP_FEE).
        int giftWrapCount = request.getItems().stream()
                .filter(CheckoutRequestDto.CheckoutItemDto::isGiftWrap)
                .mapToInt(i -> Math.max(0, i.getQuantity())).sum();
        BigDecimal giftWrapUnit = storeSettings == null ? new BigDecimal("25")
                : storeSettings.number(StoreSettingService.GIFT_WRAP_FEE, new BigDecimal("25")).max(BigDecimal.ZERO);
        BigDecimal giftWrapFee = giftWrapUnit.multiply(BigDecimal.valueOf(giftWrapCount));
        BigDecimal serverTotal = quote.total().add(giftWrapFee);
        if (serverTotal.signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Order total must be greater than zero.");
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
        order.setGiftWrapCount(giftWrapCount);
        order.setGiftWrapFee(giftWrapFee);
        order.setCustomerPhone(phone);
        order.setShippingMethod(quote.shippingMethod());
        order.setCouponCode(quote.appliedOffer() != null ? quote.appliedOffer().getCode() : null);
        boolean cashOnDelivery = "COD".equalsIgnoreCase(request.getPaymentMethod() == null ? null : request.getPaymentMethod().trim());
        order.setPaymentMethod(cashOnDelivery ? "COD" : "ONLINE");
        order.setOrderStatus(OrderStatus.PENDING);
        order.setPaymentStatus(OrderPaymentStatus.PENDING);
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            order.setIdempotencyKey(idempotencyKey.trim());
        }

        for (CheckoutRequestDto.CheckoutItemDto itemReq : request.getItems()) {
            PricedProduct product = priced.get(itemReq.getProductId());
            OrderItem item = new OrderItem(itemReq.getProductId(), itemReq.getQuantity(), product.price());
            item.setProductName(product.name());
            item.setProductImage(product.image());
            if (itemReq.getSelectedColor() != null && !itemReq.getSelectedColor().isBlank()) {
                String color = itemReq.getSelectedColor().trim();
                item.setSelectedColor(color.length() > 60 ? color.substring(0, 60) : color);
            }
            item.setCustomization(validateCustomization(product, itemReq.getCustomization(),
                    Math.max(1, itemReq.getQuantity())));
            item.setGiftWrap(itemReq.isGiftWrap());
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
                    if (!o.getCustomerEmail().equalsIgnoreCase(effectiveEmail)) {
                        throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency key already used.");
                    }
                    String st = String.valueOf(o.getOrderStatus()).toUpperCase();
                    if (OrderStatus.PAYMENT_FAILED.equals(st) || OrderStatus.CANCELLED.equals(st) || OrderStatus.EXPIRED.equals(st)) {
                        // The earlier attempt with this key failed. Do not hand it back as a live order
                        // (it has no Razorpay order); the client must start a fresh attempt.
                        throw new ResponseStatusException(HttpStatus.CONFLICT,
                                "Your previous checkout attempt did not complete. Please try again.");
                    }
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

        // 5c. Cash / UPI on Delivery: no online payment. Commit the stock and confirm the order now;
        //     the courier collects the money and the admin marks it paid by setting DELIVERED.
        if (cashOnDelivery) {
            return confirmCashOnDeliveryOrder(savedOrder, acquiredReservationIds, idempotencyKey, effectiveEmail);
        }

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

    private CheckoutResponseDto confirmCashOnDeliveryOrder(Order savedOrder, List<Long> reservationIds,
                                                           String idempotencyKey, String effectiveEmail) {
        Long orderId = savedOrder.getId();
        List<Long> uncommitted = new ArrayList<>();
        for (Long resId : reservationIds) {
            try {
                inventoryRestClient.post()
                        .uri("/api/inventory/reservations/" + resId + "/commit")
                        .header("X-Gateway-Auth", "verified")
                        .retrieve()
                        .toBodilessEntity();
            } catch (RestClientResponseException ex) {
                if (ex.getStatusCode().value() == 409) {
                    // Reservation already gone: stock can no longer be guaranteed. Nothing was paid, so just cancel.
                    log.warn("COD orderId={}: reservation {} could not be committed: {}", orderId, resId, ex.getMessage());
                    releaseReservationsQuietly(reservationIds);
                    savedOrder.setOrderStatus(OrderStatus.CANCELLED);
                    savedOrder.setPaymentStatus(OrderPaymentStatus.CANCELLED);
                    orderRepository.save(savedOrder);
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "Checkout failed: the items are no longer reserved. Please try again.");
                }
                uncommitted.add(resId);
                log.error("COD orderId={}: commit of reservation {} failed, outbox will retry: {}", orderId, resId, ex.getMessage());
            } catch (Exception ex) {
                // Timeout or network error: retried by the outbox worker below.
                uncommitted.add(resId);
                log.warn("COD orderId={}: commit of reservation {} deferred to outbox: {}", orderId, resId, ex.getMessage());
            }
        }

        if (!uncommitted.isEmpty() && orderOutboxRepository != null) {
            String outboxEventId = "outbox_commit_" + orderId;
            if (orderOutboxRepository.findByEventId(outboxEventId).isEmpty()) {
                try {
                    String payloadJson = objectMapper.writeValueAsString(Map.of("orderId", orderId, "reservationIds", uncommitted));
                    orderOutboxRepository.save(new com.craftora.order.model.OrderOutbox(
                            outboxEventId, "INVENTORY_COMMIT", String.valueOf(orderId), payloadJson));
                } catch (Exception ex) {
                    log.error("Failed to queue inventory commit for COD orderId={}: {}", orderId, ex.getMessage());
                }
            }
        }

        savedOrder.setOrderStatus(OrderStatus.CONFIRMED);
        savedOrder.setPaymentStatus(OrderPaymentStatus.COD_PENDING);
        savedOrder = orderRepository.save(savedOrder);
        queueAdminNewOrderEmail(orderId);
        log.info("COD order CONFIRMED: orderId={}, customer={}, amount={}", orderId, effectiveEmail, savedOrder.getTotalAmount());

        CheckoutResponseDto responseDto = new CheckoutResponseDto(
                orderId,
                savedOrder.getOrderStatus(),
                savedOrder.getPaymentStatus(),
                savedOrder.getTotalAmount(),
                "INR",
                null,
                reservationIds,
                effectiveEmail,
                null
        );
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
        if (OrderStatus.PAID_STATES.contains(String.valueOf(order.getOrderStatus()).toUpperCase())) {
            log.info("Order {} is already paid ({}). Idempotent return.", orderId, order.getOrderStatus());
            return order;
        }

        if (OrderStatus.EXPIRED.equalsIgnoreCase(order.getOrderStatus()) ||
            OrderStatus.CANCELLED.equalsIgnoreCase(order.getOrderStatus()) ||
            OrderStatus.UNFULFILLABLE_REFUND_REQUIRED.equalsIgnoreCase(order.getOrderStatus())) {
            // The customer paid, but the order was already cancelled/expired. Keep the order closed and
            // flag the payment for refund so it shows up for the admin instead of being lost.
            log.warn("Payment captured for orderId={} in closed status={}. Flagging for refund.", orderId, order.getOrderStatus());
            if (paymentId != null) order.setPaymentTransactionId(paymentId);
            if (!OrderPaymentStatus.REFUNDED.equals(order.getPaymentStatus())) {
                order.setPaymentStatus(OrderPaymentStatus.REFUND_PENDING);
            }
            return orderRepository.save(order);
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
        queueAdminNewOrderEmail(orderId);
        log.info("Order CONFIRMED successfully: orderId={}, paymentId={}", orderId, paymentId);
        return saved;
    }

    /**
     * Queues the "new order received" email for the admin team. This is only a small insert into
     * order_outbox, so checkout stays fast; OrderOutboxWorker sends the email in the background and
     * retries if mail or user-service is down. The fixed event id makes it once per order.
     * A failure here is logged and never blocks the customer's order.
     */
    private void queueAdminNewOrderEmail(Long orderId) {
        if (orderOutboxRepository == null || orderId == null) return;
        String eventId = "admin_new_order_" + orderId;
        try {
            if (orderOutboxRepository.findByEventId(eventId).isEmpty()) {
                orderOutboxRepository.save(new com.craftora.order.model.OrderOutbox(
                        eventId, AdminOrderEmailService.EVENT_TYPE, String.valueOf(orderId),
                        objectMapper.writeValueAsString(Map.of("orderId", orderId))));
            }
        } catch (Exception ex) {
            log.error("Could not queue the new-order admin email for orderId={}: {}", orderId, ex.getMessage());
        }
    }

    @Transactional
    public Order failPayment(Long orderId, String reason) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found: " + orderId));

        if (OrderStatus.PAID_STATES.contains(String.valueOf(order.getOrderStatus()).toUpperCase())) {
            log.warn("Ignored payment failure notification for already paid orderId={}", orderId);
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

        if (OrderStatus.PAID_STATES.contains(String.valueOf(order.getOrderStatus()).toUpperCase())
                || OrderStatus.CANCELLED.equalsIgnoreCase(order.getOrderStatus())) {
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

    // =====================================================================
    // Fulfilment, cancellation and refunds
    // =====================================================================

    /** Cash on Delivery is allowed only for the states in store setting COD_STATES (any spelling). */
    private void requireCodState(String state) {
        String allowed = storeSettings == null ? "Tamil Nadu, Puducherry"
                : storeSettings.text(StoreSettingService.COD_STATES, "Tamil Nadu, Puducherry");
        if (StateNames.keys(allowed).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cash on Delivery is not available right now. Please pay online.");
        }
        if (!StateNames.inList(state, allowed)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Cash on Delivery is available only in " + StateNames.readable(allowed) + ". Please pay online.");
        }
    }

    private static final Set<String> UNPAID_OPEN_STATES = Set.of(
            OrderStatus.PENDING, OrderStatus.INVENTORY_RESERVED, OrderStatus.PAYMENT_PENDING,
            OrderStatus.PAYMENT_PROCESSING, OrderStatus.PAYMENT_FAILED);

    private Order load(Long orderId) {
        return orderRepository.findById(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found."));
    }

    /** Admin moves an order through production: PRINTING, SHIPPED, DELIVERED (or CANCELLED). */
    @Transactional
    public Order adminUpdateStatus(Long orderId, String requestedStatus, String note) {
        if (requestedStatus == null || requestedStatus.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "orderStatus is required.");
        }
        String target = requestedStatus.trim().toUpperCase();
        if (!OrderStatus.ADMIN_SETTABLE.contains(target)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Admins can only set PRINTING, SHIPPED, DELIVERED or CANCELLED. Payment statuses are set automatically.");
        }
        if (OrderStatus.CANCELLED.equals(target)) {
            return cancelOrder(orderId, null, "ADMIN", note);
        }
        Order order = load(orderId);
        String current = String.valueOf(order.getOrderStatus()).toUpperCase();
        if (!OrderStatus.canTransition(current, target)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Cannot move an order from " + current + " to " + target + ".");
        }
        order.setOrderStatus(target);
        if (OrderStatus.DELIVERED.equals(target) && OrderPaymentStatus.COD_PENDING.equals(order.getPaymentStatus())) {
            // Cash / UPI collected by the courier on delivery.
            order.setPaymentStatus(OrderPaymentStatus.PAID);
        }
        return orderRepository.save(order);
    }

    /** Admin records courier / tracking information. */
    @Transactional
    public Order updateLogistics(Long orderId, Map<String, String> body) {
        Order order = load(orderId);
        if (body.containsKey("courierPartner")) order.setCourierPartner(clean(body.get("courierPartner"), 120));
        if (body.containsKey("trackingNumber")) order.setTrackingNumber(clean(body.get("trackingNumber"), 120));
        if (body.containsKey("estimatedDelivery")) order.setEstimatedDelivery(clean(body.get("estimatedDelivery"), 120));
        return orderRepository.save(order);
    }

    private static String clean(String value, int max) {
        if (value == null) return null;
        String v = value.trim();
        if (v.isEmpty()) return null;
        return v.length() > max ? v.substring(0, max) : v;
    }

    /**
     * Cancels an order. Customers (customerEmail != null) may only cancel their own orders before
     * production starts. Unpaid orders release their stock; paid orders are marked REFUND_PENDING so
     * the admin can issue the refund.
     */
    @Transactional
    public Order cancelOrder(Long orderId, String customerEmail, String cancelledBy, String reason) {
        Order order = load(orderId);
        String current = String.valueOf(order.getOrderStatus()).toUpperCase();

        if (customerEmail != null) {
            if (!customerEmail.trim().equalsIgnoreCase(order.getCustomerEmail())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not own this order.");
            }
            if (OrderStatus.PRINTING.equals(current)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This order can no longer be cancelled because production has started.");
            }
            if (OrderStatus.SHIPPED.equals(current)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This order can no longer be cancelled because it has already been shipped.");
            }
            if (OrderStatus.DELIVERED.equals(current)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This order has been delivered and cannot be cancelled.");
            }
            if (!OrderStatus.CUSTOMER_CANCELLABLE.contains(current) && !OrderStatus.PAYMENT_PROCESSING.equals(current)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This order cannot be cancelled.");
            }
        }
        if (OrderStatus.CANCELLED.equals(current)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This order is already cancelled.");
        }
        if (!OrderStatus.canTransition(current, OrderStatus.CANCELLED)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An order in status " + current + " cannot be cancelled.");
        }

        boolean codUnpaid = OrderPaymentStatus.COD_PENDING.equals(order.getPaymentStatus());
        boolean paid = !codUnpaid && (OrderStatus.PAID_STATES.contains(current)
                || OrderStatus.UNFULFILLABLE_REFUND_REQUIRED.equals(current)
                || OrderPaymentStatus.PAID.equals(order.getPaymentStatus())
                || OrderPaymentStatus.REFUND_PENDING.equals(order.getPaymentStatus()));

        List<Long> reservationIds = parseReservationIds(order.getReservationIds());
        if (UNPAID_OPEN_STATES.contains(current)) {
            releaseReservationsQuietly(reservationIds);
        } else if ((OrderStatus.CONFIRMED.equals(current) || OrderStatus.PRINTING.equals(current)) && !reservationIds.isEmpty()) {
            // Paid and not yet shipped: return the committed stock. Recorded in the outbox in this
            // same transaction so it is retried until inventory-service confirms it.
            queueRestock(orderId, reservationIds);
        }

        order.setOrderStatus(OrderStatus.CANCELLED);
        order.setPaymentStatus(paid ? OrderPaymentStatus.REFUND_PENDING : OrderPaymentStatus.CANCELLED);
        order.setCancelledBy("ADMIN".equalsIgnoreCase(cancelledBy) ? "Admin" : "Customer");
        String defaultReason = "ADMIN".equalsIgnoreCase(cancelledBy) ? "Administrative cancellation" : "Cancelled by customer";
        order.setCancellationReason(reason == null || reason.isBlank() ? defaultReason : clean(reason, 500));
        order.setCancelledAt(LocalDateTime.now());
        Order saved = orderRepository.save(order);
        log.info("Order {} cancelled by {} (paid={})", orderId, order.getCancelledBy(), paid);
        return saved;
    }

    private void queueRestock(Long orderId, List<Long> reservationIds) {
        if (orderOutboxRepository == null) return;
        String eventId = "outbox_restock_" + orderId;
        if (orderOutboxRepository.findByEventId(eventId).isPresent()) return;
        try {
            String payloadJson = objectMapper.writeValueAsString(Map.of("orderId", orderId, "reservationIds", reservationIds));
            orderOutboxRepository.save(new com.craftora.order.model.OrderOutbox(eventId, "INVENTORY_RESTOCK", String.valueOf(orderId), payloadJson));
            log.info("Queued stock return for cancelled orderId={} reservations={}", orderId, reservationIds);
        } catch (Exception ex) {
            log.error("Could not queue stock return for orderId={}: {}", orderId, ex.getMessage());
        }
    }

    /** Admin issues a real refund through Razorpay for a cancelled / unfulfillable paid order. */
    public Order refundOrder(Long orderId) {
        Order order = load(orderId);
        if (OrderPaymentStatus.REFUNDED.equals(order.getPaymentStatus())) {
            return order;
        }
        if (!OrderPaymentStatus.REFUND_PENDING.equals(order.getPaymentStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Only cancelled paid orders (payment status REFUND_PENDING) can be refunded.");
        }
        Map<?, ?> resp;
        try {
            resp = paymentRestClient.post()
                    .uri("/api/internal/payments/orders/{orderId}/refund", orderId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("amount", order.getTotalAmount()))
                    .retrieve()
                    .body(Map.class);
        } catch (RestClientResponseException ex) {
            String msg = ex.getResponseBodyAsString();
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Refund failed: " + (msg == null || msg.isBlank() ? ex.getMessage() : msg));
        } catch (ResourceAccessException ex) {
            throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "Payment service timed out. Check Razorpay before retrying.");
        }
        Order fresh = load(orderId);
        fresh.setPaymentStatus(OrderPaymentStatus.REFUNDED);
        if (resp != null && resp.get("refundId") != null) {
            fresh.setRefundId(resp.get("refundId").toString());
        }
        return orderRepository.save(fresh);
    }

    /** True if this customer has a paid order containing the product (used for "verified purchase"). */
    @Transactional(readOnly = true)
    public boolean hasPurchased(String customerEmail, Long productId) {
        if (customerEmail == null || customerEmail.isBlank() || productId == null) return false;
        return orderRepository.findAllByCustomerEmailIgnoreCaseOrderByCreatedAtDesc(customerEmail.trim()).stream()
                .filter(o -> OrderStatus.PAID_STATES.contains(String.valueOf(o.getOrderStatus()).toUpperCase()))
                .anyMatch(o -> o.getItems().stream().anyMatch(i -> productId.equals(i.getProductId())));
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
