package com.craftora.product;

import com.craftora.product.model.Product;
import com.craftora.product.repository.ProductRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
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

    @Test
    void testProductQuerying() {
        List<Product> products = productRepository.findAll();
        assertNotNull(products, "Product list should not be null.");
        assertTrue(products.size() >= 16, "All seeded and existing products should query successfully.");
    }

    @Test
    void testCuratedProductSlugAndIdConsistency() {
        var lamp = productRepository.findBySlug("geometric-voronoi-table-lamp");
        assertTrue(lamp.isPresent(), "Geometric Voronoi Table Lamp must exist in database");
        assertEquals(17L, lamp.get().getId());
        assertEquals("Home Décor", lamp.get().getCategory());
        assertTrue(lamp.get().getPrice().compareTo(BigDecimal.ZERO) > 0);

        var astronaut = productRepository.findBySlug("astronaut-desk-sculpture");
        assertTrue(astronaut.isPresent(), "Astronaut Desk Sculpture must exist in database");
        assertEquals(15L, astronaut.get().getId());

        var byId = productRepository.findById(17L);
        assertTrue(byId.isPresent());
        assertEquals("geometric-voronoi-table-lamp", byId.get().getSlug());
    }
}
