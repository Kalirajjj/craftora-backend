package com.craftora.order.controller;

import com.craftora.order.model.Offer;
import com.craftora.order.service.OfferService;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Offers / coupons, stored on the server and shared by every customer. */
@RestController
@RequestMapping("/api")
public class OfferController {
    private final OfferService offerService;

    public OfferController(OfferService offerService) {
        this.offerService = offerService;
    }

    private static void requireAdmin(String role) {
        if (!"ROLE_ADMIN".equals(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin access required.");
        }
    }

    /** Public: active offers for banners and the checkout page. */
    @GetMapping("/offers")
    public List<Offer> activeOffers() {
        return offerService.activeOffers();
    }

    /**
     * Previews a coupon for the shopper's current subtotal. This is only a preview for the UI; the
     * checkout endpoint recalculates everything from live product prices.
     */
    @PostMapping("/offers/validate")
    public Map<String, Object> validate(
            @RequestHeader(value = "X-User-Email", required = false) String authEmail,
            @RequestBody Map<String, Object> body) {
        String code = body.get("code") == null ? null : body.get("code").toString();
        BigDecimal subtotal;
        try {
            subtotal = body.get("subtotal") == null ? BigDecimal.ZERO : new BigDecimal(body.get("subtotal").toString());
        } catch (NumberFormatException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid subtotal.");
        }
        if (subtotal.signum() < 0) subtotal = BigDecimal.ZERO;
        OfferService.Evaluation eval = offerService.evaluate(code, subtotal, authEmail);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("valid", eval.valid());
        result.put("offer", eval.offer());
        result.put("discount", eval.discount());
        result.put("isFreeDelivery", eval.freeDelivery());
        result.put("message", eval.message());
        return result;
    }

    @GetMapping("/admin/offers")
    public List<Offer> allOffers(@RequestHeader(value = "X-User-Role", required = false) String role) {
        requireAdmin(role);
        return offerService.allOffers();
    }

    @PostMapping("/admin/offers")
    public ResponseEntity<Offer> create(@RequestHeader(value = "X-User-Role", required = false) String role,
                                        @RequestBody Offer offer) {
        requireAdmin(role);
        return ResponseEntity.status(HttpStatus.CREATED).body(offerService.save(offer, null));
    }

    @PutMapping("/admin/offers/{id}")
    public Offer update(@RequestHeader(value = "X-User-Role", required = false) String role,
                        @PathVariable Long id, @RequestBody Offer offer) {
        requireAdmin(role);
        return offerService.save(offer, id);
    }

    @PatchMapping("/admin/offers/{id}/active")
    public Offer setActive(@RequestHeader(value = "X-User-Role", required = false) String role,
                           @PathVariable Long id, @RequestBody Map<String, Boolean> body) {
        requireAdmin(role);
        return offerService.setActive(id, Boolean.TRUE.equals(body.get("active")));
    }

    @DeleteMapping("/admin/offers/{id}")
    public ResponseEntity<Void> delete(@RequestHeader(value = "X-User-Role", required = false) String role,
                                       @PathVariable Long id) {
        requireAdmin(role);
        offerService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
