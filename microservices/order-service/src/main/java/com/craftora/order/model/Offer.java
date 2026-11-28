package com.craftora.order.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * A promotional offer / coupon. Stored on the server so that every customer sees the same offers
 * and the discount is calculated by the server at checkout (never trusted from the browser).
 */
@Entity
@Table(name = "offers")
public class Offer {
    public static final String FREE_DELIVERY = "FREE_DELIVERY";
    public static final String FLAT_DISCOUNT = "FLAT_DISCOUNT";
    public static final String PERCENTAGE_DISCOUNT = "PERCENTAGE_DISCOUNT";
    public static final String ALL_CUSTOMERS = "ALL_CUSTOMERS";
    public static final String FIRST_TIME_BUYERS = "FIRST_TIME_BUYERS";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 160)
    private String title;

    @Column(nullable = false, unique = true, length = 40)
    private String code;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(nullable = false, length = 30)
    private String type = FLAT_DISCOUNT;

    @Column(name = "target_audience", nullable = false, length = 30)
    private String targetAudience = ALL_CUSTOMERS;

    @Column(name = "discount_amount", nullable = false, precision = 10, scale = 2)
    private BigDecimal discountAmount = BigDecimal.ZERO;

    @Column(name = "min_order_amount", nullable = false, precision = 10, scale = 2)
    private BigDecimal minOrderAmount = BigDecimal.ZERO;

    // May hold an uploaded banner as a data: URL, so it needs unlimited length
    @Column(name = "banner_image_url", columnDefinition = "TEXT")
    private String bannerImageUrl;

    @Column(name = "badge_text", length = 80)
    private String badgeText;

    @Column(name = "button_text", length = 80)
    private String buttonText;

    @Column(name = "button_link", length = 300)
    private String buttonLink;

    @Column(name = "highlight_color", length = 20)
    private String highlightColor;

    /**
     * Banner designed by the admin as HTML/CSS. Shown on the home page inside a sandboxed frame
     * that cannot run scripts. When set, it replaces the image/badge/button banner.
     */
    @Column(name = "banner_html", columnDefinition = "TEXT")
    private String bannerHtml;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getTargetAudience() { return targetAudience; }
    public void setTargetAudience(String targetAudience) { this.targetAudience = targetAudience; }
    public BigDecimal getDiscountAmount() { return discountAmount; }
    public void setDiscountAmount(BigDecimal discountAmount) { this.discountAmount = discountAmount; }
    public BigDecimal getMinOrderAmount() { return minOrderAmount; }
    public void setMinOrderAmount(BigDecimal minOrderAmount) { this.minOrderAmount = minOrderAmount; }
    public String getBannerImageUrl() { return bannerImageUrl; }
    public void setBannerImageUrl(String bannerImageUrl) { this.bannerImageUrl = bannerImageUrl; }
    public String getBadgeText() { return badgeText; }
    public void setBadgeText(String badgeText) { this.badgeText = badgeText; }
    public String getButtonText() { return buttonText; }
    public void setButtonText(String buttonText) { this.buttonText = buttonText; }
    public String getButtonLink() { return buttonLink; }
    public void setButtonLink(String buttonLink) { this.buttonLink = buttonLink; }
    public String getHighlightColor() { return highlightColor; }
    public void setHighlightColor(String highlightColor) { this.highlightColor = highlightColor; }
    public String getBannerHtml() { return bannerHtml; }
    public void setBannerHtml(String bannerHtml) { this.bannerHtml = bannerHtml; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
