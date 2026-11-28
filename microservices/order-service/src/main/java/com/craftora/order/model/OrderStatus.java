package com.craftora.order.model;

import java.util.Map;
import java.util.Set;

public class OrderStatus {
    // Checkout / payment lifecycle
    public static final String PENDING = "PENDING";
    public static final String INVENTORY_RESERVED = "INVENTORY_RESERVED";
    public static final String PAYMENT_PENDING = "PAYMENT_PENDING";
    public static final String PAYMENT_PROCESSING = "PAYMENT_PROCESSING";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String PAYMENT_FAILED = "PAYMENT_FAILED";
    public static final String CANCELLED = "CANCELLED";
    public static final String EXPIRED = "EXPIRED";
    public static final String UNFULFILLABLE_REFUND_REQUIRED = "UNFULFILLABLE_REFUND_REQUIRED";

    // Fulfilment lifecycle (after payment is confirmed)
    public static final String PRINTING = "PRINTING";
    public static final String SHIPPED = "SHIPPED";
    public static final String DELIVERED = "DELIVERED";

    /** Statuses that mean the customer has paid and the order is being (or has been) fulfilled. */
    public static final Set<String> PAID_STATES = Set.of(CONFIRMED, PRINTING, SHIPPED, DELIVERED);

    /** Statuses a customer may still cancel from (production has not started). */
    public static final Set<String> CUSTOMER_CANCELLABLE = Set.of(
            PENDING, INVENTORY_RESERVED, PAYMENT_PENDING, PAYMENT_FAILED, CONFIRMED);

    private static final Map<String, Set<String>> ALLOWED = Map.ofEntries(
            Map.entry(PENDING, Set.of(INVENTORY_RESERVED, PAYMENT_PENDING, PAYMENT_FAILED, CANCELLED, EXPIRED, UNFULFILLABLE_REFUND_REQUIRED)),
            Map.entry(INVENTORY_RESERVED, Set.of(PAYMENT_PENDING, PAYMENT_PROCESSING, CONFIRMED, PAYMENT_FAILED, CANCELLED, EXPIRED, UNFULFILLABLE_REFUND_REQUIRED)),
            Map.entry(PAYMENT_PENDING, Set.of(PAYMENT_PROCESSING, CONFIRMED, PAYMENT_FAILED, CANCELLED, EXPIRED, UNFULFILLABLE_REFUND_REQUIRED)),
            Map.entry(PAYMENT_PROCESSING, Set.of(CONFIRMED, PAYMENT_FAILED, CANCELLED, EXPIRED, UNFULFILLABLE_REFUND_REQUIRED)),
            Map.entry(PAYMENT_FAILED, Set.of(CONFIRMED, CANCELLED, EXPIRED)),
            Map.entry(CONFIRMED, Set.of(PRINTING, SHIPPED, CANCELLED)),
            Map.entry(PRINTING, Set.of(SHIPPED, CANCELLED)),
            Map.entry(SHIPPED, Set.of(DELIVERED)),
            Map.entry(DELIVERED, Set.of()),
            Map.entry(CANCELLED, Set.of()),
            Map.entry(EXPIRED, Set.of()),
            Map.entry(UNFULFILLABLE_REFUND_REQUIRED, Set.of(CANCELLED))
    );

    /** Statuses an admin may set by hand from the orders dashboard. */
    public static final Set<String> ADMIN_SETTABLE = Set.of(PRINTING, SHIPPED, DELIVERED, CANCELLED);

    public static boolean isKnown(String status) {
        return status != null && ALLOWED.containsKey(status.toUpperCase());
    }

    public static boolean canTransition(String currentStatus, String targetStatus) {
        if (currentStatus == null || targetStatus == null) return false;
        String cur = currentStatus.toUpperCase();
        String target = targetStatus.toUpperCase();
        if (cur.equals(target)) return true; // idempotent same-state transition
        Set<String> allowed = ALLOWED.get(cur);
        return allowed != null && allowed.contains(target);
    }
}
