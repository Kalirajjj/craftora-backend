package com.craftora.payment.service;

import com.craftora.payment.model.*;
import com.craftora.payment.repository.PaymentEventRepository;
import com.craftora.payment.repository.PaymentTransactionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class PaymentService {
    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    public static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    public static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    private final PaymentTransactionRepository paymentTransactionRepository;
    private final PaymentEventRepository paymentEventRepository;
    private final com.craftora.payment.repository.PaymentOutboxRepository paymentOutboxRepository;
    private final String webhookSecret;
    private final String provider;
    private final RestClient orderRestClient;
    private final String internalSecret;
    private final String razorpayKeyId;
    private final String razorpayKeySecret;
    private final String razorpayApiUrl;
    private final boolean mockEnabled;
    private final RestClient razorpayRestClient;
    private final ObjectMapper objectMapper;

    public static ClientHttpRequestFactory createClientHttpRequestFactory() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT);
        factory.setReadTimeout(READ_TIMEOUT);
        return factory;
    }

    public static RestClient createOrderRestClient(String orderServiceUrl) {
        return RestClient.builder()
                .baseUrl(orderServiceUrl.replaceAll("/$", ""))
                .requestFactory(createClientHttpRequestFactory())
                .build();
    }

    public static RestClient createRazorpayRestClient(String razorpayApiUrl, String keyId, String keySecret) {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl(razorpayApiUrl != null ? razorpayApiUrl.replaceAll("/$", "") : "https://api.razorpay.com/v1")
                .requestFactory(createClientHttpRequestFactory());
        if (keyId != null && !keyId.isBlank() && keySecret != null && !keySecret.isBlank()) {
            String credentials = keyId + ":" + keySecret;
            String encoded = Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
            builder.defaultHeader("Authorization", "Basic " + encoded);
        }
        return builder.build();
    }

    @org.springframework.beans.factory.annotation.Autowired
    public PaymentService(
            PaymentTransactionRepository paymentTransactionRepository,
            PaymentEventRepository paymentEventRepository,
            com.craftora.payment.repository.PaymentOutboxRepository paymentOutboxRepository,
            @Value("${payment.webhook.secret:craftora_webhook_secret_dev}") String webhookSecret,
            @Value("${payment.provider:RAZORPAY}") String provider,
            @Value("${services.order.url:http://localhost:8084}") String orderServiceUrl,
            @Value("${internal.service.secret:craftora_internal_secret_dev}") String internalSecret,
            @Value("${razorpay.key.id:}") String razorpayKeyId,
            @Value("${razorpay.key.secret:}") String razorpayKeySecret,
            @Value("${razorpay.api.url:https://api.razorpay.com/v1}") String razorpayApiUrl,
            @Value("${payment.mock-enabled:false}") boolean mockEnabled) {
        this(paymentTransactionRepository, paymentEventRepository, paymentOutboxRepository, webhookSecret, provider,
                createOrderRestClient(orderServiceUrl), internalSecret,
                razorpayKeyId, razorpayKeySecret, razorpayApiUrl, mockEnabled,
                createRazorpayRestClient(razorpayApiUrl, razorpayKeyId, razorpayKeySecret));
    }

    public PaymentService(
            PaymentTransactionRepository paymentTransactionRepository,
            PaymentEventRepository paymentEventRepository,
            String webhookSecret,
            String provider,
            RestClient orderRestClient) {
        this(paymentTransactionRepository, paymentEventRepository, null, webhookSecret, provider, orderRestClient,
                "craftora_internal_secret_dev", null, null, "https://api.razorpay.com/v1", true, null);
    }

    public PaymentService(
            PaymentTransactionRepository paymentTransactionRepository,
            PaymentEventRepository paymentEventRepository,
            com.craftora.payment.repository.PaymentOutboxRepository paymentOutboxRepository,
            String webhookSecret,
            String provider,
            RestClient orderRestClient) {
        this(paymentTransactionRepository, paymentEventRepository, paymentOutboxRepository, webhookSecret, provider, orderRestClient,
                "craftora_internal_secret_dev", null, null, "https://api.razorpay.com/v1", true, null);
    }

    public PaymentService(
            PaymentTransactionRepository paymentTransactionRepository,
            PaymentEventRepository paymentEventRepository,
            com.craftora.payment.repository.PaymentOutboxRepository paymentOutboxRepository,
            String webhookSecret,
            String provider,
            RestClient orderRestClient,
            String internalSecret) {
        this(paymentTransactionRepository, paymentEventRepository, paymentOutboxRepository, webhookSecret, provider, orderRestClient,
                internalSecret, null, null, "https://api.razorpay.com/v1", true, null);
    }

    public PaymentService(
            PaymentTransactionRepository paymentTransactionRepository,
            PaymentEventRepository paymentEventRepository,
            com.craftora.payment.repository.PaymentOutboxRepository paymentOutboxRepository,
            String webhookSecret,
            String provider,
            RestClient orderRestClient,
            String internalSecret,
            String razorpayKeyId,
            String razorpayKeySecret,
            String razorpayApiUrl,
            boolean mockEnabled,
            RestClient razorpayRestClient) {
        this.paymentTransactionRepository = paymentTransactionRepository;
        this.paymentEventRepository = paymentEventRepository;
        this.paymentOutboxRepository = paymentOutboxRepository;
        this.webhookSecret = webhookSecret;
        this.provider = provider;
        this.orderRestClient = orderRestClient;
        this.internalSecret = internalSecret != null ? internalSecret : "craftora_internal_secret_dev";
        this.razorpayKeyId = razorpayKeyId;
        this.razorpayKeySecret = razorpayKeySecret;
        this.razorpayApiUrl = razorpayApiUrl != null ? razorpayApiUrl : "https://api.razorpay.com/v1";
        this.mockEnabled = mockEnabled;
        this.razorpayRestClient = razorpayRestClient != null ? razorpayRestClient :
                createRazorpayRestClient(this.razorpayApiUrl, razorpayKeyId, razorpayKeySecret);
        this.objectMapper = new ObjectMapper();
    }

    public String getRazorpayKeyId() { return razorpayKeyId; }
    public String getProvider() { return provider; }
    public boolean isMockEnabled() { return mockEnabled; }

    @Transactional
    public PaymentOrderResponseDto createPaymentOrder(CreatePaymentOrderDto request) {
        if (request.getOrderId() == null) {
            throw new IllegalArgumentException("Order ID cannot be null");
        }
        if (request.getAmount() == null || request.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Amount must be greater than zero");
        }

        // Idempotency check: if a pending payment transaction already exists for this orderId, reuse it
        List<PaymentTransaction> existingList = paymentTransactionRepository.findByOrderId(request.getOrderId());
        for (PaymentTransaction existing : existingList) {
            if (existing.getStatus() == PaymentStatus.PENDING) {
                log.info("Idempotent createPaymentOrder: returning existing pending transactionId={} for orderId={}",
                        existing.getId(), request.getOrderId());
                return new PaymentOrderResponseDto(
                        existing.getId(),
                        existing.getOrderId(),
                        existing.getPaymentOrderId(),
                        existing.getAmount(),
                        existing.getCurrency(),
                        existing.getStatus().name(),
                        existing.getProvider(),
                        this.razorpayKeyId
                );
            }
        }

        String providerOrderId;
        if (!mockEnabled) {
            // Real Razorpay Orders API call
            if (razorpayKeyId == null || razorpayKeyId.isBlank() || razorpayKeySecret == null || razorpayKeySecret.isBlank()) {
                log.error("Real payment order creation failed: Razorpay credentials are not configured (mockEnabled=false)");
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "Payment gateway configuration error: Razorpay credentials are missing");
            }

            try {
                long amountInPaise = request.getAmount().multiply(new BigDecimal(100)).setScale(0, java.math.RoundingMode.HALF_UP).longValue();
                String currency = request.getCurrency() != null ? request.getCurrency() : "INR";

                Map<String, Object> rzpReq = new HashMap<>();
                rzpReq.put("amount", amountInPaise);
                rzpReq.put("currency", currency);
                rzpReq.put("receipt", "order_" + request.getOrderId());
                Map<String, String> notes = new HashMap<>();
                notes.put("craftoraOrderId", String.valueOf(request.getOrderId()));
                if (request.getCustomerAccountId() != null) {
                    notes.put("customerAccountId", String.valueOf(request.getCustomerAccountId()));
                }
                rzpReq.put("notes", notes);

                log.info("Creating genuine Razorpay order for orderId={}, amount={} paise", request.getOrderId(), amountInPaise);
                String respBody = razorpayRestClient.post()
                        .uri("/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(rzpReq)
                        .retrieve()
                        .body(String.class);

                JsonNode rzpNode = objectMapper.readTree(respBody);
                providerOrderId = rzpNode.path("id").asText(null);
                if (providerOrderId == null || providerOrderId.isBlank()) {
                    throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Razorpay Orders API response missing id");
                }
                log.info("Successfully created genuine Razorpay order id={} for orderId={}", providerOrderId, request.getOrderId());
            } catch (ResponseStatusException rse) {
                throw rse;
            } catch (ResourceAccessException ex) {
                log.error("Razorpay Orders API network timeout for orderId={}: {}", request.getOrderId(), ex.getMessage());
                throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "Payment provider network timeout: " + ex.getMessage());
            } catch (org.springframework.web.client.RestClientResponseException ex) {
                log.error("Razorpay Orders API error {} for orderId={}: {}", ex.getStatusCode(), request.getOrderId(), ex.getResponseBodyAsString());
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Payment provider rejected order creation: HTTP " + ex.getStatusCode().value());
            } catch (Exception ex) {
                log.error("Razorpay Orders API invocation failure for orderId={}: {}", request.getOrderId(), ex.getMessage());
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Failed to create payment order with provider: " + ex.getMessage());
            }
        } else {
            // Explicitly enabled isolated mock mode for tests/offline development
            providerOrderId = "order_rzp_mock_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            log.warn("Generated MOCK payment order id={} for orderId={} (PAYMENT_MOCK_ENABLED=true)", providerOrderId, request.getOrderId());
        }

        PaymentTransaction tx = new PaymentTransaction(
                request.getOrderId(),
                request.getCustomerAccountId(),
                request.getAmount(),
                request.getCurrency() != null ? request.getCurrency() : "INR",
                providerOrderId,
                request.getProvider() != null ? request.getProvider() : this.provider
        );

        PaymentTransaction saved;
        try {
            saved = paymentTransactionRepository.saveAndFlush(tx);
        } catch (org.springframework.dao.DataIntegrityViolationException ex) {
            log.info("Concurrent payment order creation caught by unique constraint for orderId={}", request.getOrderId());
            PaymentTransaction existing = paymentTransactionRepository.findByOrderId(request.getOrderId()).stream()
                    .filter(t -> t.getStatus() == PaymentStatus.PENDING)
                    .findFirst()
                    .orElseThrow(() -> ex);
            return new PaymentOrderResponseDto(
                    existing.getId(),
                    existing.getOrderId(),
                    existing.getPaymentOrderId(),
                    existing.getAmount(),
                    existing.getCurrency(),
                    existing.getStatus().name(),
                    existing.getProvider(),
                    this.razorpayKeyId
            );
        }

        log.info("Payment order created: transactionId={}, orderId={}, paymentOrderId={}, amount={}, currency={}",
                saved.getId(), saved.getOrderId(), saved.getPaymentOrderId(), saved.getAmount(), saved.getCurrency());

        return new PaymentOrderResponseDto(
                saved.getId(),
                saved.getOrderId(),
                saved.getPaymentOrderId(),
                saved.getAmount(),
                saved.getCurrency(),
                saved.getStatus().name(),
                saved.getProvider(),
                this.razorpayKeyId
        );
    }

    public boolean verifyRazorpaySignature(String orderId, String paymentId, String signature) {
        if (orderId == null || paymentId == null || signature == null) {
            return false;
        }
        if (mockEnabled && signature.startsWith("mock_sig_")) {
            return true;
        }
        if (razorpayKeySecret == null || razorpayKeySecret.isBlank()) {
            log.warn("Cannot verify Razorpay signature: razorpayKeySecret is not configured");
            return false;
        }
        try {
            String payload = orderId + "|" + paymentId;
            Mac hmac = Mac.getInstance("HmacSHA256");
            SecretKeySpec secretKey = new SecretKeySpec(razorpayKeySecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            hmac.init(secretKey);
            byte[] hash = hmac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return MessageDigest.isEqual(
                    hexString.toString().getBytes(StandardCharsets.UTF_8),
                    signature.trim().toLowerCase().getBytes(StandardCharsets.UTF_8)
            );
        } catch (Exception e) {
            log.error("Razorpay signature verification error: {}", e.getMessage());
            return false;
        }
    }

    @Transactional
    public PaymentVerificationResponseDto verifyPayment(PaymentVerificationRequestDto request, Long authUserId) {
        if (request.getOrderId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Order ID is required");
        }
        if (request.getRazorpayOrderId() == null || request.getRazorpayOrderId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Razorpay Order ID is required");
        }
        if (request.getRazorpayPaymentId() == null || request.getRazorpayPaymentId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Razorpay Payment ID is required");
        }
        if (request.getRazorpaySignature() == null || request.getRazorpaySignature().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Razorpay Signature is required");
        }

        // 1. Locate Transaction by paymentOrderId or orderId
        PaymentTransaction tx = paymentTransactionRepository.findByPaymentOrderId(request.getRazorpayOrderId())
                .orElseGet(() -> paymentTransactionRepository.findByOrderId(request.getOrderId()).stream()
                        .filter(t -> request.getRazorpayOrderId().equals(t.getPaymentOrderId()))
                        .findFirst()
                        .orElse(null));

        if (tx == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment transaction not found for order " + request.getOrderId());
        }

        // 2. Ownership Verification: Ensure order belongs to authenticated user
        if (authUserId != null && tx.getCustomerAccountId() != null && !tx.getCustomerAccountId().equals(authUserId)) {
            log.warn("Security violation: User {} attempted to verify payment for order {} belonging to user {}",
                    authUserId, request.getOrderId(), tx.getCustomerAccountId());
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Forbidden: You can only verify payments for your own orders");
        }

        // 3. Match Verification: Ensure orderId matches
        if (!tx.getOrderId().equals(request.getOrderId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Order ID mismatch: expected " + tx.getOrderId() + " but got " + request.getOrderId());
        }

        // 4. Idempotency Check: If already COMPLETED, return current confirmed status
        if (tx.getStatus() == PaymentStatus.COMPLETED) {
            log.info("Payment transaction already marked COMPLETED: txId={}, orderId={}", tx.getId(), tx.getOrderId());
            return new PaymentVerificationResponseDto(
                    true,
                    tx.getOrderId(),
                    tx.getTransactionReference() != null ? tx.getTransactionReference() : request.getRazorpayPaymentId(),
                    tx.getPaymentOrderId(),
                    tx.getStatus().name(),
                    "CONFIRMED",
                    tx.getAmount(),
                    tx.getCurrency()
            );
        }

        // 5. Cryptographic Signature Verification
        if (!verifyRazorpaySignature(request.getRazorpayOrderId(), request.getRazorpayPaymentId(), request.getRazorpaySignature())) {
            log.warn("Payment verification rejected: Invalid signature for orderId={}, paymentOrderId={}, paymentId={}",
                    request.getOrderId(), request.getRazorpayOrderId(), request.getRazorpayPaymentId());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid payment signature: verification failed");
        }

        // 6. Transition Transaction to COMPLETED
        tx.setStatus(PaymentStatus.COMPLETED);
        tx.setTransactionReference(request.getRazorpayPaymentId());
        String accurateMethod = fetchPaymentMethodFromRazorpay(request.getRazorpayPaymentId());
        if (accurateMethod != null && !accurateMethod.isBlank()) {
            tx.setPaymentMethod(accurateMethod);
        }
        tx.setGatewayResponse("{\"status\":\"verified\",\"razorpay_payment_id\":\"" + request.getRazorpayPaymentId() + "\",\"razorpay_order_id\":\"" + request.getRazorpayOrderId() + "\"}");
        paymentTransactionRepository.saveAndFlush(tx);

        // 7. Atomic Transactional Outbox Event
        if (paymentOutboxRepository != null) {
            String outboxEventId = "outbox_verify_" + request.getRazorpayPaymentId();
            if (paymentOutboxRepository.findByEventId(outboxEventId).isEmpty()) {
                Map<String, Object> outboxPayload = new HashMap<>();
                outboxPayload.put("paymentId", request.getRazorpayPaymentId());
                outboxPayload.put("paymentOrderId", request.getRazorpayOrderId());
                outboxPayload.put("amount", tx.getAmount());

                try {
                    String payloadJson = objectMapper.writeValueAsString(outboxPayload);
                    PaymentOutbox outbox = new PaymentOutbox(
                            outboxEventId,
                            "PAYMENT_CONFIRMED",
                            String.valueOf(tx.getOrderId()),
                            payloadJson
                    );
                    paymentOutboxRepository.save(outbox);
                    log.info("Persisted transactional outbox eventId={} for orderId={}", outboxEventId, tx.getOrderId());
                } catch (Exception ex) {
                    log.error("Failed to serialize payment outbox payload: {}", ex.getMessage());
                }
            }
        }

        // 8. Downstream Order Confirmation
        try {
            Map<String, Object> confirmReq = new HashMap<>();
            confirmReq.put("paymentId", request.getRazorpayPaymentId());
            confirmReq.put("paymentOrderId", request.getRazorpayOrderId());
            confirmReq.put("amount", tx.getAmount());

            orderRestClient.post()
                    .uri("/api/orders/" + tx.getOrderId() + "/confirm-payment")
                    .header("X-Gateway-Auth", "verified")
                    .header("X-Internal-Token", internalSecret)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(confirmReq)
                    .retrieve()
                    .toBodilessEntity();
            log.info("Order confirmation notified successfully from verification: orderId={}", tx.getOrderId());
            if (paymentOutboxRepository != null) {
                paymentOutboxRepository.findByEventId("outbox_verify_" + request.getRazorpayPaymentId()).ifPresent(ob -> {
                    ob.setStatus("PROCESSED");
                    ob.setProcessedAt(LocalDateTime.now());
                    paymentOutboxRepository.save(ob);
                });
            }
        } catch (ResourceAccessException ex) {
            log.error("Downstream notification timed out confirming orderId={}: {}. Outbox worker will retry.", tx.getOrderId(), ex.getMessage());
        } catch (Exception ex) {
            log.error("Failed to notify order-service of payment confirmation from verification: orderId={}, error={}. Outbox worker will retry.", tx.getOrderId(), ex.getMessage());
        }

        return new PaymentVerificationResponseDto(
                true,
                tx.getOrderId(),
                request.getRazorpayPaymentId(),
                request.getRazorpayOrderId(),
                "COMPLETED",
                "CONFIRMED",
                tx.getAmount(),
                tx.getCurrency()
        );
    }

    public boolean verifyWebhookSignature(byte[] payload, String signature) {
        if (signature == null || signature.isBlank() || payload == null) {
            return false;
        }
        try {
            Mac hmac = Mac.getInstance("HmacSHA256");
            SecretKeySpec secretKey = new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            hmac.init(secretKey);
            byte[] hash = hmac.doFinal(payload);
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return MessageDigest.isEqual(
                    hexString.toString().getBytes(StandardCharsets.UTF_8),
                    signature.trim().toLowerCase().getBytes(StandardCharsets.UTF_8)
            );
        } catch (Exception e) {
            log.error("Signature verification error: {}", e.getMessage());
            return false;
        }
    }

    @Transactional
    public Map<String, Object> processWebhook(byte[] rawPayload, String signatureHeader) {
        // 1. Signature Verification
        if (!verifyWebhookSignature(rawPayload, signatureHeader)) {
            log.warn("Webhook rejected: Invalid signature header");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid webhook signature");
        }

        // 2. Parse Raw Payload
        JsonNode root;
        try {
            root = objectMapper.readTree(rawPayload);
        } catch (Exception e) {
            log.error("Failed to parse webhook JSON payload: {}", e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Malformed webhook JSON payload");
        }

        String eventId = root.path("event_id").asText(null);
        String eventType = root.path("event").asText(null);
        String paymentId = root.path("payment_id").asText(null);
        String paymentOrderId = root.path("payment_order_id").asText(null);
        Long orderId = root.has("order_id") && !root.path("order_id").isNull() ? root.path("order_id").asLong() : null;
        BigDecimal amount = root.has("amount") && !root.path("amount").isNull() ? new BigDecimal(root.path("amount").asText()) : null;

        if (eventId == null || eventId.isBlank()) {
            eventId = "evt_" + (paymentId != null ? paymentId : UUID.randomUUID().toString());
        }
        if (eventType == null || eventType.isBlank()) {
            eventType = "payment.success";
        }

        // 3. Locate & Lock PaymentTransaction to serialize concurrent webhooks for the same order
        PaymentTransaction tx = null;
        if (paymentOrderId != null && !paymentOrderId.isBlank()) {
            tx = paymentTransactionRepository.findByPaymentOrderIdForUpdate(paymentOrderId).orElse(null);
        }
        if (tx == null && orderId != null) {
            List<PaymentTransaction> txList = paymentTransactionRepository.findByOrderIdForUpdate(orderId);
            if (!txList.isEmpty()) {
                tx = txList.get(0);
            }
        }

        if (tx != null) {
            if (orderId == null) {
                orderId = tx.getOrderId();
            }
            if (amount == null) {
                amount = tx.getAmount();
            }
        }

        // 4. Database-level Idempotency: Check if this eventId was already processed
        Optional<PaymentEvent> existingEvent = paymentEventRepository.findByEventId(eventId);
        if (existingEvent.isPresent()) {
            log.info("Webhook duplicate ignored: eventId={} already processed with status={}",
                    eventId, existingEvent.get().getStatus());
            if (tx != null && tx.getStatus() == PaymentStatus.COMPLETED && orderId != null) {
                try {
                    Map<String, Object> confirmReq = new HashMap<>();
                    confirmReq.put("paymentId", paymentId != null ? paymentId : (tx.getTransactionReference() != null ? tx.getTransactionReference() : "TXN-UNKNOWN"));
                    confirmReq.put("paymentOrderId", paymentOrderId != null ? paymentOrderId : tx.getPaymentOrderId());
                    confirmReq.put("amount", amount != null ? amount : tx.getAmount());

                    orderRestClient.post()
                            .uri("/api/orders/" + orderId + "/confirm-payment")
                            .header("X-Gateway-Auth", "verified")
                            .header("X-Internal-Token", internalSecret)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(confirmReq)
                            .retrieve()
                            .toBodilessEntity();
                    log.info("Order confirmation re-notified on duplicate webhook: orderId={}", orderId);
                } catch (Exception ex) {
                    log.warn("Downstream order confirmation retry on duplicate webhook was unsuccessful: {}", ex.getMessage());
                }
            }
            return Map.of("status", "SUCCESS", "message", "Duplicate event already processed", "eventId", eventId);
        }

        // 5. Save Payment Event (protected by UNIQUE constraint on event_id)
        PaymentEvent paymentEvent = new PaymentEvent(
                eventId,
                eventType,
                paymentId,
                orderId,
                new String(rawPayload, StandardCharsets.UTF_8),
                "PROCESSED"
        );

        try {
            paymentEventRepository.saveAndFlush(paymentEvent);
        } catch (DataIntegrityViolationException ex) {
            log.info("Concurrent webhook duplicate caught by unique constraint: eventId={}", eventId);
            return Map.of("status", "SUCCESS", "message", "Duplicate concurrent event resolved", "eventId", eventId);
        }

        // 6. Handle Event Type
        if ("payment.success".equalsIgnoreCase(eventType) || "payment.captured".equalsIgnoreCase(eventType)) {
            if (tx != null) {
                if (tx.getStatus() == PaymentStatus.COMPLETED) {
                    log.info("Payment transaction already marked COMPLETED: txId={}, orderId={}", tx.getId(), tx.getOrderId());
                } else {
                    tx.setStatus(PaymentStatus.COMPLETED);
                    if (tx.getTransactionReference() == null || tx.getTransactionReference().isBlank()) {
                        tx.setTransactionReference(paymentId != null ? paymentId : "TXN-" + UUID.randomUUID());
                    }
                    tx.setGatewayResponse(new String(rawPayload, StandardCharsets.UTF_8));
                    paymentTransactionRepository.save(tx);
                }
            }

            // ATOMIC TRANSACTIONAL OUTBOX: Persisted in the same database transaction
            if (orderId != null && paymentOutboxRepository != null) {
                String outboxEventId = "outbox_confirm_" + eventId;
                if (paymentOutboxRepository.findByEventId(outboxEventId).isEmpty()) {
                    Map<String, Object> outboxPayload = new HashMap<>();
                    outboxPayload.put("paymentId", paymentId != null ? paymentId : (tx != null ? tx.getTransactionReference() : "TXN-UNKNOWN"));
                    outboxPayload.put("paymentOrderId", paymentOrderId != null ? paymentOrderId : (tx != null ? tx.getPaymentOrderId() : ""));
                    outboxPayload.put("amount", amount != null ? amount : (tx != null ? tx.getAmount() : BigDecimal.ZERO));

                    try {
                        String payloadJson = objectMapper.writeValueAsString(outboxPayload);
                        com.craftora.payment.model.PaymentOutbox outbox = new com.craftora.payment.model.PaymentOutbox(
                                outboxEventId,
                                "PAYMENT_CONFIRMED",
                                String.valueOf(orderId),
                                payloadJson
                        );
                        paymentOutboxRepository.save(outbox);
                        log.info("Persisted transactional outbox eventId={} for orderId={}", outboxEventId, orderId);
                    } catch (Exception ex) {
                        log.error("Failed to serialize payment outbox payload: {}", ex.getMessage());
                    }
                }
            }

            // Downstream Order Confirmation and Inventory Commit (inline attempt)
            if (orderId != null) {
                try {
                    Map<String, Object> confirmReq = new HashMap<>();
                    confirmReq.put("paymentId", paymentId != null ? paymentId : (tx != null ? tx.getTransactionReference() : "TXN-UNKNOWN"));
                    confirmReq.put("paymentOrderId", paymentOrderId);
                    confirmReq.put("amount", amount);

                    orderRestClient.post()
                            .uri("/api/orders/" + orderId + "/confirm-payment")
                            .header("X-Gateway-Auth", "verified")
                            .header("X-Internal-Token", internalSecret)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(confirmReq)
                            .retrieve()
                            .toBodilessEntity();
                    log.info("Order confirmation notified successfully: orderId={}", orderId);
                    if (paymentOutboxRepository != null) {
                        paymentOutboxRepository.findByEventId("outbox_confirm_" + eventId).ifPresent(ob -> {
                            ob.setStatus("PROCESSED");
                            ob.setProcessedAt(LocalDateTime.now());
                            paymentOutboxRepository.save(ob);
                        });
                    }
                } catch (ResourceAccessException ex) {
                    log.error("Downstream notification timed out confirming orderId={}: {}. Payment remains COMPLETED. Outbox worker will retry.", orderId, ex.getMessage());
                } catch (Exception ex) {
                    log.error("Failed to notify order-service of payment confirmation: orderId={}, error={}. Outbox worker will retry.", orderId, ex.getMessage());
                }
            }
        } else if ("payment.failed".equalsIgnoreCase(eventType)) {
            if (tx != null) {
                if (tx.getStatus() != PaymentStatus.COMPLETED) {
                    tx.setStatus(PaymentStatus.FAILED);
                    tx.setGatewayResponse(new String(rawPayload, StandardCharsets.UTF_8));
                    paymentTransactionRepository.save(tx);
                }
            }

            // ATOMIC TRANSACTIONAL OUTBOX: Persisted in the same database transaction
            if (orderId != null && paymentOutboxRepository != null) {
                String outboxEventId = "outbox_fail_" + eventId;
                if (paymentOutboxRepository.findByEventId(outboxEventId).isEmpty()) {
                    Map<String, Object> outboxPayload = new HashMap<>();
                    outboxPayload.put("reason", "Payment failed or rejected by provider");
                    outboxPayload.put("paymentId", paymentId != null ? paymentId : "");

                    try {
                        String payloadJson = objectMapper.writeValueAsString(outboxPayload);
                        com.craftora.payment.model.PaymentOutbox outbox = new com.craftora.payment.model.PaymentOutbox(
                                outboxEventId,
                                "PAYMENT_FAILED",
                                String.valueOf(orderId),
                                payloadJson
                        );
                        paymentOutboxRepository.save(outbox);
                        log.info("Persisted transactional outbox eventId={} for orderId={}", outboxEventId, orderId);
                    } catch (Exception ex) {
                        log.error("Failed to serialize payment outbox payload: {}", ex.getMessage());
                    }
                }
            }

            if (orderId != null) {
                try {
                    orderRestClient.post()
                            .uri("/api/orders/" + orderId + "/fail-payment")
                            .header("X-Gateway-Auth", "verified")
                            .header("X-Internal-Token", internalSecret)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(Map.of("reason", "Payment failed or rejected by provider", "paymentId", paymentId != null ? paymentId : ""))
                            .retrieve()
                            .toBodilessEntity();
                    log.info("Order failure notified successfully: orderId={}", orderId);
                    if (paymentOutboxRepository != null) {
                        paymentOutboxRepository.findByEventId("outbox_fail_" + eventId).ifPresent(ob -> {
                            ob.setStatus("PROCESSED");
                            ob.setProcessedAt(LocalDateTime.now());
                            paymentOutboxRepository.save(ob);
                        });
                    }
                } catch (Exception ex) {
                    log.error("Failed to notify order-service of payment failure: orderId={}, error={}", orderId, ex.getMessage());
                }
            }
        }

        return Map.of("status", "SUCCESS", "eventId", eventId, "eventType", eventType);
    }

    @Transactional
    public Optional<PaymentTransaction> getPaymentStatusByOrderId(Long orderId) {
        List<PaymentTransaction> txs = paymentTransactionRepository.findByOrderId(orderId);
        if (txs.isEmpty()) {
            return Optional.empty();
        }

        PaymentTransaction tx = txs.stream()
                .filter(t -> t.getStatus() == PaymentStatus.COMPLETED)
                .findFirst()
                .orElse(txs.get(txs.size() - 1));

        // If transaction is still PENDING and has a Razorpay orderId, actively reconcile with Razorpay Orders API
        if (tx.getStatus() == PaymentStatus.PENDING && tx.getPaymentOrderId() != null && !mockEnabled) {
            try {
                String respBody = razorpayRestClient.get()
                        .uri("/orders/" + tx.getPaymentOrderId() + "/payments")
                        .retrieve()
                        .body(String.class);
                if (respBody != null && !respBody.isBlank()) {
                    JsonNode root = objectMapper.readTree(respBody);
                    JsonNode items = root.path("items");
                    if (items.isArray() && !items.isEmpty()) {
                        JsonNode capturedItem = null;
                        JsonNode failedItem = null;
                        for (JsonNode item : items) {
                            String itemStatus = item.path("status").asText("");
                            if ("captured".equalsIgnoreCase(itemStatus)) {
                                capturedItem = item;
                                break;
                            } else if ("failed".equalsIgnoreCase(itemStatus)) {
                                failedItem = item;
                            }
                        }

                        if (capturedItem != null) {
                            String payId = capturedItem.path("id").asText();
                            tx.setStatus(PaymentStatus.COMPLETED);
                            tx.setTransactionReference(payId);
                            tx.setPaymentMethod(extractPaymentMethod(capturedItem));
                            tx.setGatewayResponse(capturedItem.toString());
                            tx = paymentTransactionRepository.saveAndFlush(tx);
                            log.info("Reconciled orderId={} to COMPLETED via Razorpay API (paymentId={})", orderId, payId);
                        } else if (failedItem != null) {
                            String payId = failedItem.path("id").asText();
                            tx.setStatus(PaymentStatus.FAILED);
                            tx.setTransactionReference(payId);
                            tx.setPaymentMethod(extractPaymentMethod(failedItem));
                            tx.setGatewayResponse(failedItem.toString());
                            tx = paymentTransactionRepository.saveAndFlush(tx);
                            log.info("Reconciled orderId={} to FAILED via Razorpay API (paymentId={})", orderId, payId);
                        }
                    }
                }
            } catch (Throwable ex) {
                log.warn("Active Razorpay order reconciliation check failed for orderId={}: {}", orderId, ex.getMessage());
            }
        }

        return Optional.of(tx);
    }

    public String extractPaymentMethod(JsonNode paymentNode) {
        if (paymentNode == null || paymentNode.isMissingNode() || paymentNode.isNull()) {
            return null;
        }
        String method = paymentNode.path("method").asText(null);
        if (method == null || method.isBlank()) {
            return null;
        }
        String upperMethod = method.toUpperCase(Locale.ROOT);
        if ("CARD".equals(upperMethod)) {
            String network = paymentNode.path("card").path("network").asText(null);
            if (network != null && !network.isBlank()) {
                String result = "CARD (" + network + ")";
                return result.length() <= 50 ? result : "CARD";
            }
            return "CARD";
        } else if ("UPI".equals(upperMethod)) {
            return "UPI";
        } else if ("NETBANKING".equals(upperMethod)) {
            String bank = paymentNode.path("bank").asText(null);
            if (bank != null && !bank.isBlank()) {
                String result = "NETBANKING (" + bank + ")";
                return result.length() <= 50 ? result : "NETBANKING";
            }
            return "NETBANKING";
        } else if ("WALLET".equals(upperMethod)) {
            String wallet = paymentNode.path("wallet").asText(null);
            if (wallet != null && !wallet.isBlank()) {
                String result = "WALLET (" + wallet + ")";
                return result.length() <= 50 ? result : "WALLET";
            }
            return "WALLET";
        }
        return upperMethod.length() <= 50 ? upperMethod : upperMethod.substring(0, 50);
    }

    public String fetchPaymentMethodFromRazorpay(String paymentId) {
        if (paymentId == null || paymentId.isBlank() || mockEnabled) {
            return null;
        }
        try {
            String respBody = razorpayRestClient.get()
                    .uri("/payments/" + paymentId)
                    .retrieve()
                    .body(String.class);
            if (respBody != null && !respBody.isBlank()) {
                JsonNode node = objectMapper.readTree(respBody);
                return extractPaymentMethod(node);
            }
        } catch (Throwable ex) {
            log.warn("Failed to fetch payment details from Razorpay for paymentId={}: {}", paymentId, ex.getMessage());
        }
        return null;
    }

    @Transactional
    public PaymentTransaction processPayment(PaymentRequestDto request) {
        PaymentTransaction tx = new PaymentTransaction(
                request.getOrderId(),
                request.getCustomerAccountId(),
                request.getAmount(),
                request.getPaymentMethod()
        );
        if (request.getCurrency() != null && !request.getCurrency().isBlank()) {
            tx.setCurrency(request.getCurrency());
        }

        String txRef = "PAY-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase();
        tx.setTransactionReference(txRef);
        tx.setStatus(PaymentStatus.COMPLETED);
        tx.setGatewayResponse("{\"status\":\"SUCCESS\",\"code\":\"200\",\"auth_id\":\"" + txRef + "\"}");

        return paymentTransactionRepository.save(tx);
    }

    public Optional<PaymentTransaction> getById(Long id) {
        return paymentTransactionRepository.findById(id);
    }

    public List<PaymentTransaction> getByOrderId(Long orderId) {
        return paymentTransactionRepository.findByOrderId(orderId);
    }

    public List<PaymentTransaction> getByCustomerAccountId(Long customerAccountId) {
        return paymentTransactionRepository.findByCustomerAccountId(customerAccountId);
    }

    @Transactional
    public Optional<PaymentTransaction> refundPayment(Long id) {
        Optional<PaymentTransaction> opt = paymentTransactionRepository.findById(id);
        if (opt.isPresent()) {
            PaymentTransaction tx = opt.get();
            if (tx.getStatus() == PaymentStatus.COMPLETED) {
                tx.setStatus(PaymentStatus.REFUNDED);
                tx.setGatewayResponse("{\"status\":\"REFUNDED\",\"original_ref\":\"" + tx.getTransactionReference() + "\"}");
                tx.setUpdatedAt(LocalDateTime.now());
                return Optional.of(paymentTransactionRepository.save(tx));
            }
        }
        return Optional.empty();
    }
}
