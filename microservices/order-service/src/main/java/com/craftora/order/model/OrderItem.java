package com.craftora.order.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "order_items")
public class OrderItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id")
    @JsonIgnore
    private Order order;

    @Column(name = "product_id")
    private Long productId;

    @Column(name = "product_name", length = 200)
    private String productName;

    @Column(name = "product_image", length = 1000)
    private String productImage;

    @Column(name = "selected_color", length = 60)
    private String selectedColor;

    @Column(nullable = false)
    private int quantity = 1;

    @Column(name = "unit_price", nullable = false, precision = 10, scale = 2)
    private BigDecimal unitPrice;

    /** Personalisation the customer entered (e.g. the name to print), checked against the product's fields. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "order_item_customization", joinColumns = @JoinColumn(name = "order_item_id"))
    @OrderColumn(name = "position")
    private List<OrderItemCustomization> customization = new ArrayList<>();

    /** This product row is to be gift wrapped (each unit). */
    @Column(name = "gift_wrap")
    private Boolean giftWrap = false;

    public boolean isGiftWrap() { return Boolean.TRUE.equals(giftWrap); }
    public void setGiftWrap(boolean giftWrap) { this.giftWrap = giftWrap; }

    public OrderItem() {}

    public OrderItem(Long productId, int quantity, BigDecimal unitPrice) {
        this.productId = productId;
        this.quantity = quantity;
        this.unitPrice = unitPrice;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Order getOrder() { return order; }
    public void setOrder(Order order) { this.order = order; }
    public Long getProductId() { return productId; }
    public void setProductId(Long productId) { this.productId = productId; }
    public String getProductName() { return productName; }
    public void setProductName(String productName) { this.productName = productName; }
    public String getProductImage() { return productImage; }
    public void setProductImage(String productImage) { this.productImage = productImage; }
    public String getSelectedColor() { return selectedColor; }
    public void setSelectedColor(String selectedColor) { this.selectedColor = selectedColor; }
    public int getQuantity() { return quantity; }
    public void setQuantity(int quantity) { this.quantity = quantity; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public void setUnitPrice(BigDecimal unitPrice) { this.unitPrice = unitPrice; }
    public List<OrderItemCustomization> getCustomization() { return customization; }
    public void setCustomization(List<OrderItemCustomization> customization) {
        this.customization = customization == null ? new ArrayList<>() : new ArrayList<>(customization);
    }
}
