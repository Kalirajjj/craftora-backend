package com.craftora.product;

import com.craftora.product.migration.CloudinaryMigrationRunner;
import com.craftora.product.model.Product;
import com.craftora.product.model.ProductImage;
import com.craftora.product.repository.ProductRepository;
import com.craftora.product.service.CloudinaryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationContext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CloudinaryMigrationRunnerTests {

    @Mock
    private ProductRepository productRepository;

    @Mock
    private CloudinaryService cloudinaryService;

    @Mock
    private ApplicationContext applicationContext;

    @TempDir
    Path tempFrontendDir;

    @TempDir
    Path tempUploadsDir;

    private CloudinaryMigrationRunner migrationRunner;

    @BeforeEach
    void setUp() {
        migrationRunner = new CloudinaryMigrationRunner(productRepository, cloudinaryService, applicationContext);
    }

    @Test
    void testSkipProductAlreadyOnCloudinary() throws IOException {
        Product p = new Product();
        p.setId(1L);
        p.setName("Already Migrated Product");
        p.setImageUrl("https://res.cloudinary.com/craftora/image/upload/v1/craftora/products/seed-astronaut.svg");
        p.setImagePublicId("craftora/products/seed-astronaut");

        boolean changed = migrationRunner.migrateSingleProduct(p, tempFrontendDir, tempUploadsDir);
        assertFalse(changed, "Product already on Cloudinary should not be re-migrated");
        verifyNoInteractions(cloudinaryService);
    }

    @Test
    void testMigrateSvgProductSuccessfully() throws Exception {
        // Create sample SVG file in temp frontend dir
        Path svgFile = tempFrontendDir.resolve("astronaut.svg");
        Files.writeString(svgFile, "<svg><circle cx='10' cy='10' r='5'/></svg>");

        when(cloudinaryService.uploadBytes(any(byte[].class), eq("svg"), eq("craftora/products"), eq("craftora/products/seed-astronaut-sculpture")))
                .thenReturn(new CloudinaryService.CloudinaryUploadResult(
                        "craftora/products/seed-astronaut-sculpture",
                        "https://res.cloudinary.com/craftora/image/upload/v1234/craftora/products/seed-astronaut-sculpture.svg",
                        "http://res.cloudinary.com/craftora/image/upload/v1234/craftora/products/seed-astronaut-sculpture.svg",
                        "svg",
                        128L
                ));

        Product p = new Product();
        p.setId(2L);
        p.setName("Astronaut Sculpture");
        p.setSlug("astronaut-sculpture");
        p.setImageUrl("/images/products/astronaut.svg");
        p.setImages(new ArrayList<>());

        boolean changed = migrationRunner.migrateSingleProduct(p, tempFrontendDir, tempUploadsDir);
        assertTrue(changed);
        assertEquals("https://res.cloudinary.com/craftora/image/upload/v1234/craftora/products/seed-astronaut-sculpture.svg", p.getImageUrl());
        assertEquals("craftora/products/seed-astronaut-sculpture", p.getImagePublicId());
    }

    @Test
    void testMissingFileDoesNotCorruptDatabaseUrl() throws IOException {
        Product p = new Product();
        p.setId(3L);
        p.setName("Missing Item");
        p.setImageUrl("/images/products/non-existent.svg");

        boolean changed = migrationRunner.migrateSingleProduct(p, tempFrontendDir, tempUploadsDir);
        assertFalse(changed, "Missing files should not modify the entity");
        assertEquals("/images/products/non-existent.svg", p.getImageUrl());
    }
}
