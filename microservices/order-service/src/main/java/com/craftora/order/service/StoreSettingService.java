package com.craftora.order.service;

import com.craftora.order.model.StoreSetting;
import com.craftora.order.repository.StoreSettingRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Admin-editable store settings (Admin → Store settings). */
@Service
public class StoreSettingService {

    public static final String FREE_DELIVERY = "FREE_DELIVERY";
    public static final String STANDARD_DELIVERY_FEE = "STANDARD_DELIVERY_FEE";
    public static final String EXPRESS_DELIVERY_FEE = "EXPRESS_DELIVERY_FEE";
    public static final String DAMAGE_REPORT_DAYS = "DAMAGE_REPORT_DAYS";
    public static final String DISPATCH_DAYS = "DISPATCH_DAYS";
    public static final String COD_STATES = "COD_STATES";
    public static final String STORE_ONLINE = "STORE_ONLINE";
    public static final String GIFT_WRAP_FEE = "GIFT_WRAP_FEE";
    public static final String STORE_OFFLINE_MESSAGE = "STORE_OFFLINE_MESSAGE";
    /** When the store opens again (ISO instant, e.g. 2026-11-29T04:30:00Z). Empty while online. */
    public static final String STORE_BACK_ONLINE_AT = "STORE_BACK_ONLINE_AT";

    private static final Logger log = LoggerFactory.getLogger(StoreSettingService.class);
    private static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]{1,59}$");
    private static final Set<String> TYPES = Set.of(StoreSetting.NUMBER, StoreSetting.TEXT, StoreSetting.DATE, StoreSetting.BOOLEAN);

    private final StoreSettingRepository settings;

    public StoreSettingService(StoreSettingRepository settings) {
        this.settings = settings;
    }

    /** Built-in settings the checkout reads. Added once; admin changes are never overwritten. */
    @EventListener(ApplicationReadyEvent.class)
    public void seedDefaults() {
        seed(FREE_DELIVERY, "Free delivery for orders of this amount or more (₹)", "299",
                "Standard delivery is free when the cart subtotal reaches this amount.");
        seed(STANDARD_DELIVERY_FEE, "Standard delivery charge (₹)", "99",
                "Charged for standard delivery below the free delivery amount.");
        seed(EXPRESS_DELIVERY_FEE, "Express delivery charge (₹)", "199",
                "Charged whenever the customer chooses express delivery.");
        seed(GIFT_WRAP_FEE, "Gift wrap charge per item (₹)", "25",
                "Added for each item the customer chooses to gift wrap at checkout.");
        seed(DAMAGE_REPORT_DAYS, "Days to report a damaged or wrong item", "3",
                "Shown in the Refund policy: customers must report damage within this many days of delivery.");
        seed(DISPATCH_DAYS, "Days to print and dispatch an order", "3",
                "Shown in the Shipping policy: business days from order confirmation to dispatch.");
        // Business details shown in the footer, contact links and policy pages (from the original footer).
        seed(STORE_ONLINE, StoreSetting.BOOLEAN, "Store is taking orders", "true",
                "Switch from the admin dashboard. When off, customers can browse and add to cart but can't place orders.");
        seed(STORE_OFFLINE_MESSAGE, StoreSetting.TEXT, "Message shown while the store is offline",
                "Sorry, we're not taking orders today. You can still browse and add items to your cart, and place your order when we're back.",
                "Shown on the home page, cart and checkout while the store is offline.");
        seed(COD_STATES, StoreSetting.TEXT, "States where Cash on Delivery is available", "Tamil Nadu, Puducherry",
                "Comma separated. Spelling doesn't matter (TN, Tamilnadu, Pondicherry also match). Leave empty to turn COD off.");
        seed("BUSINESS_NAME", StoreSetting.TEXT, "Business name", "Craftora 3D",
                "Shown in the footer and policy pages.");
        seed("CONTACT_EMAIL", StoreSetting.TEXT, "Contact email", "craftora3d@gmail.com",
                "Shown in the footer and policy pages.");
        seed("CONTACT_PHONE", StoreSetting.TEXT, "Contact phone", "+91 93614 16827",
                "Shown in the footer and policy pages.");
        seed("BUSINESS_CITY", StoreSetting.TEXT, "Business city", "Chennai",
                "Used in the policy pages (place of business and courts).");
        seed("BUSINESS_STATE", StoreSetting.TEXT, "Business state", "Tamil Nadu",
                "Used in the policy pages (place of business).");
    }

    private void seed(String code, String name, String value, String description) {
        seed(code, StoreSetting.NUMBER, name, value, description);
    }

    private void seed(String code, String type, String name, String value, String description) {
        if (!settings.existsById(code)) {
            settings.save(new StoreSetting(code, name, type, value, description, true, true));
            log.info("Added store setting {} = {}", code, value);
        }
    }

    /** Text value of a setting, or the fallback when it is missing. */
    public String text(String code, String fallback) {
        return settings.findById(code).map(StoreSetting::getValue).orElse(fallback);
    }

    /**
     * False while the owner has paused orders. Opens again by itself once the
     * "back online" time (STORE_BACK_ONLINE_AT) has passed.
     */
    public boolean storeOnline() {
        if (!"false".equalsIgnoreCase(text(STORE_ONLINE, "true").trim())) return true;
        java.time.Instant back = backOnlineAt();
        return back != null && !java.time.Instant.now().isBefore(back);
    }

    public java.time.Instant backOnlineAt() {
        String v = text(STORE_BACK_ONLINE_AT, "");
        if (v == null || v.isBlank()) return null;
        try { return java.time.Instant.parse(v.trim()); } catch (RuntimeException ex) { return null; }
    }

    /** Dashboard switch: store online (taking orders) or offline until backOnlineAt. */
    public StoreSetting setStoreOnline(boolean online, java.time.Instant backOnlineAt) {
        if (!online) {
            if (backOnlineAt == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose when the store will be back online.");
            }
            if (!backOnlineAt.isAfter(java.time.Instant.now())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The back-online time must be in the future.");
            }
            if (backOnlineAt.isAfter(java.time.Instant.now().plus(java.time.Duration.ofDays(90)))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a back-online time within the next 90 days.");
            }
        }
        StoreSetting back = settings.findById(STORE_BACK_ONLINE_AT).orElseGet(() -> new StoreSetting(STORE_BACK_ONLINE_AT,
                "Store back online at", StoreSetting.TEXT, "",
                "Set from the dashboard when the store goes offline. Shown to customers; the store opens again by itself at this time.",
                true, true));
        back.setPublicVisible(true);
        back.setValue(online ? "" : backOnlineAt.toString());
        settings.save(back);
        return setStoreOnline(online);
    }

    /** Dashboard switch: store online (taking orders) or offline. */
    public StoreSetting setStoreOnline(boolean online) {
        StoreSetting s = settings.findById(STORE_ONLINE).orElseGet(() -> new StoreSetting(STORE_ONLINE,
                "Store is taking orders", StoreSetting.BOOLEAN, "true",
                "Switch from the admin dashboard. When off, customers can browse and add to cart but can't place orders.",
                true, true));
        s.setValueType(StoreSetting.BOOLEAN);
        s.setPublicVisible(true);
        s.setValue(online ? "true" : "false");
        StoreSetting saved = settings.save(s);
        log.info("Store switched {}", online ? "ONLINE" : "OFFLINE");
        return saved;
    }

    public List<StoreSetting> all() {
        return settings.findAllByOrderByCodeAsc();
    }

    public List<StoreSetting> publicSettings() {
        return settings.findAllByPublicVisibleTrueOrderByCodeAsc();
    }

    /** Number value of a setting, or the fallback when it is missing or not a valid number. */
    public BigDecimal number(String code, BigDecimal fallback) {
        return settings.findById(code)
                .map(StoreSetting::getValue)
                .map(v -> {
                    try { return new BigDecimal(v.trim()); } catch (RuntimeException ex) { return null; }
                })
                .orElse(fallback);
    }

    public StoreSetting create(StoreSetting input) {
        String code = input.getCode() == null ? "" : input.getCode().trim().toUpperCase(Locale.ROOT);
        if (!CODE.matcher(code).matches()) {
            throw bad("Code must start with a letter and use only A–Z, 0–9 and _ (2–60 characters), e.g. FREE_DELIVERY.");
        }
        if (settings.existsById(code)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A setting with code " + code + " already exists.");
        }
        StoreSetting s = new StoreSetting();
        s.setCode(code);
        s.setValueType(type(input.getValueType()));
        apply(s, input);
        return settings.save(s);
    }

    public StoreSetting update(String rawCode, StoreSetting input) {
        String code = rawCode == null ? "" : rawCode.trim().toUpperCase(Locale.ROOT);
        StoreSetting s = settings.findById(code)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Setting " + code + " not found."));
        if (!s.isSystem()) {
            s.setValueType(type(input.getValueType()));
        }
        apply(s, input);
        return settings.save(s);
    }

    public void delete(String rawCode) {
        String code = rawCode == null ? "" : rawCode.trim().toUpperCase(Locale.ROOT);
        StoreSetting s = settings.findById(code)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Setting " + code + " not found."));
        if (s.isSystem()) {
            throw bad(code + " is used by the store and can't be deleted. Change its value instead.");
        }
        settings.delete(s);
    }

    private void apply(StoreSetting s, StoreSetting input) {
        String name = input.getName() == null ? "" : input.getName().trim();
        if (name.isEmpty() || name.length() > 150) throw bad("Enter a name (up to 150 characters).");
        String description = input.getDescription() == null ? null : input.getDescription().trim();
        if (description != null && description.length() > 500) throw bad("Description can be up to 500 characters.");
        s.setName(name);
        s.setDescription(description == null || description.isEmpty() ? null : description);
        s.setValue(cleanValue(s.getValueType(), input.getValue(), s.isSystem()));
        if (!s.isSystem()) s.setPublicVisible(input.isPublicVisible());
    }

    private static String cleanValue(String type, String raw, boolean system) {
        String v = raw == null ? "" : raw.trim();
        switch (type) {
            case StoreSetting.NUMBER -> {
                try {
                    BigDecimal n = new BigDecimal(v);
                    if (system && n.signum() < 0) throw bad("This value can't be negative.");
                    return n.stripTrailingZeros().toPlainString();
                } catch (NumberFormatException ex) {
                    throw bad("Enter a number, e.g. 299.");
                }
            }
            case StoreSetting.DATE -> {
                try {
                    return LocalDate.parse(v).toString();
                } catch (DateTimeParseException ex) {
                    throw bad("Enter a date as YYYY-MM-DD.");
                }
            }
            case StoreSetting.BOOLEAN -> {
                if (!v.equalsIgnoreCase("true") && !v.equalsIgnoreCase("false")) throw bad("Choose Yes or No.");
                return v.toLowerCase(Locale.ROOT);
            }
            default -> {
                if (v.length() > 2000) throw bad("Text can be up to 2,000 characters.");
                return v;
            }
        }
    }

    private static String type(String raw) {
        String t = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!TYPES.contains(t)) throw bad("Type must be Number, Text, Date or Yes/No.");
        return t;
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
