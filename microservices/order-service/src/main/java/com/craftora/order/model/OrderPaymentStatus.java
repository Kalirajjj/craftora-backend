package com.craftora.order.model;

public class OrderPaymentStatus {
    public static final String PENDING = "PENDING";
    public static final String PAID = "PAID";
    /** Cash / UPI on Delivery: order confirmed, money is collected by the courier on delivery. */
    public static final String COD_PENDING = "COD_PENDING";
    public static final String FAILED = "FAILED";
    public static final String CANCELLED = "CANCELLED";
    public static final String EXPIRED = "EXPIRED";
    public static final String REFUND_PENDING = "REFUND_PENDING";
    public static final String REFUNDED = "REFUNDED";
}
