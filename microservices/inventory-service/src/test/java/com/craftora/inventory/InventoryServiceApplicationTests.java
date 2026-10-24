package com.craftora.inventory;

import com.craftora.inventory.model.InventoryItem;
import com.craftora.inventory.model.ReservationStatus;
import com.craftora.inventory.model.StockReservation;
import com.craftora.inventory.model.StockReservationRequestDto;
import com.craftora.inventory.model.StockUpdateDto;
import com.craftora.inventory.service.InventoryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class InventoryServiceApplicationTests {

    @Autowired
    private InventoryService inventoryService;

    @Autowired
    private com.craftora.inventory.repository.StockReservationRepository stockReservationRepository;

    @Autowired
    private com.craftora.inventory.repository.InventoryItemRepository inventoryItemRepository;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        var existing = stockReservationRepository.findByOrderId(5001L);
        stockReservationRepository.deleteAll(existing);
        inventoryItemRepository.findByProductId(101L).ifPresent(item -> {
            item.setReservedStock(0);
            inventoryItemRepository.save(item);
        });
    }

    @Test
    void contextLoads() {
        assertNotNull(inventoryService);
    }

    @Test
    void testStockManagementAndReservationLifecycle() {
        Long testProductId = 101L;
        Long testOrderId = 5001L;

        // 1. Initialize stock
        StockUpdateDto updateDto = new StockUpdateDto();
        updateDto.setProductId(testProductId);
        updateDto.setAvailableStock(20);
        updateDto.setReorderThreshold(5);

        InventoryItem item = inventoryService.setStock(updateDto);
        assertNotNull(item.getId());
        assertEquals(20, item.getAvailableStock());

        // 2. Reserve stock
        StockReservationRequestDto resDto = new StockReservationRequestDto();
        resDto.setOrderId(testOrderId);
        resDto.setProductId(testProductId);
        resDto.setQuantity(3);

        StockReservation reservation = inventoryService.reserveStock(resDto);
        assertNotNull(reservation.getId());
        assertEquals(ReservationStatus.RESERVED, reservation.getStatus());

        // Verify available stock decreased and reserved increased
        InventoryItem afterReserve = inventoryService.getByProductId(testProductId).orElseThrow();
        assertEquals(17, afterReserve.getAvailableStock());
        assertEquals(3, afterReserve.getReservedStock());

        // 3. Confirm reservation
        boolean confirmed = inventoryService.confirmReservationsForOrder(testOrderId);
        assertTrue(confirmed);

        InventoryItem afterConfirm = inventoryService.getByProductId(testProductId).orElseThrow();
        assertEquals(17, afterConfirm.getAvailableStock());
        assertEquals(0, afterConfirm.getReservedStock());
    }
}
