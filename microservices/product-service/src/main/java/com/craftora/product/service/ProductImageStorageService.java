package com.craftora.product.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ProductImageStorageService {
    private static final Logger log = LoggerFactory.getLogger(ProductImageStorageService.class);

    private static final Map<String, String> EXTENSIONS = Map.of(
            "image/jpeg", ".jpg",
            "image/png", ".png",
            "image/webp", ".webp"
    );

    private static final Pattern CLOUDINARY_URL_PATTERN =
            Pattern.compile("https?://res\\.cloudinary\\.com/[^/]+/image/upload/(?:v\\d+/)?(.+?)(?:\\.[a-zA-Z0-9]+)?$");

    public record StoredImage(String imageUrl, String publicId) {}

    private final Path uploadDirectory;
    private final CloudinaryService cloudinaryService;

    @Autowired
    public ProductImageStorageService(
            @Value("${app.upload.dir:${CRAFTORA_UPLOAD_DIR:uploads}}") String uploadDir,
            @Autowired(required = false) CloudinaryService cloudinaryService
    ) {
        this.uploadDirectory = Paths.get(uploadDir).toAbsolutePath().normalize();
        this.cloudinaryService = cloudinaryService;
    }

    public boolean isCloudinaryActive() {
        return cloudinaryService != null && cloudinaryService.isAvailable();
    }

    /**
     * Stores image into Cloudinary if available, otherwise falls back to local storage.
     * Returns both the public access URL and the asset publicId.
     */
    public StoredImage storeImage(MultipartFile image) throws IOException {
        if (image == null || image.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a product image.");
        }
        if (image.getSize() > 5L * 1024 * 1024) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Product images must be 5 MB or smaller.");
        }

        // 1. Primary: Cloudinary Storage
        if (isCloudinaryActive()) {
            try {
                CloudinaryService.CloudinaryUploadResult result = cloudinaryService.upload(image);
                return new StoredImage(result.secureUrl(), result.publicId());
            } catch (Exception ex) {
                log.error("Cloudinary upload failed: {}", ex.getMessage());
                throw ex;
            }
        }

        // 2. Fallback: Local filesystem storage (for offline dev/tests)
        log.warn("Cloudinary not active. Storing image on local filesystem at {}", uploadDirectory);
        String contentType = image.getContentType();
        String extension = EXTENSIONS.get(contentType != null ? contentType.toLowerCase() : "");
        if (extension == null) {
            String name = image.getOriginalFilename();
            if (name != null && name.lastIndexOf('.') != -1) {
                String rawExt = name.substring(name.lastIndexOf('.')).toLowerCase();
                if (rawExt.equals(".jpg") || rawExt.equals(".jpeg")) extension = ".jpg";
                else if (rawExt.equals(".png")) extension = ".png";
                else if (rawExt.equals(".webp")) extension = ".webp";
            }
        }
        if (extension == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a JPEG, PNG or WebP image.");
        }

        Files.createDirectories(uploadDirectory);
        String filename = UUID.randomUUID() + extension;
        Path destination = uploadDirectory.resolve(filename).normalize();
        if (!destination.startsWith(uploadDirectory)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid image filename.");
        }
        try (InputStream input = image.getInputStream()) {
            Files.copy(input, destination);
        }
        return new StoredImage("/uploads/" + filename, null);
    }

    /**
     * Legacy wrapper returning image URL directly.
     */
    public String store(MultipartFile image) throws IOException {
        return storeImage(image).imageUrl();
    }

    /**
     * Delete an image from Cloudinary by publicId or URL, or from local storage.
     */
    public void delete(String imageUrl, String publicId) throws IOException {
        // 1. Delete by public_id if provided
        if (publicId != null && !publicId.isBlank()) {
            if (isCloudinaryActive()) {
                cloudinaryService.delete(publicId);
            }
            return;
        }

        if (imageUrl == null || imageUrl.isBlank()) return;

        // 2. If it's a Cloudinary URL, parse publicId and delete
        if (imageUrl.contains("res.cloudinary.com")) {
            String extractedPublicId = extractPublicIdFromUrl(imageUrl);
            if (extractedPublicId != null && isCloudinaryActive()) {
                cloudinaryService.delete(extractedPublicId);
            }
            return;
        }

        // 3. Fallback: local file deletion
        if (imageUrl.startsWith("/uploads/")) {
            String filename = imageUrl.substring("/uploads/".length());
            if (filename.isBlank() || filename.contains("/") || filename.contains("\\")) return;
            Path file = uploadDirectory.resolve(filename).normalize();
            if (file.startsWith(uploadDirectory)) {
                Files.deleteIfExists(file);
            }
        }
    }

    /**
     * Legacy delete by imageUrl only.
     */
    public void delete(String imageUrl) throws IOException {
        delete(imageUrl, null);
    }

    public static String extractPublicIdFromUrl(String url) {
        if (url == null || url.isBlank()) return null;
        Matcher matcher = CLOUDINARY_URL_PATTERN.matcher(url);
        if (matcher.find()) {
            return matcher.group(1);
        }
        return null;
    }
}
