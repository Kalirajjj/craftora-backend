package com.craftora.payment.model;

import java.math.BigDecimal;

public class PaymentOrderResponseDto {
    private Long transactionId;
    private Long orderId;
    private String paymentOrderId;
    private BigDecimal amount;
    private String currency;
    private String status;
    private String provider;

    private String keyId;

    public PaymentOrderResponseDto() {}

    public PaymentOrderResponseDto(Long transactionId, Long orderId, String paymentOrderId, BigDecimal amount, String currency, String status, String provider) {
        this(transactionId, orderId, paymentOrderId, amount, currency, status, provider, null);
    }

    public PaymentOrderResponseDto(Long transactionId, Long orderId, String paymentOrderId, BigDecimal amount, String currency, String status, String provider, String keyId) {
        this.transactionId = transactionId;
        this.orderId = orderId;
        this.paymentOrderId = paymentOrderId;
        this.amount = amount;
        this.currency = currency;
        this.status = status;
        this.provider = provider;
        this.keyId = keyId;
    }

    public Long getTransactionId() { return transactionId; }
    public void setTransactionId(Long transactionId) { this.transactionId = transactionId; }
    public Long getOrderId() { return orderId; }
    public void setOrderId(Long orderId) { this.orderId = orderId; }
    public String getPaymentOrderId() { return paymentOrderId; }
    public void setPaymentOrderId(String paymentOrderId) { this.paymentOrderId = paymentOrderId; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getKeyId() { return keyId; }
    public void setKeyId(String keyId) { this.keyId = keyId; }
}
