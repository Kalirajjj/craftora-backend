package com.craftora.order.model;

import java.util.Set;

public class OrderStatus {
    public static final String PENDING = "PENDING";
    public static final String INVENTORY_RESERVED = "INVENTORY_RESERVED";
    public static final String PAYMENT_PENDING = "PAYMENT_PENDING";
    public static final String PAYMENT_PROCESSING = "PAYMENT_PROCESSING";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String PAYMENT_FAILED = "PAYMENT_FAILED";
    public static final String CANCELLED = "CANCELLED";
    public static final String EXPIRED = "EXPIRED";
    public static final String UNFULFILLABLE_REFUND_REQUIRED = "UNFULFILLABLE_REFUND_REQUIRED";

    private static final Set<String> TERMINAL_STATES = Set.of(CONFIRMED, CANCELLED, EXPIRED, UNFULFILLABLE_REFUND_REQUIRED);

    public static boolean canTransition(String currentStatus, String targetStatus) {
        if (currentStatus == null || targetStatus == null) return false;
        String cur = currentStatus.toUpperCase();
        String target = targetStatus.toUpperCase();

        if (cur.equals(target)) return true; // Idempotent same-state transition

        // Once confirmed, cannot revert to pending, payment_pending, expired, etc.
        if (CONFIRMED.equals(cur)) {
            return CANCELLED.equals(target); // Only administrative cancellation allowed after confirmation
        }

        // Once expired, cancelled or unfulfillable, cannot transition to confirmed
        if (CANCELLED.equals(cur) || EXPIRED.equals(cur) || UNFULFILLABLE_REFUND_REQUIRED.equals(cur)) {
            return false;
        }

        if (PENDING.equals(cur)) {
            return Set.of(INVENTORY_RESERVED, PAYMENT_PENDING, PAYMENT_FAILED, CANCELLED, EXPIRED, UNFULFILLABLE_REFUND_REQUIRED).contains(target);
        }

        if (INVENTORY_RESERVED.equals(cur)) {
            return Set.of(PAYMENT_PENDING, PAYMENT_PROCESSING, CONFIRMED, PAYMENT_FAILED, CANCELLED, EXPIRED, UNFULFILLABLE_REFUND_REQUIRED).contains(target);
        }

        if (PAYMENT_PENDING.equals(cur) || PAYMENT_PROCESSING.equals(cur)) {
            return Set.of(CONFIRMED, PAYMENT_FAILED, CANCELLED, EXPIRED, UNFULFILLABLE_REFUND_REQUIRED).contains(target);
        }

        if (PAYMENT_FAILED.equals(cur)) {
            // Allows reconciliation/retry to CONFIRMED or explicit CANCELLED
            return Set.of(CONFIRMED, CANCELLED, EXPIRED).contains(target);
        }

        return true;
    }
}
