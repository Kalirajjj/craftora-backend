package com.craftora.order.model;

import java.math.BigDecimal;
import java.util.List;

public class CheckoutResponseDto {
    private Long orderId;
    private String orderStatus;
    private String paymentStatus;
    private BigDecimal totalAmount;
    private String currency;
    private String paymentOrderId;
    private List<Long> reservationIds;
    private String customerEmail;
    private String keyId;

    public CheckoutResponseDto() {}

    public CheckoutResponseDto(Long orderId, String orderStatus, String paymentStatus, BigDecimal totalAmount, String currency, String paymentOrderId, List<Long> reservationIds, String customerEmail) {
        this(orderId, orderStatus, paymentStatus, totalAmount, currency, paymentOrderId, reservationIds, customerEmail, null);
    }

    public CheckoutResponseDto(Long orderId, String orderStatus, String paymentStatus, BigDecimal totalAmount, String currency, String paymentOrderId, List<Long> reservationIds, String customerEmail, String keyId) {
        this.orderId = orderId;
        this.orderStatus = orderStatus;
        this.paymentStatus = paymentStatus;
        this.totalAmount = totalAmount;
        this.currency = currency;
        this.paymentOrderId = paymentOrderId;
        this.reservationIds = reservationIds;
        this.customerEmail = customerEmail;
        this.keyId = keyId;
    }

    public Long getOrderId() { return orderId; }
    public void setOrderId(Long orderId) { this.orderId = orderId; }
    public String getOrderStatus() { return orderStatus; }
    public void setOrderStatus(String orderStatus) { this.orderStatus = orderStatus; }
    public String getPaymentStatus() { return paymentStatus; }
    public void setPaymentStatus(String paymentStatus) { this.paymentStatus = paymentStatus; }
    public BigDecimal getTotalAmount() { return totalAmount; }
    public void setTotalAmount(BigDecimal totalAmount) { this.totalAmount = totalAmount; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public String getPaymentOrderId() { return paymentOrderId; }
    public void setPaymentOrderId(String paymentOrderId) { this.paymentOrderId = paymentOrderId; }
    public List<Long> getReservationIds() { return reservationIds; }
    public void setReservationIds(List<Long> reservationIds) { this.reservationIds = reservationIds; }
    public String getCustomerEmail() { return customerEmail; }
    public void setCustomerEmail(String customerEmail) { this.customerEmail = customerEmail; }
    public String getKeyId() { return keyId; }
    public void setKeyId(String keyId) { this.keyId = keyId; }
}
