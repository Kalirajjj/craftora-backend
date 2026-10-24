package com.craftora.payment.model;

import java.math.BigDecimal;

public class PaymentVerificationResponseDto {

    private boolean success;
    private Long orderId;
    private String paymentId;
    private String paymentOrderId;
    private String status;
    private String orderStatus;
    private BigDecimal amount;
    private String currency;

    public PaymentVerificationResponseDto() {}

    public PaymentVerificationResponseDto(boolean success, Long orderId, String paymentId, String paymentOrderId, String status, String orderStatus, BigDecimal amount, String currency) {
        this.success = success;
        this.orderId = orderId;
        this.paymentId = paymentId;
        this.paymentOrderId = paymentOrderId;
        this.status = status;
        this.orderStatus = orderStatus;
        this.amount = amount;
        this.currency = currency;
    }

    public boolean isSuccess() { return success; }
    public void setSuccess(boolean success) { this.success = success; }

    public Long getOrderId() { return orderId; }
    public void setOrderId(Long orderId) { this.orderId = orderId; }

    public String getPaymentId() { return paymentId; }
    public void setPaymentId(String paymentId) { this.paymentId = paymentId; }

    public String getPaymentOrderId() { return paymentOrderId; }
    public void setPaymentOrderId(String paymentOrderId) { this.paymentOrderId = paymentOrderId; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getOrderStatus() { return orderStatus; }
    public void setOrderStatus(String orderStatus) { this.orderStatus = orderStatus; }

    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }

    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
}
