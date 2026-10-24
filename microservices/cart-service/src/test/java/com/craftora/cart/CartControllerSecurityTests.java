package com.craftora.cart;

import com.craftora.cart.controller.CartController;
import com.craftora.cart.model.CustomerCartItem;
import com.craftora.cart.repository.CustomerCartItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
class CartControllerSecurityTests {

    @Autowired
    private CartController cartController;

    @Autowired
    private CustomerCartItemRepository cartRepository;

    @BeforeEach
    void setUp() {
        cartRepository.deleteAllByCustomerId(101L);
        cartRepository.deleteAllByCustomerId(102L);
    }

    @Test
    void testUnauthenticatedGetCartThrowsUnauthorized() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            cartController.getCart(null);
        });
        assertEquals(401, ex.getStatusCode().value());
    }

    @Test
    void testUnauthenticatedSaveCartThrowsUnauthorized() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            cartController.saveCart(null, List.of());
        });
        assertEquals(401, ex.getStatusCode().value());
    }

    @Test
    void testCustomerACannotSeeCustomerBCart() {
        // Seed cart for Customer B (102)
        CustomerCartItem bItem = new CustomerCartItem(102L, 1L, 2, "Blue");
        cartRepository.save(bItem);

        // Customer A (101) retrieves cart
        var aCart = cartController.getCart(101L);
        assertTrue(aCart.isEmpty(), "Customer A must have an empty cart and not see Customer B's item");

        // Verify Customer B has items in repository
        List<CustomerCartItem> bItems = cartRepository.findAllByCustomerId(102L);
        assertEquals(1, bItems.size());
        assertEquals(2, bItems.get(0).getQuantity());
    }

    @Test
    void testSaveCartRejectsNullProductId() {
        var invalidLine = new CartController.CartLineRequest(null, 1, "Default");
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            cartController.saveCart(101L, List.of(invalidLine));
        });
        assertEquals(400, ex.getStatusCode().value());
        assertTrue(ex.getReason().contains("Product ID"));
    }

    @Test
    void testSaveCartRejectsZeroOrNegativeProductId() {
        var zeroLine = new CartController.CartLineRequest(0L, 1, "Default");
        ResponseStatusException exZero = assertThrows(ResponseStatusException.class, () -> {
            cartController.saveCart(101L, List.of(zeroLine));
        });
        assertEquals(400, exZero.getStatusCode().value());

        var negativeLine = new CartController.CartLineRequest(-5L, 1, "Default");
        ResponseStatusException exNeg = assertThrows(ResponseStatusException.class, () -> {
            cartController.saveCart(101L, List.of(negativeLine));
        });
        assertEquals(400, exNeg.getStatusCode().value());
    }

    @Test
    void testSaveCartPersistsValidPositiveProductId() {
        var validLine = new CartController.CartLineRequest(15L, 2, "Default");
        var response = cartController.saveCart(101L, List.of(validLine));
        assertNotNull(response);
        assertEquals(1, response.size());

        List<CustomerCartItem> items = cartRepository.findAllByCustomerId(101L);
        assertEquals(1, items.size());
        assertEquals(15L, items.get(0).getProductId());
        assertEquals(2, items.get(0).getQuantity());
    }
}
