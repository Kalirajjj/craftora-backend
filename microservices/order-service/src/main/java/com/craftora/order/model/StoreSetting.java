package com.craftora.order.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * One admin-editable store setting (Admin → Store settings), for example
 * FREE_DELIVERY = 299. Built-in ("system") settings are read by the code and can't be deleted
 * or change type; admins can add their own for later use.
 */
@Entity
@Table(name = "store_settings")
public class StoreSetting {

    public static final String NUMBER = "NUMBER";
    public static final String TEXT = "TEXT";
    public static final String DATE = "DATE";
    public static final String BOOLEAN = "BOOLEAN";

    @Id
    @Column(length = 60)
    private String code;

    @Column(nullable = false, length = 150)
    private String name;

    @Column(name = "value_type", nullable = false, length = 20)
    private String valueType = TEXT;

    @Column(name = "setting_value", columnDefinition = "TEXT")
    private String value;

    @Column(length = 500)
    private String description;

    /** Shown to the storefront (checkout reads these); private settings stay admin-only. */
    @Column(name = "public_visible", nullable = false)
    private boolean publicVisible;

    @Column(name = "is_system", nullable = false)
    private boolean system;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }

    public StoreSetting() {}

    public StoreSetting(String code, String name, String valueType, String value, String description,
                        boolean publicVisible, boolean system) {
        this.code = code;
        this.name = name;
        this.valueType = valueType;
        this.value = value;
        this.description = description;
        this.publicVisible = publicVisible;
        this.system = system;
    }

    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getValueType() { return valueType; }
    public void setValueType(String valueType) { this.valueType = valueType; }
    public String getValue() { return value; }
    public void setValue(String value) { this.value = value; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public boolean isPublicVisible() { return publicVisible; }
    public void setPublicVisible(boolean publicVisible) { this.publicVisible = publicVisible; }
    public boolean isSystem() { return system; }
    public void setSystem(boolean system) { this.system = system; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
