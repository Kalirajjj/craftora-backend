package com.craftora.inventory;

import com.craftora.inventory.model.InventoryItem;
import com.craftora.inventory.model.ReservationStatus;
import com.craftora.inventory.model.StockReservation;
import com.craftora.inventory.model.StockReservationRequestDto;
import com.craftora.inventory.model.StockUpdateDto;
import com.craftora.inventory.repository.InventoryItemRepository;
import com.craftora.inventory.repository.StockReservationRepository;
import com.craftora.inventory.service.InventoryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class InventoryConcurrencyTests {

    @Autowired
    private InventoryService inventoryService;

    @Autowired
    private InventoryItemRepository inventoryItemRepository;

    @Autowired
    private StockReservationRepository stockReservationRepository;

    private void initStock(Long productId, int quantity) {
        stockReservationRepository.findAll().stream()
                .filter(r -> productId.equals(r.getProductId()))
                .forEach(stockReservationRepository::delete);

        StockUpdateDto updateDto = new StockUpdateDto();
        updateDto.setProductId(productId);
        updateDto.setAvailableStock(quantity);
        updateDto.setReorderThreshold(2);
        inventoryService.setStock(updateDto);

        inventoryItemRepository.findByProductId(productId).ifPresent(item -> {
            item.setReservedStock(0);
            inventoryItemRepository.save(item);
        });
    }

    /**
     * TEST 1: Stock = 1, Two concurrent reservation requests for quantity 1.
     * Expected: Exactly ONE succeeds. Exactly ONE fails. Final stock = 0, never negative.
     */
    @Test
    void test1_twoConcurrentReservationsOnSingleStock() throws Exception {
        Long productId = 201L;
        initStock(productId, 1);

        int concurrency = 2;
        ExecutorService executor = Executors.newFixedThreadPool(concurrency);
        CountDownLatch readyLatch = new CountDownLatch(concurrency);
        CountDownLatch startLatch = new CountDownLatch(1);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger failureCount = new AtomicInteger(0);

        for (int i = 0; i < concurrency; i++) {
            final Long orderId = 6000L + i;
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    StockReservationRequestDto req = new StockReservationRequestDto();
                    req.setProductId(productId);
                    req.setOrderId(orderId);
                    req.setQuantity(1);

                    inventoryService.reserveStock(req);
                    successCount.incrementAndGet();
                } catch (Exception e) {
                    failureCount.incrementAndGet();
                }
            });
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown(); // Release both threads concurrently

        executor.shutdown();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));

        assertEquals(1, successCount.get(), "Exactly one concurrent reservation should succeed");
        assertEquals(1, failureCount.get(), "Exactly one concurrent reservation should fail");

        InventoryItem item = inventoryService.getByProductId(productId).orElseThrow();
        assertEquals(0, item.getAvailableStock(), "Available stock must be 0 and never negative");
        assertEquals(1, item.getReservedStock(), "Reserved stock must be exactly 1");
    }

    /**
     * TEST 2: Stock = 10, 10 concurrent requests for quantity 1.
     * Expected: All 10 succeed. Final available stock = 0.
     */
    @Test
    void test2_tenConcurrentReservationsOnStockTen() throws Exception {
        Long productId = 202L;
        initStock(productId, 10);

        int concurrency = 10;
        ExecutorService executor = Executors.newFixedThreadPool(concurrency);
        CountDownLatch readyLatch = new CountDownLatch(concurrency);
        CountDownLatch startLatch = new CountDownLatch(1);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger failureCount = new AtomicInteger(0);

        for (int i = 0; i < concurrency; i++) {
            final Long orderId = 7000L + i;
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    StockReservationRequestDto req = new StockReservationRequestDto();
                    req.setProductId(productId);
                    req.setOrderId(orderId);
                    req.setQuantity(1);

                    inventoryService.reserveStock(req);
                    successCount.incrementAndGet();
                } catch (Exception e) {
                    failureCount.incrementAndGet();
                }
            });
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();

        executor.shutdown();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));

        assertEquals(10, successCount.get(), "All 10 concurrent reservations should succeed");
        assertEquals(0, failureCount.get(), "0 reservations should fail");

        InventoryItem item = inventoryService.getByProductId(productId).orElseThrow();
        assertEquals(0, item.getAvailableStock(), "Final available stock must be 0");
        assertEquals(10, item.getReservedStock(), "Final reserved stock must be 10");
    }

    /**
     * TEST 3: Stock = 10, 11 concurrent requests for quantity 1.
     * Expected: Exactly 10 succeed. Exactly 1 fails. Final available stock = 0.
     */
    @Test
    void test3_elevenConcurrentReservationsOnStockTen() throws Exception {
        Long productId = 203L;
        initStock(productId, 10);

        int concurrency = 11;
        ExecutorService executor = Executors.newFixedThreadPool(concurrency);
        CountDownLatch readyLatch = new CountDownLatch(concurrency);
        CountDownLatch startLatch = new CountDownLatch(1);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger failureCount = new AtomicInteger(0);

        for (int i = 0; i < concurrency; i++) {
            final Long orderId = 8000L + i;
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    StockReservationRequestDto req = new StockReservationRequestDto();
                    req.setProductId(productId);
                    req.setOrderId(orderId);
                    req.setQuantity(1);

                    inventoryService.reserveStock(req);
                    successCount.incrementAndGet();
                } catch (Exception e) {
                    failureCount.incrementAndGet();
                }
            });
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();

        executor.shutdown();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));

        assertEquals(10, successCount.get(), "Exactly 10 reservations should succeed");
        assertEquals(1, failureCount.get(), "Exactly 1 reservation should fail with insufficient stock");

        InventoryItem item = inventoryService.getByProductId(productId).orElseThrow();
        assertEquals(0, item.getAvailableStock(), "Final available stock must be 0");
        assertEquals(10, item.getReservedStock(), "Final reserved stock must be 10");
    }

    /**
     * TEST 4: Duplicate reservation for the same order.
     * Expected: Only one reservation is created, stock is deducted only once.
     */
    @Test
    void test4_duplicateReservationForSameOrderIsIdempotent() {
        Long productId = 204L;
        Long orderId = 9001L;
        initStock(productId, 5);

        StockReservationRequestDto req = new StockReservationRequestDto();
        req.setProductId(productId);
        req.setOrderId(orderId);
        req.setQuantity(2);

        StockReservation res1 = inventoryService.reserveStock(req);
        assertNotNull(res1.getId());
        assertEquals(ReservationStatus.RESERVED, res1.getStatus());

        // Send exact duplicate request
        StockReservation res2 = inventoryService.reserveStock(req);
        assertEquals(res1.getId(), res2.getId(), "Duplicate reservation request must return identical reservation ID");

        InventoryItem item = inventoryService.getByProductId(productId).orElseThrow();
        assertEquals(3, item.getAvailableStock(), "Stock should only have been deducted once (5 - 2 = 3)");
        assertEquals(2, item.getReservedStock(), "Reserved stock should be 2");
    }

    /**
     * TEST 5: Release the same reservation twice.
     * Expected: Stock is restored only once.
     */
    @Test
    void test5_releaseSameReservationTwiceRestoresStockOnlyOnce() {
        Long productId = 205L;
        Long orderId = 9002L;
        initStock(productId, 5);

        StockReservationRequestDto req = new StockReservationRequestDto();
        req.setProductId(productId);
        req.setOrderId(orderId);
        req.setQuantity(2);

        StockReservation res = inventoryService.reserveStock(req);

        // First release
        var optReleased1 = inventoryService.releaseReservation(res.getId());
        assertTrue(optReleased1.isPresent());
        assertEquals(ReservationStatus.RELEASED, optReleased1.get().getStatus());

        InventoryItem itemAfterFirst = inventoryService.getByProductId(productId).orElseThrow();
        assertEquals(5, itemAfterFirst.getAvailableStock(), "Stock restored back to 5");
        assertEquals(0, itemAfterFirst.getReservedStock());

        // Second release (duplicate)
        var optReleased2 = inventoryService.releaseReservation(res.getId());
        assertTrue(optReleased2.isPresent());
        assertEquals(ReservationStatus.RELEASED, optReleased2.get().getStatus());

        InventoryItem itemAfterSecond = inventoryService.getByProductId(productId).orElseThrow();
        assertEquals(5, itemAfterSecond.getAvailableStock(), "Stock must not be restored twice; remains 5");
        assertEquals(0, itemAfterSecond.getReservedStock());
    }

    /**
     * TEST 6: Commit the same reservation twice.
     * Expected: Stock is not deducted twice.
     */
    @Test
    void test6_commitSameReservationTwiceIsIdempotent() {
        Long productId = 206L;
        Long orderId = 9003L;
        initStock(productId, 5);

        StockReservationRequestDto req = new StockReservationRequestDto();
        req.setProductId(productId);
        req.setOrderId(orderId);
        req.setQuantity(2);

        StockReservation res = inventoryService.reserveStock(req);

        // First commit
        var optCommit1 = inventoryService.commitReservation(res.getId());
        assertTrue(optCommit1.isPresent());
        assertEquals(ReservationStatus.COMMITTED, optCommit1.get().getStatus());

        InventoryItem itemAfterFirst = inventoryService.getByProductId(productId).orElseThrow();
        assertEquals(3, itemAfterFirst.getAvailableStock());
        assertEquals(0, itemAfterFirst.getReservedStock(), "Reserved stock moved to committed");

        // Second commit (duplicate)
        var optCommit2 = inventoryService.commitReservation(res.getId());
        assertTrue(optCommit2.isPresent());
        assertEquals(ReservationStatus.COMMITTED, optCommit2.get().getStatus());

        InventoryItem itemAfterSecond = inventoryService.getByProductId(productId).orElseThrow();
        assertEquals(3, itemAfterSecond.getAvailableStock(), "Available stock must remain 3 and not deducted again");
        assertEquals(0, itemAfterSecond.getReservedStock());
    }

    /**
     * TEST 7: Expired reservation.
     * Expected: Reservation becomes EXPIRED and stock is returned exactly once.
     */
    @Test
    void test7_expiredReservationReturnsStockExactlyOnce() {
        Long productId = 207L;
        Long orderId = 9004L;
        initStock(productId, 5);

        // Manually save a reservation that expired 10 minutes ago
        StockReservation expiredRes = new StockReservation(
                orderId, productId, 2, LocalDateTime.now().minusMinutes(10));
        expiredRes = stockReservationRepository.save(expiredRes);

        // Simulate that 2 units were reserved
        InventoryItem item = inventoryService.getByProductId(productId).orElseThrow();
        item.setAvailableStock(3);
        item.setReservedStock(2);
        inventoryItemRepository.save(item);

        // Run cleanup
        int cleaned = inventoryService.cleanupExpiredReservations();
        assertTrue(cleaned >= 1, "Expired reservation should be cleaned up");

        StockReservation afterCleanup = stockReservationRepository.findById(expiredRes.getId()).orElseThrow();
        assertEquals(ReservationStatus.EXPIRED, afterCleanup.getStatus());

        InventoryItem itemAfterCleanup = inventoryService.getByProductId(productId).orElseThrow();
        assertEquals(5, itemAfterCleanup.getAvailableStock(), "Stock should be restored from 3 to 5");
        assertEquals(0, itemAfterCleanup.getReservedStock());

        // Run cleanup second time
        int secondCleaned = inventoryService.cleanupExpiredReservations();
        assertEquals(0, secondCleaned, "Second cleanup should find no expired reservations");

        InventoryItem itemAfterSecond = inventoryService.getByProductId(productId).orElseThrow();
        assertEquals(5, itemAfterSecond.getAvailableStock(), "Stock remains 5");
    }

    /**
     * TEST 8: Attempt to commit an expired/released reservation.
     * Expected: Operation is rejected safely.
     */
    @Test
    void test8_attemptToCommitExpiredOrReleasedReservationFails() {
        Long productId = 208L;
        Long orderId = 9005L;
        initStock(productId, 5);

        StockReservationRequestDto req = new StockReservationRequestDto();
        req.setProductId(productId);
        req.setOrderId(orderId);
        req.setQuantity(2);

        StockReservation res = inventoryService.reserveStock(req);
        inventoryService.releaseReservation(res.getId());

        // Attempt to commit released reservation
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> {
            inventoryService.commitReservation(res.getId());
        });
        assertTrue(ex.getMessage().contains("Cannot commit reservation"));
    }

    /**
     * TEST 9 (Phase 3 Step 2 Verification):
     * Request A: Order ID = 9006, Product ID = 209, Quantity = 1
     * Request B: Order ID = 9006, Product ID = 209, Quantity = 1
     * Both requests arrive simultaneously.
     * Expected:
     * - Exactly ONE active reservation is created.
     * - Both threads obtain the same reservation ID.
     * - Stock is deducted exactly ONCE (available = 4, reserved = 1).
     */
    @Test
    void test9_concurrentDuplicateReservationsForSameOrderCreateOnlyOne() throws Exception {
        Long productId = 209L;
        Long orderId = 9006L;
        initStock(productId, 5);

        int concurrency = 2;
        ExecutorService executor = Executors.newFixedThreadPool(concurrency);
        CountDownLatch readyLatch = new CountDownLatch(concurrency);
        CountDownLatch startLatch = new CountDownLatch(1);

        List<Long> reservationIds = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger failureCount = new AtomicInteger(0);

        for (int i = 0; i < concurrency; i++) {
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    StockReservationRequestDto req = new StockReservationRequestDto();
                    req.setProductId(productId);
                    req.setOrderId(orderId);
                    req.setQuantity(1);

                    StockReservation res = inventoryService.reserveStock(req);
                    reservationIds.add(res.getId());
                } catch (Exception e) {
                    failureCount.incrementAndGet();
                }
            });
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown(); // Release both threads simultaneously

        executor.shutdown();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));

        assertEquals(0, failureCount.get(), "Neither request should fail; both should successfully resolve");
        assertEquals(2, reservationIds.size(), "Both threads should return a reservation");
        assertEquals(reservationIds.get(0), reservationIds.get(1),
                "Concurrent duplicate requests must return the identical reservation ID");

        InventoryItem item = inventoryService.getByProductId(productId).orElseThrow();
        assertEquals(4, item.getAvailableStock(), "Stock must be deducted exactly once (5 - 1 = 4)");
        assertEquals(1, item.getReservedStock(), "Reserved stock must be exactly 1");

        List<StockReservation> reservations = stockReservationRepository.findByOrderIdAndProductId(orderId, productId);
        assertEquals(1, reservations.size(), "Only one active reservation row must exist in the database");
    }
}

