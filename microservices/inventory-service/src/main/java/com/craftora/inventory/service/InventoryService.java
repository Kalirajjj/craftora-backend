package com.craftora.inventory.service;

import com.craftora.inventory.model.*;
import com.craftora.inventory.repository.InventoryItemRepository;
import com.craftora.inventory.repository.StockReservationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Service
public class InventoryService {

    private static final Logger log = LoggerFactory.getLogger(InventoryService.class);

    private final InventoryItemRepository inventoryItemRepository;
    private final StockReservationRepository stockReservationRepository;
    private final int reservationExpiryMinutes;
    /** Starting stock given to a product that has no stock record yet (items are printed to order). */
    private int defaultStock = 100;

    public InventoryService(
            InventoryItemRepository inventoryItemRepository,
            StockReservationRepository stockReservationRepository,
            @Value("${inventory.reservation.expiry-minutes:15}") int reservationExpiryMinutes) {
        this.inventoryItemRepository = inventoryItemRepository;
        this.stockReservationRepository = stockReservationRepository;
        this.reservationExpiryMinutes = reservationExpiryMinutes;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setDefaultStock(@Value("${inventory.default-stock:100}") int defaultStock) {
        this.defaultStock = Math.max(0, defaultStock);
    }

    public Optional<InventoryItem> getByProductId(Long productId) {
        return inventoryItemRepository.findByProductId(productId);
    }

    public Optional<StockReservation> getReservationById(Long reservationId) {
        return stockReservationRepository.findById(reservationId);
    }

    @Transactional
    public InventoryItem setStock(StockUpdateDto dto) {
        if (dto.getAvailableStock() == null || dto.getAvailableStock() < 0) {
            throw new IllegalArgumentException("Available stock cannot be negative");
        }

        InventoryItem item = inventoryItemRepository.findByProductIdForUpdate(dto.getProductId())
                .orElse(new InventoryItem(dto.getProductId(), dto.getAvailableStock(), dto.getReorderThreshold()));

        item.setAvailableStock(dto.getAvailableStock());
        if (dto.getReorderThreshold() != null) {
            item.setReorderThreshold(dto.getReorderThreshold());
        }
        InventoryItem saved = inventoryItemRepository.save(item);
        log.info("Stock updated: productId={}, availableStock={}, reservedStock={}",
                saved.getProductId(), saved.getAvailableStock(), saved.getReservedStock());
        return saved;
    }

    @Transactional
    public StockReservation reserveStock(StockReservationRequestDto request) {
        if (request.getQuantity() == null || request.getQuantity() <= 0) {
            throw new IllegalArgumentException("Reservation quantity must be greater than zero");
        }
        if (request.getOrderId() == null) {
            throw new IllegalArgumentException("Order ID is required for inventory reservation");
        }
        if (request.getProductId() == null) {
            throw new IllegalArgumentException("Product ID is required for inventory reservation");
        }

        // 1. Database-level Pessimistic Row Lock (SELECT ... FOR UPDATE)
        // Must acquire the lock FIRST so concurrent requests for the same order and product are serialized
        // A product added in admin has no stock record yet. The order service has already checked the
        // product exists and is marked "In stock", so create its record with the default stock.
        Optional<InventoryItem> locked = inventoryItemRepository.findByProductIdForUpdate(request.getProductId());
        if (locked.isEmpty()) {
            if (inventoryItemRepository.insertIfMissing(request.getProductId(), defaultStock) > 0) {
                log.info("Created stock record for productId={} with default stock {}", request.getProductId(), defaultStock);
            }
            locked = inventoryItemRepository.findByProductIdForUpdate(request.getProductId());
        }
        InventoryItem item = locked
                .orElseThrow(() -> new IllegalArgumentException("Product not found in inventory: " + request.getProductId()));

        // 2. Idempotency Check (under lock): check if order already has an active reservation for this product
        List<StockReservation> existingReservations =
                stockReservationRepository.findByOrderIdAndProductId(request.getOrderId(), request.getProductId());

        for (StockReservation existing : existingReservations) {
            if (existing.getStatus() == ReservationStatus.RESERVED ||
                existing.getStatus() == ReservationStatus.COMMITTED ||
                existing.getStatus() == ReservationStatus.CONFIRMED) {

                // If existing reservation is past expiration timestamp, expire it and allow re-reservation
                if (existing.getStatus() == ReservationStatus.RESERVED &&
                    existing.getExpiresAt() != null &&
                    existing.getExpiresAt().isBefore(LocalDateTime.now())) {
                    log.info("Existing reservation id={} for orderId={} is expired. Releasing stock before re-reserving.",
                            existing.getId(), existing.getOrderId());
                    expireReservationInternal(existing);
                } else {
                    log.info("Idempotent reservation request: orderId={} already has active reservationId={} with status={}. Returning existing without double deduction.",
                            request.getOrderId(), existing.getId(), existing.getStatus());
                    return existing;
                }
            }
        }

        // 3. Stock availability verification
        if (item.getAvailableStock() < request.getQuantity()) {
            log.warn("Stock reservation rejected: productId={}, available={}, requested={}, orderId={}",
                    request.getProductId(), item.getAvailableStock(), request.getQuantity(), request.getOrderId());
            throw new IllegalStateException("Insufficient stock for product " + request.getProductId() +
                    ". Available: " + item.getAvailableStock() + ", requested: " + request.getQuantity());
        }

        // 4. Update stock inside transaction
        item.setAvailableStock(item.getAvailableStock() - request.getQuantity());
        item.setReservedStock(item.getReservedStock() + request.getQuantity());
        inventoryItemRepository.save(item);

        // 5. Create reservation record with expiration timestamp
        LocalDateTime expiresAt = LocalDateTime.now().plusMinutes(reservationExpiryMinutes);
        StockReservation reservation = new StockReservation(
                request.getOrderId(),
                request.getProductId(),
                request.getQuantity(),
                expiresAt
        );
        StockReservation saved = stockReservationRepository.save(reservation);

        log.info("Stock reserved successfully: reservationId={}, orderId={}, productId={}, quantity={}, status={}, expiresAt={}",
                saved.getId(), saved.getOrderId(), saved.getProductId(), saved.getQuantity(), saved.getStatus(), saved.getExpiresAt());

        return saved;
    }

    @Transactional
    public Optional<StockReservation> commitReservation(Long reservationId) {
        Optional<StockReservation> opt = stockReservationRepository.findById(reservationId);
        if (opt.isEmpty()) {
            return Optional.empty();
        }

        StockReservation res = opt.get();

        // Idempotent: already committed or confirmed
        if (res.getStatus() == ReservationStatus.COMMITTED || res.getStatus() == ReservationStatus.CONFIRMED) {
            log.info("Reservation id={} is already in state {}. Returning idempotently.", reservationId, res.getStatus());
            return Optional.of(res);
        }

        // Cannot commit if already released or expired
        if (res.getStatus() == ReservationStatus.RELEASED || res.getStatus() == ReservationStatus.EXPIRED) {
            throw new IllegalStateException("Cannot commit reservation id=" + reservationId + " because its status is " + res.getStatus());
        }

        // Acquire lock on inventory row to decrement reserved stock
        inventoryItemRepository.findByProductIdForUpdate(res.getProductId()).ifPresent(item -> {
            item.setReservedStock(Math.max(0, item.getReservedStock() - res.getQuantity()));
            inventoryItemRepository.save(item);
        });

        res.setStatus(ReservationStatus.COMMITTED);
        StockReservation committed = stockReservationRepository.save(res);

        log.info("Reservation committed successfully: reservationId={}, orderId={}, productId={}, quantity={}, status={}",
                committed.getId(), committed.getOrderId(), committed.getProductId(), committed.getQuantity(), committed.getStatus());

        return Optional.of(committed);
    }

    @Transactional
    public Optional<StockReservation> releaseReservation(Long reservationId) {
        Optional<StockReservation> opt = stockReservationRepository.findById(reservationId);
        if (opt.isEmpty()) {
            return Optional.empty();
        }

        StockReservation res = opt.get();

        // Idempotent: already released or expired
        if (res.getStatus() == ReservationStatus.RELEASED || res.getStatus() == ReservationStatus.EXPIRED) {
            log.info("Reservation id={} is already {}. Returning idempotently.", reservationId, res.getStatus());
            return Optional.of(res);
        }

        // Cannot release if already committed
        if (res.getStatus() == ReservationStatus.COMMITTED || res.getStatus() == ReservationStatus.CONFIRMED) {
            throw new IllegalStateException("Cannot release reservation id=" + reservationId + " because it is already COMMITTED");
        }

        // Acquire lock and restore stock
        inventoryItemRepository.findByProductIdForUpdate(res.getProductId()).ifPresent(item -> {
            item.setReservedStock(Math.max(0, item.getReservedStock() - res.getQuantity()));
            item.setAvailableStock(item.getAvailableStock() + res.getQuantity());
            inventoryItemRepository.save(item);
        });

        res.setStatus(ReservationStatus.RELEASED);
        StockReservation released = stockReservationRepository.save(res);

        log.info("Reservation released successfully: reservationId={}, orderId={}, productId={}, quantity={}, restoredAvailableStock={}",
                released.getId(), released.getOrderId(), released.getProductId(), released.getQuantity(), res.getQuantity());

        return Optional.of(released);
    }

    /**
     * Returns stock to the shelf for a cancelled order. Committed stock (paid orders) is added back
     * to available stock and marked RESTOCKED; a still-reserved hold is simply released.
     * Safe to call repeatedly: already restocked, released or expired reservations are left as they are.
     */
    @Transactional
    public Optional<StockReservation> restockReservation(Long reservationId) {
        Optional<StockReservation> opt = stockReservationRepository.findById(reservationId);
        if (opt.isEmpty()) {
            return Optional.empty();
        }
        StockReservation res = opt.get();
        if (res.getStatus() == ReservationStatus.RESTOCKED
                || res.getStatus() == ReservationStatus.RELEASED
                || res.getStatus() == ReservationStatus.EXPIRED) {
            return Optional.of(res);
        }
        if (res.getStatus() == ReservationStatus.RESERVED) {
            return releaseReservation(reservationId);
        }
        // COMMITTED / CONFIRMED: the stock already left "reserved" when it was committed
        inventoryItemRepository.findByProductIdForUpdate(res.getProductId()).ifPresent(item -> {
            item.setAvailableStock(item.getAvailableStock() + res.getQuantity());
            inventoryItemRepository.save(item);
        });
        res.setStatus(ReservationStatus.RESTOCKED);
        StockReservation saved = stockReservationRepository.save(res);
        log.info("Reservation restocked: reservationId={}, orderId={}, productId={}, quantity={}",
                saved.getId(), saved.getOrderId(), saved.getProductId(), saved.getQuantity());
        return Optional.of(saved);
    }

    @Transactional
    public boolean confirmReservationsForOrder(Long orderId) {
        List<StockReservation> reservations = stockReservationRepository.findByOrderId(orderId);
        if (reservations.isEmpty()) {
            return false;
        }

        for (StockReservation res : reservations) {
            if (res.getStatus() == ReservationStatus.RESERVED) {
                commitReservation(res.getId());
            }
        }
        return true;
    }

    @Transactional
    public boolean releaseReservationsForOrder(Long orderId) {
        List<StockReservation> reservations = stockReservationRepository.findByOrderId(orderId);
        if (reservations.isEmpty()) {
            return false;
        }

        for (StockReservation res : reservations) {
            if (res.getStatus() == ReservationStatus.RESERVED) {
                releaseReservation(res.getId());
            }
        }
        return true;
    }

    @Transactional
    public int cleanupExpiredReservations() {
        List<StockReservation> expiredList =
                stockReservationRepository.findByStatusAndExpiresAtBefore(ReservationStatus.RESERVED, LocalDateTime.now());

        if (expiredList.isEmpty()) {
            return 0;
        }

        int count = 0;
        for (StockReservation res : expiredList) {
            if (expireReservationInternal(res)) {
                count++;
            }
        }
        log.info("Cleaned up {} expired inventory reservations.", count);
        return count;
    }

    private boolean expireReservationInternal(StockReservation res) {
        if (res.getStatus() != ReservationStatus.RESERVED) {
            return false;
        }

        inventoryItemRepository.findByProductIdForUpdate(res.getProductId()).ifPresent(item -> {
            item.setReservedStock(Math.max(0, item.getReservedStock() - res.getQuantity()));
            item.setAvailableStock(item.getAvailableStock() + res.getQuantity());
            inventoryItemRepository.save(item);
        });

        res.setStatus(ReservationStatus.EXPIRED);
        stockReservationRepository.save(res);

        log.info("Expired reservation id={} for orderId={}, restored quantity={} to productId={}",
                res.getId(), res.getOrderId(), res.getQuantity(), res.getProductId());
        return true;
    }

    @Scheduled(fixedDelayString = "${inventory.reservation.cleanup-interval-ms:60000}")
    public void scheduledExpiredReservationsCleanup() {
        try {
            cleanupExpiredReservations();
        } catch (Exception e) {
            log.error("Error during scheduled expired reservation cleanup: {}", e.getMessage());
        }
    }
}
