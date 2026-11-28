package com.craftora.product.service;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class CloudinaryService {
    private static final Logger log = LoggerFactory.getLogger(CloudinaryService.class);

    private static final long MAX_FILE_SIZE = 5L * 1024 * 1024; // 5 MB
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp", "svg");

    private final Cloudinary cloudinary;
    private final String defaultFolder;

    public record CloudinaryUploadResult(
            String publicId,
            String secureUrl,
            String url,
            String format,
            long bytes
    ) {}

    @Autowired
    public CloudinaryService(
            @Autowired(required = false) Cloudinary cloudinary,
            @Value("${cloudinary.folder:${CLOUDINARY_FOLDER:craftora/products}}") String defaultFolder
    ) {
        this.cloudinary = cloudinary;
        this.defaultFolder = (defaultFolder == null || defaultFolder.isBlank()) ? "craftora/products" : defaultFolder.trim();
    }

    public boolean isAvailable() {
        return this.cloudinary != null;
    }

    /**
     * Upload an incoming MultipartFile with content validation.
     */
    public CloudinaryUploadResult upload(MultipartFile file) throws IOException {
        return upload(file, this.defaultFolder, null);
    }

    public CloudinaryUploadResult upload(MultipartFile file, String folder, String customPublicId) throws IOException {
        if (!isAvailable()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Cloudinary is not configured on this server.");
        }
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a valid image file.");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Images must be 5 MB or smaller.");
        }

        byte[] bytes = file.getBytes();
        String detectedFormat = validateImageContent(bytes, file.getOriginalFilename(), file.getContentType());

        return uploadBytes(bytes, detectedFormat, folder, customPublicId);
    }

    /**
     * Upload raw image bytes directly (used by seed and file migration tasks).
     */
    public CloudinaryUploadResult uploadBytes(byte[] bytes, String detectedFormat, String folder, String customPublicId) throws IOException {
        if (!isAvailable()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Cloudinary is not configured on this server.");
        }
        if (bytes == null || bytes.length == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Image bytes cannot be empty.");
        }
        if (bytes.length > MAX_FILE_SIZE) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Image must be 5 MB or smaller.");
        }

        String targetFolder = (folder == null || folder.isBlank()) ? this.defaultFolder : folder.trim();
        Map<String, Object> params = new HashMap<>();
        params.put("resource_type", "image");
        params.put("folder", targetFolder);

        if (customPublicId != null && !customPublicId.isBlank()) {
            String cleanId = customPublicId.trim();
            if (cleanId.startsWith(targetFolder + "/")) {
                cleanId = cleanId.substring((targetFolder + "/").length());
            }
            params.put("public_id", cleanId);
            params.put("overwrite", true);
            params.put("unique_filename", false);
        } else {
            params.put("unique_filename", true);
        }

        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> uploadResult = cloudinary.uploader().upload(bytes, params);

            String publicId = (String) uploadResult.get("public_id");
            String secureUrl = (String) uploadResult.get("secure_url");
            String url = (String) uploadResult.get("url");
            String format = (String) uploadResult.get("format");
            Number size = (Number) uploadResult.get("bytes");

            log.info("Successfully uploaded image to Cloudinary: publicId={}, secureUrl={}", publicId, secureUrl);
            return new CloudinaryUploadResult(
                    publicId,
                    secureUrl,
                    url,
                    format != null ? format : detectedFormat,
                    size != null ? size.longValue() : bytes.length
            );
        } catch (Exception ex) {
            log.error("Cloudinary upload failed: {}", ex.getMessage(), ex);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Failed to upload image to Cloudinary: " + ex.getMessage());
        }
    }

    /**
     * Delete an asset from Cloudinary using its public_id.
     */
    public boolean delete(String publicId) {
        if (!isAvailable() || publicId == null || publicId.isBlank()) {
            return false;
        }

        // Prevent accidental wildcard or directory-level deletion
        String trimmed = publicId.trim();
        if (trimmed.contains("*") || trimmed.equals("/") || trimmed.length() < 3) {
            log.warn("Refusing to delete suspect publicId: {}", trimmed);
            return false;
        }

        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = cloudinary.uploader().destroy(trimmed, ObjectUtils.emptyMap());
            String status = (String) result.get("result");
            log.info("Cloudinary deletion for publicId={}: result={}", trimmed, status);
            return "ok".equalsIgnoreCase(status);
        } catch (Exception ex) {
            log.error("Cloudinary deletion error for publicId={}: {}", trimmed, ex.getMessage(), ex);
            return false;
        }
    }

    /**
     * Validate image by inspecting header magic bytes, not just trusting filename extension or client Content-Type.
     * Returns the detected canonical format: "jpg", "png", "webp", or "svg".
     */
    public String validateImageContent(byte[] bytes, String originalFilename, String contentType) {
        if (bytes == null || bytes.length < 4) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid or empty image file.");
        }

        // 1. JPEG check: FF D8 FF
        if ((bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF) {
            return "jpg";
        }

        // 2. PNG check: 89 50 4E 47 0D 0A 1A 0A
        if (bytes.length >= 8 &&
                (bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G' &&
                bytes[4] == 0x0D && bytes[5] == 0x0A && bytes[6] == 0x1A && bytes[7] == 0x0A) {
            return "png";
        }

        // 3. WebP check: starts with 'RIFF' and has 'WEBP' at index 8
        if (bytes.length >= 12 &&
                bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F' &&
                bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') {
            return "webp";
        }

        // 4. SVG check: starts with XML or SVG tag after whitespace
        String head = new String(bytes, 0, Math.min(bytes.length, 1024), StandardCharsets.UTF_8).trim().toLowerCase();
        if (head.startsWith("<?xml") || head.startsWith("<svg") || head.contains("<svg")) {
            return "svg";
        }

        log.warn("Image validation failed for file '{}' with declared content-type '{}'", originalFilename, contentType);
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File content is not a supported image format (JPEG, PNG, WebP, or SVG).");
    }
}
