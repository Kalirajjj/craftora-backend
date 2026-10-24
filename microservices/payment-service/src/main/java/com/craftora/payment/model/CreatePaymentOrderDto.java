package com.craftora.payment.model;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

public class CreatePaymentOrderDto {

    @NotNull(message = "Order ID is required")
    private Long orderId;

    private Long customerAccountId;

    @NotNull(message = "Amount is required")
    @DecimalMin(value = "0.01", message = "Amount must be greater than zero")
    private BigDecimal amount;

    private String currency = "INR";

    private String provider = "RAZORPAY";

    public CreatePaymentOrderDto() {}

    public CreatePaymentOrderDto(Long orderId, Long customerAccountId, BigDecimal amount, String currency, String provider) {
        this.orderId = orderId;
        this.customerAccountId = customerAccountId;
        this.amount = amount;
        if (currency != null) this.currency = currency;
        if (provider != null) this.provider = provider;
    }

    public Long getOrderId() { return orderId; }
    public void setOrderId(Long orderId) { this.orderId = orderId; }
    public Long getCustomerAccountId() { return customerAccountId; }
    public void setCustomerAccountId(Long customerAccountId) { this.customerAccountId = customerAccountId; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
}
