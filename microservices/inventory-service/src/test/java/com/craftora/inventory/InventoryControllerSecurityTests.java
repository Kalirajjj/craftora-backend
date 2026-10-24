package com.craftora.inventory;

import com.craftora.inventory.controller.InventoryController;
import com.craftora.inventory.model.InventoryItem;
import com.craftora.inventory.model.StockUpdateDto;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
class InventoryControllerSecurityTests {

    @Autowired
    private InventoryController inventoryController;

    @Test
    void testNonAdminCannotUpdateStock() {
        StockUpdateDto dto = new StockUpdateDto();
        dto.setProductId(1L);
        dto.setAvailableStock(50);
        ResponseEntity<?> res = inventoryController.updateStock("ROLE_CUSTOMER", dto);
        assertEquals(HttpStatus.FORBIDDEN, res.getStatusCode());
    }

    @Test
    void testUnauthenticatedCannotUpdateStock() {
        StockUpdateDto dto = new StockUpdateDto();
        dto.setProductId(1L);
        dto.setAvailableStock(50);
        ResponseEntity<?> res = inventoryController.updateStock(null, dto);
        assertEquals(HttpStatus.FORBIDDEN, res.getStatusCode());
    }

    @Test
    void testAdminCanUpdateStock() {
        StockUpdateDto dto = new StockUpdateDto();
        dto.setProductId(1L);
        dto.setAvailableStock(50);
        ResponseEntity<?> res = inventoryController.updateStock("ROLE_ADMIN", dto);
        assertEquals(HttpStatus.OK, res.getStatusCode());
        InventoryItem item = (InventoryItem) res.getBody();
        assertNotNull(item);
        assertEquals(50, item.getAvailableStock());
    }
}
