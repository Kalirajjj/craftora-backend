package com.craftora.order.model;

import java.math.BigDecimal;

public class PaymentConfirmationRequestDto {
    private String paymentId;
    private String paymentOrderId;
    private BigDecimal amount;

    public PaymentConfirmationRequestDto() {}

    public PaymentConfirmationRequestDto(String paymentId, String paymentOrderId, BigDecimal amount) {
        this.paymentId = paymentId;
        this.paymentOrderId = paymentOrderId;
        this.amount = amount;
    }

    public String getPaymentId() { return paymentId; }
    public void setPaymentId(String paymentId) { this.paymentId = paymentId; }
    public String getPaymentOrderId() { return paymentOrderId; }
    public void setPaymentOrderId(String paymentOrderId) { this.paymentOrderId = paymentOrderId; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
}
