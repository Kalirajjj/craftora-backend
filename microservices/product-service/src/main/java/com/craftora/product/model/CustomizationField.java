package com.craftora.product.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * One detail the customer must enter when buying a personalised product,
 * e.g. "Key Chain Name" (text box) or "Font" (dropdown). Set by the admin per product.
 */
@Embeddable
public class CustomizationField {

    public static final List<String> TYPES = List.of("TEXT", "TEXTAREA", "SELECT");

    @Column(name = "label", nullable = false, length = 60)
    private String label;

    /** TEXT, TEXTAREA or SELECT. */
    @Column(name = "field_type", nullable = false, length = 20)
    private String type = "TEXT";

    @Column(name = "required", nullable = false)
    private boolean required = true;

    @Column(name = "max_length")
    private Integer maxLength;

    @Column(name = "placeholder", length = 80)
    private String placeholder;

    /** Dropdown choices, one per line. Exposed to the API as the "options" list. */
    @Column(name = "options_text", columnDefinition = "TEXT")
    private String optionsText;

    /** Optional rule: only ask for this field when the dropdown named showWhenField equals showWhenValue. */
    @Column(name = "show_when_field", length = 60)
    private String showWhenField;

    @Column(name = "show_when_value", length = 60)
    private String showWhenValue;

    public CustomizationField() {}

    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }

    public String getType() { return type; }
    public void setType(String type) { this.type = type; }

    public boolean isRequired() { return required; }
    public void setRequired(boolean required) { this.required = required; }

    public Integer getMaxLength() { return maxLength; }
    public void setMaxLength(Integer maxLength) { this.maxLength = maxLength; }

    public String getPlaceholder() { return placeholder; }
    public void setPlaceholder(String placeholder) { this.placeholder = placeholder; }

    public String getShowWhenField() { return showWhenField; }
    public void setShowWhenField(String showWhenField) { this.showWhenField = showWhenField; }

    public String getShowWhenValue() { return showWhenValue; }
    public void setShowWhenValue(String showWhenValue) { this.showWhenValue = showWhenValue; }

    public List<String> getOptions() {
        if (optionsText == null || optionsText.isBlank()) return new ArrayList<>();
        return new ArrayList<>(Arrays.stream(optionsText.split("\n")).map(String::trim).filter(s -> !s.isEmpty()).toList());
    }

    public void setOptions(List<String> options) {
        this.optionsText = options == null || options.isEmpty() ? null : String.join("\n", options);
    }
}
