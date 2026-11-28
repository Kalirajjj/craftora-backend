package com.craftora.product;

import com.cloudinary.Cloudinary;
import com.cloudinary.Uploader;
import com.craftora.product.service.CloudinaryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CloudinaryServiceTests {

    @Mock
    private Cloudinary cloudinary;

    @Mock
    private Uploader uploader;

    private CloudinaryService cloudinaryService;

    // Standard valid magic bytes
    private static final byte[] VALID_PNG = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};
    private static final byte[] VALID_JPG = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F'};

    @BeforeEach
    void setUp() {
        cloudinaryService = new CloudinaryService(cloudinary, "craftora/products");
    }

    @Test
    void testUploadSuccess() throws Exception {
        when(cloudinary.uploader()).thenReturn(uploader);
        when(uploader.upload(any(byte[].class), anyMap())).thenReturn(Map.of(
                "public_id", "craftora/products/test-123",
                "secure_url", "https://res.cloudinary.com/demo/image/upload/v1/craftora/products/test-123.png",
                "url", "http://res.cloudinary.com/demo/image/upload/v1/craftora/products/test-123.png",
                "format", "png",
                "bytes", 1024L
        ));

        MockMultipartFile file = new MockMultipartFile("file", "sample.png", "image/png", VALID_PNG);
        CloudinaryService.CloudinaryUploadResult result = cloudinaryService.upload(file);

        assertNotNull(result);
        assertEquals("craftora/products/test-123", result.publicId());
        assertEquals("https://res.cloudinary.com/demo/image/upload/v1/craftora/products/test-123.png", result.secureUrl());
        assertEquals("png", result.format());
        assertEquals(1024L, result.bytes());
    }

    @Test
    void testInvalidFileTypeThrowsBadRequest() {
        byte[] fakeText = "This is not an image".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile file = new MockMultipartFile("file", "fake.png", "image/png", fakeText);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            cloudinaryService.upload(file);
        });

        assertEquals(400, ex.getStatusCode().value());
        assertTrue(ex.getReason().contains("File content is not a supported image format"));
    }

    @Test
    void testOversizedFileThrowsPayloadTooLarge() {
        byte[] largeBytes = new byte[6 * 1024 * 1024]; // 6 MB
        System.arraycopy(VALID_PNG, 0, largeBytes, 0, VALID_PNG.length);
        MockMultipartFile file = new MockMultipartFile("file", "huge.png", "image/png", largeBytes);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            cloudinaryService.upload(file);
        });

        assertEquals(413, ex.getStatusCode().value());
        assertTrue(ex.getReason().contains("5 MB or smaller"));
    }

    @Test
    void testCloudinaryApiFailureThrowsBadGateway() throws Exception {
        when(cloudinary.uploader()).thenReturn(uploader);
        when(uploader.upload(any(byte[].class), anyMap())).thenThrow(new RuntimeException("Cloudinary network timeout"));

        MockMultipartFile file = new MockMultipartFile("file", "sample.jpg", "image/jpeg", VALID_JPG);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> {
            cloudinaryService.upload(file);
        });

        assertEquals(502, ex.getStatusCode().value());
        assertTrue(ex.getReason().contains("Failed to upload image to Cloudinary"));
    }

    @Test
    void testDeleteSuccess() throws Exception {
        when(cloudinary.uploader()).thenReturn(uploader);
        when(uploader.destroy(eq("craftora/products/test-123"), anyMap())).thenReturn(Map.of("result", "ok"));

        boolean deleted = cloudinaryService.delete("craftora/products/test-123");
        assertTrue(deleted);
        verify(uploader).destroy(eq("craftora/products/test-123"), anyMap());
    }

    @Test
    void testDeleteSuspectPublicIdRejected() {
        assertFalse(cloudinaryService.delete(""));
        assertFalse(cloudinaryService.delete("  "));
        assertFalse(cloudinaryService.delete("/"));
        assertFalse(cloudinaryService.delete("*"));
        verifyNoInteractions(cloudinary);
    }
}
