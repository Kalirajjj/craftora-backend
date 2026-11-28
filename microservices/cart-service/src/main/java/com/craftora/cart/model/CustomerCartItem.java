package com.craftora.cart.model;

import jakarta.persistence.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * One line in a signed-in customer's saved cart. The same product can appear on several lines
 * when the personalisation differs (e.g. two keychains with different names); customizationKey
 * tells those lines apart. Uniqueness is enforced by CartSchemaUpdater (uq_cart_line).
 */
@Entity
@Table(name = "customer_cart_items")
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

    /** Hash of the customization values ("" when there are none). */
    @Column(name = "customization_key", length = 64)
    private String customizationKey = "";

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "customer_cart_item_customization", joinColumns = @JoinColumn(name = "cart_item_id"))
    @OrderColumn(name = "position")
    private List<CartCustomizationValue> customization = new ArrayList<>();

    protected CustomerCartItem() {}

    public CustomerCartItem(Long customerId, Long productId, int quantity, String selectedColor) {
        this(customerId, productId, quantity, selectedColor, List.of());
    }

    public CustomerCartItem(Long customerId, Long productId, int quantity, String selectedColor,
                            List<CartCustomizationValue> customization) {
        this.customerId = customerId;
        this.productId = productId;
        this.quantity = quantity;
        this.selectedColor = selectedColor;
        setCustomization(customization);
    }

    /** Stable key for a list of values: "" for none, otherwise a SHA-256 of label=value pairs. */
    public static String keyFor(List<CartCustomizationValue> values) {
        if (values == null || values.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (CartCustomizationValue v : values) {
            sb.append(v.getUnit() == null ? "" : v.getUnit() + "#").append(v.getLabel().trim().toLowerCase()).append('=').append(v.getValue().trim()).append('\u0001');
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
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
    public String getCustomizationKey() { return customizationKey; }
    public List<CartCustomizationValue> getCustomization() { return customization; }
    public void setCustomization(List<CartCustomizationValue> customization) {
        this.customization = customization == null ? new ArrayList<>() : new ArrayList<>(customization);
        this.customizationKey = keyFor(this.customization);
    }
}
