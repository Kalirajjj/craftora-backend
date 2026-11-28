package com.craftora.product;

import com.craftora.product.model.Product;
import com.craftora.product.repository.ProductRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * These tests create the products they need and roll them back afterwards (@Transactional),
 * so they pass on any database: empty, freshly seeded, or one with real catalogue data.
 */
@SpringBootTest
@Transactional
class ProductServiceApplicationTests {

    @Autowired
    private ProductRepository productRepository;

    @Test
    void contextLoads() {
        assertNotNull(productRepository, "ProductRepository should be injected into application context.");
    }

    @Test
    void testProductSlugGeneration() {
        String slug = Product.generateSlug("Artisan 3D Dragon Statue");
        assertEquals("artisan-3d-dragon-statue", slug);
    }

    /** Saves a product with a unique name so it never clashes with products already in the database. */
    private Product saveProduct(String baseName, String category, String price) {
        Product p = new Product();
        p.setName(baseName + " " + UUID.randomUUID().toString().substring(0, 8));
        p.setCategory(category);
        p.setPrice(new BigDecimal(price));
        return productRepository.saveAndFlush(p);
    }

    @Test
    void testProductQuerying() {
        Product first = saveProduct("Test Planter", "Home Décor", "499");
        Product second = saveProduct("Test Keychain", "Keychains", "149");

        List<Product> products = productRepository.findAll();
        assertNotNull(products, "Product list should not be null.");
        assertTrue(products.stream().anyMatch(p -> p.getId().equals(first.getId())), "Saved products should be returned.");
        assertTrue(products.stream().anyMatch(p -> p.getId().equals(second.getId())), "Saved products should be returned.");
    }

    @Test
    void testProductSlugAndIdConsistency() {
        Product lamp = saveProduct("Geometric Voronoi Table Lamp", "Home Décor", "1850");

        var bySlug = productRepository.findBySlug(lamp.getSlug());
        assertTrue(bySlug.isPresent(), "A saved product must be found by its slug");
        assertEquals(lamp.getId(), bySlug.get().getId());
        assertEquals("Home Décor", bySlug.get().getCategory());
        assertTrue(bySlug.get().getPrice().compareTo(BigDecimal.ZERO) > 0);
        assertTrue(lamp.getSlug().startsWith("geometric-voronoi-table-lamp-"), "Slug is generated from the name");

        var byId = productRepository.findById(lamp.getId());
        assertTrue(byId.isPresent());
        assertEquals(lamp.getSlug(), byId.get().getSlug());
    }
}
