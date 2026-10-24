package com.craftora.cart;

import com.craftora.cart.model.CustomerCartItem;
import com.craftora.cart.repository.CustomerCartItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
class CartServiceApplicationTests {

    @Autowired
    private CustomerCartItemRepository cartRepository;

    @BeforeEach
    void setUp() {
        cartRepository.deleteAllByCustomerId(999L);
    }

    @Test
    void contextLoads() {
        assertNotNull(cartRepository, "Cart repository should be loaded.");
    }

    @Test
    void testCartItemSaveAndQuery() {
        CustomerCartItem item = new CustomerCartItem(999L, 1L, 3, "Red");
        CustomerCartItem saved = cartRepository.save(item);
        assertNotNull(saved.getId());

        List<CustomerCartItem> found = cartRepository.findAllByCustomerId(999L);
        assertFalse(found.isEmpty());
        assertEquals(3, found.get(0).getQuantity());
        assertEquals("Red", found.get(0).getSelectedColor());

        cartRepository.deleteAllByCustomerId(999L);
        assertTrue(cartRepository.findAllByCustomerId(999L).isEmpty());
    }
}
