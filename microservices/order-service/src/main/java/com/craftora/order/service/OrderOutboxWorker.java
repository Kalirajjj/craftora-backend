package com.craftora.order.service;

import com.craftora.order.model.OrderOutbox;
import com.craftora.order.repository.OrderOutboxRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class OrderOutboxWorker {

    private static final Logger log = LoggerFactory.getLogger(OrderOutboxWorker.class);

    private final OrderOutboxRepository orderOutboxRepository;
    private final RestClient inventoryRestClient;
    private final ObjectMapper objectMapper;
    private AdminOrderEmailService adminOrderEmailService;

    @Autowired
    public OrderOutboxWorker(
            OrderOutboxRepository orderOutboxRepository,
            @Value("${services.inventory.url:http://localhost:8086}") String inventoryServiceUrl) {
        this(orderOutboxRepository, OrderService.createInventoryRestClient(inventoryServiceUrl));
    }

    public OrderOutboxWorker(
            OrderOutboxRepository orderOutboxRepository,
            RestClient inventoryRestClient) {
        this.orderOutboxRepository = orderOutboxRepository;
        this.inventoryRestClient = inventoryRestClient;
        this.objectMapper = new ObjectMapper();
    }

    /** Optional so the test constructors keep working; Spring always provides it at runtime. */
    @Autowired(required = false)
    public void setAdminOrderEmailService(AdminOrderEmailService adminOrderEmailService) {
        this.adminOrderEmailService = adminOrderEmailService;
    }

    @Scheduled(fixedDelayString = "${order.outbox.poll-interval-ms:2000}")
    public void scheduledProcess() {
        try {
            processPendingOutbox();
        } catch (Exception ex) {
            log.error("Error running order outbox worker: {}", ex.getMessage());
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
            OrderOutbox event = orderOutboxRepository.findById(id).orElse(null);
            if (event == null || !"PROCESSING".equals(event.getStatus())) {
                continue;
            }

            try {
                dispatchRemoteEvent(event);
                recordSuccess(event.getId());
                processedCount++;
            } catch (Exception ex) {
                log.warn("Transient failure dispatching order outbox eventId={} for aggregateId={}: {}",
                        event.getEventId(), event.getAggregateId(), ex.getMessage());
                recordFailure(event.getId(), ex.getMessage());
            }
        }
        return processedCount;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<Long> claimEvents(int limit) {
        LocalDateTime now = LocalDateTime.now();
        List<OrderOutbox> events = orderOutboxRepository.claimPendingEventsForUpdate(now, limit);
        List<Long> claimedIds = new ArrayList<>();

        for (OrderOutbox event : events) {
            event.setStatus("PROCESSING");
            event.setLockedAt(now);
            // Lease timeout: 1 minute
            event.setLockExpiresAt(now.plusMinutes(1));
            event.setAttempts(event.getAttempts() + 1);
            orderOutboxRepository.save(event);
            claimedIds.add(event.getId());
        }
        return claimedIds;
    }

    private void dispatchRemoteEvent(OrderOutbox event) throws Exception {
        JsonNode json = objectMapper.readTree(event.getPayload());
        String eventType = event.getEventType();
        String aggregateId = event.getAggregateId();

        if ("INVENTORY_COMMIT".equalsIgnoreCase(eventType)) {
            if (json.has("reservationIds") && json.get("reservationIds").isArray()) {
                for (JsonNode resNode : json.get("reservationIds")) {
                    Long resId = resNode.asLong();
                    inventoryRestClient.post()
                            .uri("/api/inventory/reservations/" + resId + "/commit")
                            .header("X-Gateway-Auth", "verified")
                            .retrieve()
                            .toBodilessEntity();
                    log.info("Outbox committed inventory reservation id={} for orderId={}", resId, aggregateId);
                }
            } else {
                // Fallback to order-level commit
                inventoryRestClient.post()
                        .uri("/api/inventory/orders/" + aggregateId + "/confirm")
                        .header("X-Gateway-Auth", "verified")
                        .retrieve()
                        .toBodilessEntity();
            }
        } else if ("INVENTORY_RELEASE".equalsIgnoreCase(eventType)) {
            if (json.has("reservationIds") && json.get("reservationIds").isArray()) {
                for (JsonNode resNode : json.get("reservationIds")) {
                    Long resId = resNode.asLong();
                    inventoryRestClient.post()
                            .uri("/api/inventory/reservations/" + resId + "/release")
                            .header("X-Gateway-Auth", "verified")
                            .retrieve()
                            .toBodilessEntity();
                    log.info("Outbox released inventory reservation id={} for orderId={}", resId, aggregateId);
                }
            } else {
                inventoryRestClient.post()
                        .uri("/api/inventory/orders/" + aggregateId + "/release")
                        .header("X-Gateway-Auth", "verified")
                        .retrieve()
                        .toBodilessEntity();
            }
        } else if ("INVENTORY_RESTOCK".equalsIgnoreCase(eventType)) {
            // A paid order was cancelled before shipping: put its committed stock back on the shelf
            if (json.has("reservationIds") && json.get("reservationIds").isArray()) {
                for (JsonNode resNode : json.get("reservationIds")) {
                    Long resId = resNode.asLong();
                    inventoryRestClient.post()
                            .uri("/api/inventory/reservations/" + resId + "/restock")
                            .retrieve()
                            .toBodilessEntity();
                    log.info("Outbox restocked inventory reservation id={} for orderId={}", resId, aggregateId);
                }
            }
        } else if (AdminOrderEmailService.EVENT_TYPE.equalsIgnoreCase(eventType)) {
            // "New order received" email to the admin team. Throwing here makes the row retry later.
            if (adminOrderEmailService == null) {
                throw new IllegalStateException("Admin order email service is not available");
            }
            adminOrderEmailService.sendNewOrderEmail(Long.valueOf(aggregateId));
        } else {
            log.warn("Unknown order outbox event type: {}", eventType);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSuccess(Long outboxId) {
        orderOutboxRepository.findById(outboxId).ifPresent(event -> {
            event.setStatus("PROCESSED");
            event.setProcessedAt(LocalDateTime.now());
            event.setLastError(null);
            event.setLockExpiresAt(null);
            orderOutboxRepository.save(event);
        });
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(Long outboxId, String error) {
        orderOutboxRepository.findById(outboxId).ifPresent(event -> {
            event.setLastError(error);
            event.setLockExpiresAt(null);

            if (event.getAttempts() >= event.getMaxAttempts()) {
                event.setStatus("FAILED");
                log.error("Order outbox event id={} for aggregateId={} permanently failed after {} attempts. Error: {}",
                        event.getId(), event.getAggregateId(), event.getAttempts(), error);
            } else {
                event.setStatus("PENDING");
                long backoffSeconds = (long) Math.min(300, Math.pow(2, event.getAttempts()) * 2);
                event.setNextAttemptAt(LocalDateTime.now().plusSeconds(backoffSeconds));
                log.info("Order outbox event id={} rescheduled for retry in {} seconds (attempt {}/{})",
                        event.getId(), backoffSeconds, event.getAttempts(), event.getMaxAttempts());
            }
            orderOutboxRepository.save(event);
        });
    }
}
