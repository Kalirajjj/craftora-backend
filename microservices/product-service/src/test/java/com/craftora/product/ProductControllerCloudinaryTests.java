package com.craftora.product;

import com.craftora.product.controller.ProductController;
import com.craftora.product.model.Product;
import com.craftora.product.model.ProductImage;
import com.craftora.product.repository.ProductRepository;
import com.craftora.product.service.ProductImageStorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProductControllerCloudinaryTests {

    @Mock
    private ProductRepository productRepository;

    @Mock
    private ProductImageStorageService imageStorageService;

    private ProductController productController;

    @BeforeEach
    void setUp() {
        productController = new ProductController(productRepository, imageStorageService);
    }

    @Test
    void testCreateProductPersistsCloudinaryUrlAndPublicId() throws Exception {
        when(imageStorageService.storeImage(any(MultipartFile.class))).thenReturn(
                new ProductImageStorageService.StoredImage(
                        "https://res.cloudinary.com/craftora/image/upload/v1/craftora/products/test-desk-sculpture.png",
                        "craftora/products/test-desk-sculpture"
                )
        );

        when(productRepository.save(any(Product.class))).thenAnswer(invocation -> {
            Product p = invocation.getArgument(0);
            p.setId(999L);
            return p;
        });

        Product input = new Product();
        input.setName("Test Desk Sculpture");
        input.setCategory("Desk Accessories");
        input.setPrice(new BigDecimal("1299.00"));

        MockMultipartFile image = new MockMultipartFile("images", "sculpture.png", "image/png", new byte[]{1, 2, 3});
        ResponseEntity<Product> response = productController.createProduct("ROLE_ADMIN", input, List.of(image));

        assertEquals(201, response.getStatusCode().value());
        Product created = response.getBody();
        assertNotNull(created);
        assertEquals("https://res.cloudinary.com/craftora/image/upload/v1/craftora/products/test-desk-sculpture.png", created.getImageUrl());
        assertEquals("craftora/products/test-desk-sculpture", created.getImagePublicId());
        assertEquals(1, created.getImages().size());
        assertEquals("craftora/products/test-desk-sculpture", created.getImages().get(0).getPublicId());
    }

    @Test
    void testUpdateProductReplacesCloudinaryGallery() throws Exception {
        Product existing = new Product();
        existing.setId(42L);
        existing.setName("Existing Lamp");
        existing.setCategory("Home Décor");
        existing.setPrice(new BigDecimal("1850.00"));
        existing.setImageUrl("https://res.cloudinary.com/craftora/image/upload/old-lamp.png");
        existing.setImagePublicId("craftora/products/old-lamp");

        ProductImage oldImage = new ProductImage(existing, "https://res.cloudinary.com/craftora/image/upload/old-lamp.png", "craftora/products/old-lamp", 0);
        existing.setImages(new ArrayList<>(List.of(oldImage)));

        when(productRepository.findById(42L)).thenReturn(Optional.of(existing));
        when(productRepository.save(any(Product.class))).thenAnswer(inv -> inv.getArgument(0));

        when(imageStorageService.storeImage(any(MultipartFile.class))).thenReturn(
                new ProductImageStorageService.StoredImage(
                        "https://res.cloudinary.com/craftora/image/upload/v2/new-lamp.png",
                        "craftora/products/new-lamp"
                )
        );

        Product updateRequest = new Product();
        updateRequest.setName("Updated Voronoi Lamp");
        updateRequest.setCategory("Home Décor");
        updateRequest.setPrice(new BigDecimal("1950.00"));

        MockMultipartFile newImage = new MockMultipartFile("images", "new-lamp.png", "image/png", new byte[]{4, 5, 6});
        ResponseEntity<Product> response = productController.updateProduct(42L, "ROLE_ADMIN", updateRequest, List.of(newImage));

        assertEquals(200, response.getStatusCode().value());
        Product updated = response.getBody();
        assertNotNull(updated);
        assertEquals("https://res.cloudinary.com/craftora/image/upload/v2/new-lamp.png", updated.getImageUrl());
        assertEquals("craftora/products/new-lamp", updated.getImagePublicId());

        // Verify old images were deleted
        verify(imageStorageService).delete(eq("https://res.cloudinary.com/craftora/image/upload/old-lamp.png"), eq("craftora/products/old-lamp"));
    }

    @Test
    void testDeleteProductDeletesAllImagesByPublicId() throws Exception {
        Product product = new Product();
        product.setId(10L);
        product.setName("Artisan Dragon");
        product.setImageUrl("https://res.cloudinary.com/craftora/image/upload/cover.png");
        product.setImagePublicId("craftora/products/cover");

        ProductImage gallery1 = new ProductImage(product, "https://res.cloudinary.com/craftora/image/upload/gallery1.png", "craftora/products/gallery1", 0);
        product.setImages(List.of(gallery1));

        when(productRepository.findById(10L)).thenReturn(Optional.of(product));

        ResponseEntity<Void> response = productController.deleteProduct(10L, "ROLE_ADMIN");
        assertEquals(204, response.getStatusCode().value());

        verify(imageStorageService).delete("https://res.cloudinary.com/craftora/image/upload/gallery1.png", "craftora/products/gallery1");
        verify(imageStorageService).delete("https://res.cloudinary.com/craftora/image/upload/cover.png", "craftora/products/cover");
        verify(productRepository).delete(product);
    }

    @Test
    void testNonAdminCannotPerformUploadOperations() {
        Product p = new Product();
        p.setName("Unauthorized");
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            productController.createProduct("ROLE_CUSTOMER", p, List.of());
        });
        assertEquals(403, ex.getStatusCode().value());
    }
}
