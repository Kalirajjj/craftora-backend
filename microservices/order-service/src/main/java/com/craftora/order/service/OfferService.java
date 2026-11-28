package com.craftora.order.service;

import com.craftora.order.model.Offer;
import com.craftora.order.model.OrderStatus;
import com.craftora.order.repository.OfferRepository;
import com.craftora.order.repository.OrderRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Server-side coupon rules. These mirror the rules the storefront used to apply in the browser,
 * but are now the single source of truth for every checkout.
 */
@Service
public class OfferService {

    // Fallbacks only: the real values come from Admin → Store settings.
    public static final BigDecimal STANDARD_SHIPPING_FEE = new BigDecimal("99");
    public static final BigDecimal EXPRESS_SHIPPING_FEE = new BigDecimal("199");
    public static final BigDecimal FREE_SHIPPING_THRESHOLD = new BigDecimal("299");

    private final OfferRepository offers;
    private final OrderRepository orders;
    private final StoreSettingService settings;

    public OfferService(OfferRepository offers, OrderRepository orders, StoreSettingService settings) {
        this.offers = offers;
        this.orders = orders;
        this.settings = settings;
    }

    /** Result of applying a coupon to a subtotal. */
    public record Evaluation(boolean valid, Offer offer, BigDecimal discount, boolean freeDelivery, String message) {}

    /** Full price breakdown the server charges for. */
    public record Quote(BigDecimal subtotal, BigDecimal discount, BigDecimal shippingFee, BigDecimal total,
                        String shippingMethod, Offer appliedOffer) {}

    public static String normaliseShippingMethod(String method) {
        return "EXPRESS".equalsIgnoreCase(method) ? "EXPRESS" : "STANDARD";
    }

    public Evaluation evaluate(String rawCode, BigDecimal subtotal, String customerEmail) {
        return evaluate(rawCode, subtotal, customerEmail, null);
    }

    /**
     * @param customerPhone 10-digit phone from checkout, or null when not known yet (coupon preview).
     *                      First-order offers are refused if this phone already has a confirmed order,
     *                      so they can't be reused by signing up again with another email.
     */
    public Evaluation evaluate(String rawCode, BigDecimal subtotal, String customerEmail, String customerPhone) {
        if (rawCode == null || rawCode.isBlank()) {
            return new Evaluation(false, null, BigDecimal.ZERO, false, "Please enter a coupon code.");
        }
        String code = rawCode.trim().toUpperCase(Locale.ROOT);
        Offer offer = offers.findByCodeIgnoreCase(code).filter(Offer::isActive).orElse(null);
        if (offer == null) {
            return new Evaluation(false, null, BigDecimal.ZERO, false, "Coupon code \"" + code + "\" is invalid or expired.");
        }

        if (Offer.FIRST_TIME_BUYERS.equals(offer.getTargetAudience())) {
            if (customerEmail == null || customerEmail.isBlank()) {
                return new Evaluation(false, offer, BigDecimal.ZERO, false, "Sign in to use this first-order offer.");
            }
            boolean hasPaidOrder = orders.findAllByCustomerEmailIgnoreCaseOrderByCreatedAtDesc(customerEmail.trim()).stream()
                    .anyMatch(o -> OrderStatus.PAID_STATES.contains(String.valueOf(o.getOrderStatus()).toUpperCase(Locale.ROOT)));
            if (!hasPaidOrder && customerPhone != null && !customerPhone.isBlank()) {
                hasPaidOrder = orders.findAllByCustomerPhone(customerPhone.trim()).stream()
                        .anyMatch(o -> OrderStatus.PAID_STATES.contains(String.valueOf(o.getOrderStatus()).toUpperCase(Locale.ROOT)));
            }
            if (hasPaidOrder) {
                return new Evaluation(false, offer, BigDecimal.ZERO, false,
                        "This offer is exclusive to first-time customers on their first purchase.");
            }
        }

        BigDecimal min = offer.getMinOrderAmount() == null ? BigDecimal.ZERO : offer.getMinOrderAmount();
        if (min.signum() > 0 && subtotal.compareTo(min) < 0) {
            return new Evaluation(false, offer, BigDecimal.ZERO, false,
                    "Minimum order amount of ₹" + min.stripTrailingZeros().toPlainString() + " is required for this offer.");
        }

        BigDecimal value = offer.getDiscountAmount() == null ? BigDecimal.ZERO : offer.getDiscountAmount();
        BigDecimal discount = BigDecimal.ZERO;
        boolean freeDelivery = false;
        switch (offer.getType()) {
            case Offer.FREE_DELIVERY -> freeDelivery = true;
            case Offer.FLAT_DISCOUNT -> discount = value.min(subtotal);
            case Offer.PERCENTAGE_DISCOUNT -> discount = subtotal.multiply(value)
                    .divide(new BigDecimal("100"), 0, RoundingMode.HALF_UP).min(subtotal);
            default -> { }
        }
        return new Evaluation(true, offer, discount, freeDelivery, "Offer applied: " + offer.getTitle() + "!");
    }

    /**
     * Calculates what the customer must pay. Throws 400 if a coupon was supplied but is not valid,
     * so the customer is never silently charged a different amount than they saw.
     */
    public Quote quote(BigDecimal subtotal, String shippingMethod, String couponCode, String customerEmail) {
        return quote(subtotal, shippingMethod, couponCode, customerEmail, null);
    }

    public Quote quote(BigDecimal subtotal, String shippingMethod, String couponCode, String customerEmail,
                       String customerPhone) {
        String method = normaliseShippingMethod(shippingMethod);
        Evaluation eval = null;
        if (couponCode != null && !couponCode.isBlank()) {
            eval = evaluate(couponCode, subtotal, customerEmail, customerPhone);
            if (!eval.valid()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, eval.message());
            }
        }
        BigDecimal discount = eval == null ? BigDecimal.ZERO : eval.discount();

        BigDecimal shipping;
        if (subtotal.signum() == 0) {
            shipping = BigDecimal.ZERO;
        } else if ("EXPRESS".equals(method)) {
            shipping = settings.number(StoreSettingService.EXPRESS_DELIVERY_FEE, EXPRESS_SHIPPING_FEE);
        } else if (eval != null && eval.freeDelivery()) {
            shipping = BigDecimal.ZERO;
        } else if (subtotal.compareTo(settings.number(StoreSettingService.FREE_DELIVERY, FREE_SHIPPING_THRESHOLD)) >= 0) {
            shipping = BigDecimal.ZERO;
        } else {
            shipping = settings.number(StoreSettingService.STANDARD_DELIVERY_FEE, STANDARD_SHIPPING_FEE);
        }

        BigDecimal total = subtotal.subtract(discount).add(shipping).max(BigDecimal.ZERO);
        return new Quote(subtotal, discount, shipping, total, method, eval == null ? null : eval.offer());
    }

    public List<Offer> activeOffers() {
        return offers.findAllByActiveTrueOrderByCreatedAtDesc();
    }

    public List<Offer> allOffers() {
        return offers.findAllByOrderByCreatedAtDesc();
    }

    public Offer save(Offer incoming, Long id) {
        Offer offer = id == null ? new Offer()
                : offers.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Offer not found."));
        String code = incoming.getCode() == null ? "" : incoming.getCode().trim().toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z0-9_-]{3,40}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Coupon code must be 3-40 letters, numbers, - or _.");
        }
        if (!code.equalsIgnoreCase(offer.getCode() == null ? "" : offer.getCode()) && offers.existsByCodeIgnoreCase(code)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Another offer already uses this code.");
        }
        if (incoming.getTitle() == null || incoming.getTitle().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Offer title is required.");
        }
        String type = incoming.getType() == null ? "" : incoming.getType().trim().toUpperCase(Locale.ROOT);
        if (!List.of(Offer.FREE_DELIVERY, Offer.FLAT_DISCOUNT, Offer.PERCENTAGE_DISCOUNT).contains(type)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown offer type.");
        }
        BigDecimal amount = incoming.getDiscountAmount() == null ? BigDecimal.ZERO : incoming.getDiscountAmount();
        if (amount.signum() < 0 || (Offer.PERCENTAGE_DISCOUNT.equals(type) && amount.compareTo(new BigDecimal("90")) > 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Discount must be positive (and at most 90%).");
        }
        BigDecimal min = incoming.getMinOrderAmount() == null ? BigDecimal.ZERO : incoming.getMinOrderAmount();
        if (min.signum() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Minimum order amount cannot be negative.");
        }
        String audience = Offer.FIRST_TIME_BUYERS.equalsIgnoreCase(incoming.getTargetAudience())
                ? Offer.FIRST_TIME_BUYERS : Offer.ALL_CUSTOMERS;

        offer.setCode(code);
        offer.setTitle(incoming.getTitle().trim());
        offer.setDescription(incoming.getDescription());
        offer.setType(type);
        offer.setTargetAudience(audience);
        offer.setDiscountAmount(amount);
        offer.setMinOrderAmount(min);
        offer.setBannerImageUrl(incoming.getBannerImageUrl());
        offer.setBadgeText(incoming.getBadgeText());
        offer.setButtonText(incoming.getButtonText());
        offer.setButtonLink(incoming.getButtonLink());
        offer.setHighlightColor(incoming.getHighlightColor());
        String html = incoming.getBannerHtml() == null ? null : incoming.getBannerHtml().trim();
        if (html != null && html.length() > 50_000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "The banner HTML is too long (max 50,000 characters). Use image links instead of pasting images.");
        }
        offer.setBannerHtml(html == null || html.isEmpty() ? null : html);
        offer.setActive(incoming.isActive());
        return offers.save(offer);
    }

    public Offer setActive(Long id, boolean active) {
        Offer offer = offers.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Offer not found."));
        offer.setActive(active);
        return offers.save(offer);
    }

    public void delete(Long id) {
        if (!offers.existsById(id)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Offer not found.");
        offers.deleteById(id);
    }

    /** Seeds the storefront's launch offers (free delivery is now a store setting, not an offer) the first time the service starts. */
    @EventListener(ApplicationReadyEvent.class)
    public void seedDefaultOffers() {
        if (offers.count() > 0) return;
        offers.save(seed("Welcome Gift: Flat ₹50 Off First Purchase", "WELCOME50",
                "Get an instant flat ₹50 discount automatically on your very first order of any 3D creation.",
                Offer.FLAT_DISCOUNT, Offer.FIRST_TIME_BUYERS, "50", "0", "/images/offers/first-order-50.svg",
                "FLAT ₹50 OFF", "Explore Collection", "#FF2E93"));
        offers.save(seed("Super Saver: Flat ₹100 Off Orders Above ₹499", "OFF499",
                "Flat ₹100 instant discount on all custom prints, desk accessories and planters above ₹499.",
                Offer.FLAT_DISCOUNT, Offer.ALL_CUSTOMERS, "100", "499", "/images/offers/flat-100-499.svg",
                "FLAT ₹100 OFF", "Shop Now", "#A855F7"));
        offers.save(seed("Decor Special: 15% Off Desk Accessories", "CRAFT15",
                "Upgrade your workspace with 15% off artisanal geometric vases and organizers.",
                Offer.PERCENTAGE_DISCOUNT, Offer.ALL_CUSTOMERS, "15", "0", "/images/offers/weekend-craft-15.svg",
                "15% OFF", "View Decor", "#10B981"));
    }

    private static Offer seed(String title, String code, String description, String type, String audience,
                              String amount, String min, String banner, String badge, String button, String color) {
        Offer o = new Offer();
        o.setTitle(title);
        o.setCode(code);
        o.setDescription(description);
        o.setType(type);
        o.setTargetAudience(audience);
        o.setDiscountAmount(new BigDecimal(amount));
        o.setMinOrderAmount(new BigDecimal(min));
        o.setBannerImageUrl(banner);
        o.setBadgeText(badge);
        o.setButtonText(button);
        o.setButtonLink("/shop");
        o.setHighlightColor(color);
        o.setActive(true);
        return o;
    }
}
