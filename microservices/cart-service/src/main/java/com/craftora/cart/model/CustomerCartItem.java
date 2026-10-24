package com.craftora.cart.model;

import jakarta.persistence.*;

@Entity
@Table(name = "customer_cart_items", uniqueConstraints = @UniqueConstraint(columnNames = {"customer_id", "product_id", "selected_color"}))
public class CustomerCartItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "customer_id", nullable = false)
    private Long customerId;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "selected_color", nullable = false, length = 80)
    private String selectedColor;

    protected CustomerCartItem() {}

    public CustomerCartItem(Long customerId, Long productId, int quantity, String selectedColor) {
        this.customerId = customerId;
        this.productId = productId;
        this.quantity = quantity;
        this.selectedColor = selectedColor;
    }

    public Long getId() { return id; }
    public Long getCustomerId() { return customerId; }
    public void setCustomerId(Long customerId) { this.customerId = customerId; }
    public Long getProductId() { return productId; }
    public void setProductId(Long productId) { this.productId = productId; }
    public int getQuantity() { return quantity; }
    public void setQuantity(int quantity) { this.quantity = quantity; }
    public String getSelectedColor() { return selectedColor; }
    public void setSelectedColor(String selectedColor) { this.selectedColor = selectedColor; }
}
