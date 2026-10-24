package com.craftora.order.model;

public class PaymentFailureRequestDto {
    private String paymentId;
    private String reason;

    public PaymentFailureRequestDto() {}

    public PaymentFailureRequestDto(String paymentId, String reason) {
        this.paymentId = paymentId;
        this.reason = reason;
    }

    public String getPaymentId() { return paymentId; }
    public void setPaymentId(String paymentId) { this.paymentId = paymentId; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
}
