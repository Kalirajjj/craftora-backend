package com.craftora.order.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/** What the customer entered for one customization field, e.g. "Key Chain Name" = "Arun". */
@Embeddable
public class OrderItemCustomization {

    @Column(name = "label", nullable = false, length = 60)
    private String label;

    @Column(name = "value", nullable = false, length = 500)
    private String value;

    /** Which unit of the order line this is for (1-based); null = every unit. */
    @Column(name = "unit")
    private Integer unit;

    public OrderItemCustomization() {}

    public OrderItemCustomization(String label, String value) {
        this(label, value, null);
    }

    public OrderItemCustomization(String label, String value, Integer unit) {
        this.label = label;
        this.value = value;
        this.unit = unit;
    }

    public Integer getUnit() { return unit; }
    public void setUnit(Integer unit) { this.unit = unit; }

    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }
    public String getValue() { return value; }
    public void setValue(String value) { this.value = value; }
}
