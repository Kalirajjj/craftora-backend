package com.craftora.product;

import com.craftora.product.service.CloudinaryService;
import com.craftora.product.service.ProductImageStorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProductImageStorageServiceTests {

    @Mock
    private CloudinaryService cloudinaryService;

    @TempDir
    Path tempUploadDir;

    private ProductImageStorageService storageServiceWithCloudinary;
    private ProductImageStorageService storageServiceFallback;

    @BeforeEach
    void setUp() {
        storageServiceWithCloudinary = new ProductImageStorageService(tempUploadDir.toString(), cloudinaryService);
        storageServiceFallback = new ProductImageStorageService(tempUploadDir.toString(), null);
    }

    @Test
    void testStoreImageWhenCloudinaryActive() throws Exception {
        when(cloudinaryService.isAvailable()).thenReturn(true);
        when(cloudinaryService.upload(any())).thenReturn(new CloudinaryService.CloudinaryUploadResult(
                "craftora/products/sample-xyz",
                "https://res.cloudinary.com/demo/image/upload/v1/craftora/products/sample-xyz.png",
                "http://res.cloudinary.com/demo/image/upload/v1/craftora/products/sample-xyz.png",
                "png",
                512L
        ));

        MockMultipartFile file = new MockMultipartFile("image", "avatar.png", "image/png", new byte[]{1, 2, 3});
        ProductImageStorageService.StoredImage stored = storageServiceWithCloudinary.storeImage(file);

        assertNotNull(stored);
        assertEquals("craftora/products/sample-xyz", stored.publicId());
        assertEquals("https://res.cloudinary.com/demo/image/upload/v1/craftora/products/sample-xyz.png", stored.imageUrl());
        verify(cloudinaryService).upload(file);
    }

    @Test
    void testStoreImageFallbackToLocalWhenCloudinaryInactive() throws Exception {
        MockMultipartFile file = new MockMultipartFile("image", "avatar.png", "image/png", new byte[]{1, 2, 3});
        ProductImageStorageService.StoredImage stored = storageServiceFallback.storeImage(file);

        assertNotNull(stored);
        assertNull(stored.publicId());
        assertTrue(stored.imageUrl().startsWith("/uploads/"));
        assertTrue(stored.imageUrl().endsWith(".png"));
    }

    @Test
    void testPublicIdExtractionFromCloudinaryUrl() {
        String url1 = "https://res.cloudinary.com/craftora/image/upload/v1729000000/craftora/products/seed-astronaut.svg";
        assertEquals("craftora/products/seed-astronaut", ProductImageStorageService.extractPublicIdFromUrl(url1));

        String url2 = "https://res.cloudinary.com/craftora/image/upload/craftora/products/cyber-samurai.webp";
        assertEquals("craftora/products/cyber-samurai", ProductImageStorageService.extractPublicIdFromUrl(url2));

        String localUrl = "/uploads/27347a9b-e822-44d1-ae47-b7b503262dc3.png";
        assertNull(ProductImageStorageService.extractPublicIdFromUrl(localUrl));

        String svgUrl = "/images/products/astronaut.svg";
        assertNull(ProductImageStorageService.extractPublicIdFromUrl(svgUrl));
    }

    @Test
    void testDeleteByPublicIdCallsCloudinary() throws Exception {
        when(cloudinaryService.isAvailable()).thenReturn(true);

        storageServiceWithCloudinary.delete("https://res.cloudinary.com/demo/image/upload/sample.jpg", "craftora/products/sample");

        verify(cloudinaryService).delete("craftora/products/sample");
    }

    @Test
    void testDeleteByCloudinaryUrlExtractsPublicId() throws Exception {
        when(cloudinaryService.isAvailable()).thenReturn(true);

        storageServiceWithCloudinary.delete("https://res.cloudinary.com/craftora/image/upload/v1234/craftora/products/my-item.png");

        verify(cloudinaryService).delete("craftora/products/my-item");
    }
}
