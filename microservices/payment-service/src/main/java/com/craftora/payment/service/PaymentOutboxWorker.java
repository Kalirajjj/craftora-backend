package com.craftora.payment.service;

import com.craftora.payment.model.PaymentOutbox;
import com.craftora.payment.repository.PaymentOutboxRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class PaymentOutboxWorker {

    private static final Logger log = LoggerFactory.getLogger(PaymentOutboxWorker.class);

    private final PaymentOutboxRepository paymentOutboxRepository;
    private final RestClient orderRestClient;
    private final String internalSecret;
    private final ObjectMapper objectMapper;

    @Autowired
    public PaymentOutboxWorker(
            PaymentOutboxRepository paymentOutboxRepository,
            @Value("${services.order.url:http://localhost:8084}") String orderServiceUrl,
            @Value("${internal.service.secret:craftora_internal_secret_dev}") String internalSecret) {
        this(paymentOutboxRepository, PaymentService.createOrderRestClient(orderServiceUrl), internalSecret);
    }

    public PaymentOutboxWorker(
            PaymentOutboxRepository paymentOutboxRepository,
            RestClient orderRestClient) {
        this(paymentOutboxRepository, orderRestClient, "craftora_internal_secret_dev");
    }

    public PaymentOutboxWorker(
            PaymentOutboxRepository paymentOutboxRepository,
            RestClient orderRestClient,
            String internalSecret) {
        this.paymentOutboxRepository = paymentOutboxRepository;
        this.orderRestClient = orderRestClient;
        this.internalSecret = internalSecret != null ? internalSecret : "craftora_internal_secret_dev";
        this.objectMapper = new ObjectMapper();
    }

    @Scheduled(fixedDelayString = "${payment.outbox.poll-interval-ms:2000}")
    public void scheduledProcess() {
        try {
            processPendingOutbox();
        } catch (Exception ex) {
            log.error("Error running payment outbox worker: {}", ex.getMessage());
        }
    }

    public int processPendingOutbox() {
        // Step 1: Claim up to 10 events in a short-lived transaction (FOR UPDATE SKIP LOCKED)
        List<Long> claimedIds = claimEvents(10);
        if (claimedIds.isEmpty()) {
            return 0;
        }

        int processedCount = 0;
        // Step 2: Process each event OUTSIDE of database transaction / row lock
        for (Long id : claimedIds) {
            PaymentOutbox event = paymentOutboxRepository.findById(id).orElse(null);
            if (event == null || !"PROCESSING".equals(event.getStatus())) {
                continue;
            }

            try {
                dispatchRemoteEvent(event);
                recordSuccess(event.getId());
                processedCount++;
            } catch (Exception ex) {
                log.warn("Transient failure dispatching payment outbox eventId={} for aggregateId={}: {}",
                        event.getEventId(), event.getAggregateId(), ex.getMessage());
                recordFailure(event.getId(), ex.getMessage());
            }
        }
        return processedCount;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<Long> claimEvents(int limit) {
        LocalDateTime now = LocalDateTime.now();
        List<PaymentOutbox> events = paymentOutboxRepository.claimPendingEventsForUpdate(now, limit);
        List<Long> claimedIds = new ArrayList<>();

        for (PaymentOutbox event : events) {
            event.setStatus("PROCESSING");
            event.setLockedAt(now);
            // Lease timeout: 1 minute. If worker dies, next worker claims it.
            event.setLockExpiresAt(now.plusMinutes(1));
            event.setAttempts(event.getAttempts() + 1);
            paymentOutboxRepository.save(event);
            claimedIds.add(event.getId());
        }
        return claimedIds;
    }

    private void dispatchRemoteEvent(PaymentOutbox event) throws Exception {
        JsonNode json = objectMapper.readTree(event.getPayload());
        String eventType = event.getEventType();
        String aggregateId = event.getAggregateId();

        if ("PAYMENT_CONFIRMED".equalsIgnoreCase(eventType)) {
            Map<String, Object> confirmReq = new HashMap<>();
            confirmReq.put("paymentId", json.path("paymentId").asText(""));
            confirmReq.put("paymentOrderId", json.path("paymentOrderId").asText(null));
            if (json.has("amount") && !json.path("amount").isNull()) {
                confirmReq.put("amount", json.path("amount").asDouble());
            }

            orderRestClient.post()
                    .uri("/api/orders/" + aggregateId + "/confirm-payment")
                    .header("X-Gateway-Auth", "verified")
                    .header("X-Internal-Token", internalSecret)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(confirmReq)
                    .retrieve()
                    .toBodilessEntity();

            log.info("Outbox successfully delivered PAYMENT_CONFIRMED to order-service for orderId={}", aggregateId);
        } else if ("PAYMENT_FAILED".equalsIgnoreCase(eventType)) {
            Map<String, Object> failReq = new HashMap<>();
            failReq.put("reason", json.path("reason").asText("Payment failed"));
            failReq.put("paymentId", json.path("paymentId").asText(""));

            orderRestClient.post()
                    .uri("/api/orders/" + aggregateId + "/fail-payment")
                    .header("X-Gateway-Auth", "verified")
                    .header("X-Internal-Token", internalSecret)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(failReq)
                    .retrieve()
                    .toBodilessEntity();

            log.info("Outbox successfully delivered PAYMENT_FAILED to order-service for orderId={}", aggregateId);
        } else {
            log.warn("Unknown outbox event type: {}", eventType);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSuccess(Long outboxId) {
        paymentOutboxRepository.findById(outboxId).ifPresent(event -> {
            event.setStatus("PROCESSED");
            event.setProcessedAt(LocalDateTime.now());
            event.setLastError(null);
            event.setLockExpiresAt(null);
            paymentOutboxRepository.save(event);
        });
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(Long outboxId, String error) {
        paymentOutboxRepository.findById(outboxId).ifPresent(event -> {
            event.setLastError(error);
            event.setLockExpiresAt(null);

            if (event.getAttempts() >= event.getMaxAttempts()) {
                event.setStatus("FAILED"); // Permanently failed / Dead Letter
                log.error("Payment outbox event id={} for aggregateId={} permanently failed after {} attempts. Error: {}",
                        event.getId(), event.getAggregateId(), event.getAttempts(), error);
            } else {
                event.setStatus("PENDING");
                long backoffSeconds = (long) Math.min(300, Math.pow(2, event.getAttempts()) * 2);
                event.setNextAttemptAt(LocalDateTime.now().plusSeconds(backoffSeconds));
                log.info("Payment outbox event id={} rescheduled for retry in {} seconds (attempt {}/{})",
                        event.getId(), backoffSeconds, event.getAttempts(), event.getMaxAttempts());
            }
            paymentOutboxRepository.save(event);
        });
    }
}
