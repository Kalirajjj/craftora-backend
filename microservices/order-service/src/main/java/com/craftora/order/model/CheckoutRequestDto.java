package com.craftora.order.model;

import java.math.BigDecimal;
import java.util.List;

public class CheckoutRequestDto {

    private String customerName;
    private String customerEmail;
    private String shippingAddress;
    /** Delivery contact number (the courier needs it). */
    private String customerPhone;
    private BigDecimal totalAmount;
    private BigDecimal shippingFee;
    private BigDecimal discountAmount;
    private List<CheckoutItemDto> items;
    /** STANDARD or EXPRESS. Shipping fee is calculated by the server from this. */
    private String shippingMethod;
    /** Optional coupon code. Discount is calculated by the server from this. */
    private String couponCode;
    /** ONLINE (Razorpay, default) or COD (Cash / UPI on Delivery). */
    private String paymentMethod;
    /** Delivery state, e.g. "Tamil Nadu". Needed for Cash on Delivery (store setting COD_STATES). */
    private String shippingState;

    // NOTE: totalAmount, shippingFee, discountAmount and item unitPrice are accepted for backwards
    // compatibility with older frontends but are IGNORED by the server. Prices always come from the
    // product service and totals are always recalculated.

    public CheckoutRequestDto() {}

    /** How many items to gift wrap (0 or missing = none). Charged per item by store setting GIFT_WRAP_FEE. */
    private Integer giftWrapCount;

    public Integer getGiftWrapCount() { return giftWrapCount; }
    public void setGiftWrapCount(Integer giftWrapCount) { this.giftWrapCount = giftWrapCount; }

    public String getShippingState() { return shippingState; }
    public void setShippingState(String shippingState) { this.shippingState = shippingState; }

    public CheckoutRequestDto(String customerName, String customerEmail, String shippingAddress, BigDecimal totalAmount, List<CheckoutItemDto> items) {
        this.customerName = customerName;
        this.customerEmail = customerEmail;
        this.shippingAddress = shippingAddress;
        this.totalAmount = totalAmount;
        this.items = items;
    }

    public String getCustomerName() { return customerName; }
    public void setCustomerName(String customerName) { this.customerName = customerName; }
    public String getCustomerEmail() { return customerEmail; }
    public void setCustomerEmail(String customerEmail) { this.customerEmail = customerEmail; }
    public String getCustomerPhone() { return customerPhone; }
    public void setCustomerPhone(String customerPhone) { this.customerPhone = customerPhone; }
    public String getShippingAddress() { return shippingAddress; }
    public void setShippingAddress(String shippingAddress) { this.shippingAddress = shippingAddress; }
    public BigDecimal getTotalAmount() { return totalAmount; }
    public void setTotalAmount(BigDecimal totalAmount) { this.totalAmount = totalAmount; }
    public BigDecimal getShippingFee() { return shippingFee; }
    public void setShippingFee(BigDecimal shippingFee) { this.shippingFee = shippingFee; }
    public BigDecimal getDiscountAmount() { return discountAmount; }
    public void setDiscountAmount(BigDecimal discountAmount) { this.discountAmount = discountAmount; }
    public String getShippingMethod() { return shippingMethod; }
    public void setShippingMethod(String shippingMethod) { this.shippingMethod = shippingMethod; }
    public String getCouponCode() { return couponCode; }
    public void setCouponCode(String couponCode) { this.couponCode = couponCode; }
    public String getPaymentMethod() { return paymentMethod; }
    public void setPaymentMethod(String paymentMethod) { this.paymentMethod = paymentMethod; }
    public List<CheckoutItemDto> getItems() { return items; }
    public void setItems(List<CheckoutItemDto> items) { this.items = items; }

    public static class CheckoutItemDto {
        private Long productId;
        private int quantity;
        private BigDecimal unitPrice;
        private String selectedColor;
        /** What the customer entered for the product's customization fields. */
        private List<CustomizationEntryDto> customization;

        public CheckoutItemDto() {}

        public CheckoutItemDto(Long productId, int quantity, BigDecimal unitPrice) {
            this.productId = productId;
            this.quantity = quantity;
            this.unitPrice = unitPrice;
        }

        public Long getProductId() { return productId; }
        public void setProductId(Long productId) { this.productId = productId; }
        public int getQuantity() { return quantity; }
        public void setQuantity(int quantity) { this.quantity = quantity; }
        public String getSelectedColor() { return selectedColor; }
        public void setSelectedColor(String selectedColor) { this.selectedColor = selectedColor; }
        public BigDecimal getUnitPrice() { return unitPrice; }
        public void setUnitPrice(BigDecimal unitPrice) { this.unitPrice = unitPrice; }
        public List<CustomizationEntryDto> getCustomization() { return customization; }

        /** Customer ticked "Gift wrap" on this product row (charged per unit by GIFT_WRAP_FEE). */
        private boolean giftWrap;
        public boolean isGiftWrap() { return giftWrap; }
        public void setGiftWrap(boolean giftWrap) { this.giftWrap = giftWrap; }
        public void setCustomization(List<CustomizationEntryDto> customization) { this.customization = customization; }
    }

    public static class CustomizationEntryDto {
        private String label;
        private String value;
        /** Which unit of the line (1-based); null = every unit. */
        private Integer unit;

        public CustomizationEntryDto() {}

        public CustomizationEntryDto(String label, String value) {
            this.label = label;
            this.value = value;
        }

        public String getLabel() { return label; }
        public void setLabel(String label) { this.label = label; }
        public String getValue() { return value; }
        public void setValue(String value) { this.value = value; }
        public Integer getUnit() { return unit; }
        public void setUnit(Integer unit) { this.unit = unit; }
    }
}
