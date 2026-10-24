package com.craftora.product;

import com.craftora.product.controller.ProductController;
import com.craftora.product.model.Product;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Transactional
class ProductControllerSecurityTests {

    @Autowired
    private ProductController productController;

    @Test
    void testPublicCanBrowseProducts() {
        List<Product> products = productController.getAllProducts();
        assertNotNull(products);
    }

    @Test
    void testNonAdminCannotCreateProduct() {
        Product p = new Product();
        p.setName("Test Product");
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            productController.createProduct("ROLE_CUSTOMER", p, null);
        });
        assertEquals(403, ex.getStatusCode().value());
    }

    @Test
    void testUnauthenticatedCannotCreateProduct() {
        Product p = new Product();
        p.setName("Test Product");
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            productController.createProduct(null, p, null);
        });
        assertEquals(403, ex.getStatusCode().value());
    }

    @Test
    void testNonAdminCannotUpdateProduct() {
        Product p = new Product();
        p.setName("Updated Product");
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            productController.updateProduct(1L, "ROLE_CUSTOMER", p, null);
        });
        assertEquals(403, ex.getStatusCode().value());
    }

    @Test
    void testNonAdminCannotDeleteProduct() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            productController.deleteProduct(1L, "ROLE_CUSTOMER");
        });
        assertEquals(403, ex.getStatusCode().value());
    }
}
