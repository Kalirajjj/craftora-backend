package com.craftora.inventory.controller;

import com.craftora.inventory.model.InventoryItem;
import com.craftora.inventory.model.StockReservation;
import com.craftora.inventory.model.StockReservationRequestDto;
import com.craftora.inventory.model.StockUpdateDto;
import com.craftora.inventory.service.InventoryService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/inventory")
public class InventoryController {

    private final InventoryService inventoryService;

    public InventoryController(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, Object>> health() {
        return ResponseEntity.ok(Map.of(
                "service", "inventory-service",
                "status", "UP",
                "port", 8086
        ));
    }

    @GetMapping("/product/{productId}")
    public ResponseEntity<InventoryItem> getByProductId(@PathVariable Long productId) {
        return inventoryService.getByProductId(productId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/stock")
    public ResponseEntity<?> updateStock(
            @RequestHeader(value = "X-User-Role", required = false) String userRoleHeader,
            @Valid @RequestBody StockUpdateDto dto) {
        if (userRoleHeader == null || !userRoleHeader.contains("ROLE_ADMIN")) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "Forbidden: Admin role required to update inventory"));
        }
        try {
            InventoryItem item = inventoryService.setStock(dto);
            return ResponseEntity.ok(item);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/reserve")
    public ResponseEntity<?> reserveStock(@Valid @RequestBody StockReservationRequestDto dto) {
        try {
            StockReservation reservation = inventoryService.reserveStock(dto);
            return ResponseEntity.status(HttpStatus.CREATED).body(reservation);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/reservations/{id}")
    public ResponseEntity<?> getReservation(@PathVariable Long id) {
        return inventoryService.getReservationById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/reservations/{id}/commit")
    public ResponseEntity<?> commitReservation(@PathVariable Long id) {
        try {
            var committed = inventoryService.commitReservation(id);
            if (committed.isPresent()) {
                return ResponseEntity.ok(committed.get());
            }
            return ResponseEntity.notFound().build();
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/reservations/{id}/release")
    public ResponseEntity<?> releaseReservation(@PathVariable Long id) {
        try {
            var released = inventoryService.releaseReservation(id);
            if (released.isPresent()) {
                return ResponseEntity.ok(released.get());
            }
            return ResponseEntity.notFound().build();
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage()));
        }
    }

    /** Called by order-service when a paid order is cancelled before it ships. */
    @PostMapping("/reservations/{id}/restock")
    public ResponseEntity<?> restockReservation(@PathVariable Long id) {
        var restocked = inventoryService.restockReservation(id);
        if (restocked.isPresent()) {
            return ResponseEntity.ok(restocked.get());
        }
        return ResponseEntity.notFound().build();
    }

    @PostMapping("/confirm-reservation/{orderId}")
    public ResponseEntity<?> confirmReservation(@PathVariable Long orderId) {
        boolean confirmed = inventoryService.confirmReservationsForOrder(orderId);
        if (confirmed) {
            return ResponseEntity.ok(Map.of("message", "Reservations confirmed for order " + orderId));
        }
        return ResponseEntity.notFound().build();
    }

    @PostMapping("/release-reservation/{orderId}")
    public ResponseEntity<?> releaseReservationByOrder(@PathVariable Long orderId) {
        boolean released = inventoryService.releaseReservationsForOrder(orderId);
        if (released) {
            return ResponseEntity.ok(Map.of("message", "Reservations released for order " + orderId));
        }
        return ResponseEntity.notFound().build();
    }

    @PostMapping("/cleanup-expired")
    public ResponseEntity<?> cleanupExpired() {
        int cleaned = inventoryService.cleanupExpiredReservations();
        return ResponseEntity.ok(Map.of("cleanedUpCount", cleaned));
    }
}
