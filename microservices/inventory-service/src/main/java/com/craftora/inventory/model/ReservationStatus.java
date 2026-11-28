package com.craftora.inventory.model;

public enum ReservationStatus {
    RESERVED,
    COMMITTED,
    CONFIRMED,
    RELEASED,
    EXPIRED,
    /** Stock was committed for a paid order, then returned because the order was cancelled. */
    RESTOCKED
}
