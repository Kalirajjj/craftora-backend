package com.craftora.order.controller;

import com.craftora.order.model.StoreSetting;
import com.craftora.order.service.StoreSettingService;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Store settings: public read of storefront settings, admin create/edit/delete. */
@RestController
@RequestMapping("/api")
public class StoreSettingController {
    private static final Logger log = LoggerFactory.getLogger(StoreSettingController.class);
    private final StoreSettingService service;

    public StoreSettingController(StoreSettingService service) {
        this.service = service;
    }

    private static void requireAdmin(String role) {
        if (!"ROLE_ADMIN".equals(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin access required.");
        }
    }

    /** Public: settings the storefront needs, e.g. FREE_DELIVERY for the checkout and cart. */
    @GetMapping("/settings/public")
    public List<StoreSetting> publicSettings() {
        return service.publicSettings();
    }

    @GetMapping("/admin/settings")
    public List<StoreSetting> all(@RequestHeader(value = "X-User-Role", required = false) String role) {
        requireAdmin(role);
        return service.all();
    }

    @PostMapping("/admin/settings")
    public ResponseEntity<StoreSetting> create(@RequestHeader(value = "X-User-Role", required = false) String role,
                                               @RequestBody StoreSetting setting) {
        requireAdmin(role);
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(setting));
    }

    /** Dashboard switch. Body: {"online": true|false, "backOnlineAt": "2026-11-29T04:30:00Z" (required when going offline)}. */
    @PutMapping("/admin/settings/store-online")
    public StoreSetting setStoreOnline(@RequestHeader(value = "X-User-Role", required = false) String role,
                                       @RequestBody Map<String, Object> body) {
        requireAdmin(role);
        Object online = body == null ? null : body.get("online");
        if (!(online instanceof Boolean) && !"true".equals(String.valueOf(online)) && !"false".equals(String.valueOf(online))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Send online: true or false.");
        }
        boolean goOnline = Boolean.parseBoolean(String.valueOf(online));
        java.time.Instant backAt = null;
        Object back = body.get("backOnlineAt");
        if (back != null && !String.valueOf(back).isBlank()) {
            try {
                backAt = java.time.Instant.parse(String.valueOf(back).trim());
            } catch (RuntimeException ex) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The back-online time could not be read.");
            }
        }
        return service.setStoreOnline(goOnline, backAt);
    }

    @PutMapping("/admin/settings/{code}")
    public StoreSetting update(@RequestHeader(value = "X-User-Role", required = false) String role,
                               @PathVariable String code, @RequestBody StoreSetting setting) {
        requireAdmin(role);
        return service.update(code, setting);
    }

    @DeleteMapping("/admin/settings/{code}")
    public ResponseEntity<Void> delete(@RequestHeader(value = "X-User-Role", required = false) String role,
                                       @PathVariable String code) {
        requireAdmin(role);
        service.delete(code);
        return ResponseEntity.noContent().build();
    }

    /** Send the reason as {"message": "..."} so the admin page can show it. */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> onStatus(ResponseStatusException ex) {
        String reason = ex.getReason() == null ? "Request failed." : ex.getReason();
        log.warn("Store settings request rejected: {}", reason);
        return ResponseEntity.status(ex.getStatusCode()).body(Map.of("message", reason));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> onUnreadable(HttpMessageNotReadableException ex) {
        log.warn("Store settings request body could not be read: {}", ex.getMessage());
        return ResponseEntity.badRequest().body(Map.of("message", "The setting could not be read. Please refresh the page and try again."));
    }
}
