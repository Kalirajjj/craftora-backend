package com.craftora.order.service;

import com.craftora.order.model.Order;
import com.craftora.order.model.OrderStatus;
import com.craftora.order.repository.OrderRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class OrderReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(OrderReconciliationService.class);

    private final OrderRepository orderRepository;
    private final OrderService orderService;
    private final RestClient paymentRestClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public OrderReconciliationService(
            OrderRepository orderRepository,
            OrderService orderService,
            @Value("${services.payment.url:http://localhost:8085}") String paymentServiceUrl) {
        this(orderRepository, orderService, OrderService.createPaymentRestClient(paymentServiceUrl));
    }

    public OrderReconciliationService(
            OrderRepository orderRepository,
            OrderService orderService,
            RestClient paymentRestClient) {
        this.orderRepository = orderRepository;
        this.orderService = orderService;
        this.paymentRestClient = paymentRestClient;
        this.objectMapper = new ObjectMapper();
    }

    @Scheduled(fixedDelayString = "${order.reconciliation.interval-ms:30000}")
    public void scheduledReconcile() {
        try {
            reconcilePendingOrders();
        } catch (Exception ex) {
            log.error("Error during scheduled order reconciliation: {}", ex.getMessage());
        }
    }

    public int reconcilePendingOrders() {
        LocalDateTime cutoff = LocalDateTime.now().minusMinutes(2);
        List<Order> unconfirmedOrders = orderRepository.findAll().stream()
                .filter(o -> (OrderStatus.PAYMENT_PENDING.equalsIgnoreCase(o.getOrderStatus()) ||
                              OrderStatus.PAYMENT_PROCESSING.equalsIgnoreCase(o.getOrderStatus()))
                             && (o.getCreatedAt() == null || o.getCreatedAt().isBefore(cutoff)))
                .toList();

        if (unconfirmedOrders.isEmpty()) {
            return 0;
        }

        int reconciled = 0;
        for (Order order : unconfirmedOrders) {
            try {
                reconcileOrder(order);
                reconciled++;
            } catch (Exception ex) {
                log.warn("Failed to reconcile orderId={}: {}", order.getId(), ex.getMessage());
            }
        }
        return reconciled;
    }

    public boolean reconcileOrder(Order order) {
        Long orderId = order.getId();
        try {
            String respJson = paymentRestClient.get()
                    .uri("/api/payments/order/{orderId}/status", orderId)
                    .header("X-Gateway-Auth", "verified")
                    .retrieve()
                    .body(String.class);

            if (respJson == null || respJson.isBlank()) {
                return false;
            }

            JsonNode node = objectMapper.readTree(respJson);
            String status = node.path("status").asText("");
            String paymentId = node.path("paymentId").asText(null);
            String paymentOrderId = node.path("paymentOrderId").asText(null);
            BigDecimal amount = node.has("amount") && !node.path("amount").isNull()
                    ? new BigDecimal(node.path("amount").asText()) : null;

            if ("COMPLETED".equalsIgnoreCase(status)) {
                log.info("Reconciliation: Payment is COMPLETED for orderId={}. Auto-confirming order.", orderId);
                orderService.confirmPayment(orderId, paymentId, paymentOrderId, amount);
                return true;
            } else if ("FAILED".equalsIgnoreCase(status)) {
                log.info("Reconciliation: Payment is FAILED for orderId={}. Auto-failing order.", orderId);
                orderService.failPayment(orderId, "Reconciled from payment status: FAILED");
                return true;
            } else if ("PENDING".equalsIgnoreCase(status)) {
                // If order is older than 15 minutes, expire it
                if (order.getCreatedAt() != null && order.getCreatedAt().isBefore(LocalDateTime.now().minusMinutes(15))) {
                    log.info("Reconciliation: Payment remained PENDING beyond 15m for orderId={}. Expiring order.", orderId);
                    orderService.expireOrder(orderId);
                    return true;
                }
            }
        } catch (HttpClientErrorException.NotFound ex) {
            log.info("Reconciliation: No payment record found for orderId={}", orderId);
            if (order.getCreatedAt() != null && order.getCreatedAt().isBefore(LocalDateTime.now().minusMinutes(15))) {
                orderService.expireOrder(orderId);
                return true;
            }
        } catch (Exception ex) {
            log.warn("Reconciliation query failed for orderId={}: {}", orderId, ex.getMessage());
        }
        return false;
    }
}
