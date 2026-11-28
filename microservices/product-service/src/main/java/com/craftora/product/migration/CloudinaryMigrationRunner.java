package com.craftora.product.migration;

import com.craftora.product.model.Product;
import com.craftora.product.model.ProductImage;
import com.craftora.product.repository.ProductRepository;
import com.craftora.product.service.CloudinaryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * Resumable, idempotent migration runner that moves default SVGs and local disk uploads to Cloudinary.
 * Triggered via CLI arg '--craftora.migrate.cloudinary=true' or env var 'CRAFTORA_MIGRATE_CLOUDINARY=true'.
 */
@Component
public class CloudinaryMigrationRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(CloudinaryMigrationRunner.class);

    @Value("${craftora.migrate.cloudinary:${CRAFTORA_MIGRATE_CLOUDINARY:false}}")
    private boolean migrationEnabled;

    @Value("${app.upload.dir:${CRAFTORA_UPLOAD_DIR:uploads}}")
    private String uploadDir;

    @Value("${craftora.frontend.dir:${CRAFTORA_FRONTEND_DIR:}}")
    private String customFrontendDir;

    private final ProductRepository productRepository;
    private final CloudinaryService cloudinaryService;
    private final ApplicationContext applicationContext;

    @Autowired
    public CloudinaryMigrationRunner(
            ProductRepository productRepository,
            CloudinaryService cloudinaryService,
            ApplicationContext applicationContext
    ) {
        this.productRepository = productRepository;
        this.cloudinaryService = cloudinaryService;
        this.applicationContext = applicationContext;
    }

    @Override
    public void run(ApplicationArguments args) {
        boolean shouldRun = migrationEnabled || args.containsOption("craftora.migrate.cloudinary");
        if (!shouldRun) {
            return;
        }

        log.info("==========================================================================");
        log.info(" CRAFTORA 3D: STARTING CLOUDINARY PRODUCT IMAGE MIGRATION");
        log.info("==========================================================================");

        if (!cloudinaryService.isAvailable()) {
            log.error("Cloudinary is NOT configured. Please provide CLOUDINARY_CLOUD_NAME, CLOUDINARY_API_KEY, and CLOUDINARY_API_SECRET.");
            return;
        }

        Path frontendPath = resolveFrontendImagesPath();
        Path uploadsPath = resolveUploadsPath();
        log.info("Frontend SVG asset source: {}", frontendPath.toAbsolutePath());
        log.info("Backend uploads asset source: {}", uploadsPath.toAbsolutePath());

        List<Long> productIds = productRepository.findAll().stream().map(Product::getId).toList();
        log.info("Found {} products to inspect in database.", productIds.size());

        int migratedCount = 0;
        int alreadyMigratedCount = 0;
        int failedCount = 0;

        CloudinaryMigrationRunner self = applicationContext.getBean(CloudinaryMigrationRunner.class);

        for (Long productId : productIds) {
            try {
                boolean changed = self.migrateProductById(productId, frontendPath, uploadsPath);
                if (changed) {
                    migratedCount++;
                } else {
                    alreadyMigratedCount++;
                }
            } catch (Exception ex) {
                failedCount++;
                log.error("Failed to migrate product ID={}: {}", productId, ex.getMessage(), ex);
            }
        }

        log.info("==========================================================================");
        log.info(" MIGRATION FINISHED SUMMARY:");
        log.info("  Total Products Inspected: {}", productIds.size());
        log.info("  Migrated to Cloudinary:   {}", migratedCount);
        log.info("  Already on Cloudinary:    {}", alreadyMigratedCount);
        log.info("  Failures/Missing Files:   {}", failedCount);
        log.info("  Original files were NOT deleted and remain safely intact as backup.");
        log.info("==========================================================================");

        if (args.containsOption("exit-after-migration")) {
            log.info("Exiting application as '--exit-after-migration' was specified.");
            System.exit(0);
        }
    }

    @Transactional
    public boolean migrateProductById(Long productId, Path frontendPath, Path uploadsPath) throws IOException {
        Product product = productRepository.findById(productId).orElse(null);
        if (product == null) return false;

        boolean changed = migrateSingleProduct(product, frontendPath, uploadsPath);
        if (changed) {
            productRepository.save(product);
            log.info("Successfully saved product ID={}: '{}' -> {}", product.getId(), product.getName(), product.getImageUrl());
        }
        return changed;
    }

    public boolean migrateSingleProduct(Product product, Path frontendPath, Path uploadsPath) throws IOException {
        boolean updated = false;

        // 1. Migrate Main Product Image
        String currentUrl = product.getImageUrl();
        if (isCloudinaryUrl(currentUrl)) {
            log.debug("Product ID={} main image is already Cloudinary: {}", product.getId(), currentUrl);
        } else {
            MigratedAsset asset = uploadAsset(currentUrl, product.getSlug(), "cover", frontendPath, uploadsPath);
            if (asset != null) {
                product.setImageUrl(asset.url());
                product.setImagePublicId(asset.publicId());
                updated = true;
            }
        }

        // 2. Migrate Gallery Images
        List<ProductImage> gallery = product.getImages();
        if (gallery != null) {
            for (int i = 0; i < gallery.size(); i++) {
                ProductImage img = gallery.get(i);
                if (isCloudinaryUrl(img.getImageUrl())) {
                    log.debug("Product ID={} gallery image #{} already on Cloudinary.", product.getId(), i);
                    continue;
                }
                MigratedAsset asset = uploadAsset(img.getImageUrl(), product.getSlug(), "gallery-" + i, frontendPath, uploadsPath);
                if (asset != null) {
                    img.setImageUrl(asset.url());
                    img.setPublicId(asset.publicId());
                    updated = true;
                }
            }
        }

        return updated;
    }

    public record MigratedAsset(String url, String publicId) {}

    private MigratedAsset uploadAsset(String sourceUrl, String productSlug, String role, Path frontendPath, Path uploadsPath) throws IOException {
        if (sourceUrl == null || sourceUrl.isBlank()) return null;

        // Path 1: Default frontend SVG (/images/products/<file>.svg)
        if (sourceUrl.startsWith("/images/products/")) {
            String filename = sourceUrl.substring("/images/products/".length());
            Path filePath = frontendPath.resolve(filename);
            if (!Files.exists(filePath)) {
                log.warn("SVG file not found on disk: {}", filePath.toAbsolutePath());
                return null;
            }
            byte[] bytes = Files.readAllBytes(filePath);
            String stablePublicId = "craftora/products/seed-" + (productSlug != null ? productSlug : filename.replace(".svg", ""));
            CloudinaryService.CloudinaryUploadResult result = cloudinaryService.uploadBytes(bytes, "svg", "craftora/products", stablePublicId);
            return new MigratedAsset(result.secureUrl(), result.publicId());
        }

        // Path 2: Local uploaded file (/uploads/<file>)
        if (sourceUrl.startsWith("/uploads/")) {
            String rawFilename = sourceUrl.substring("/uploads/".length());
            String filename = rawFilename.contains("/") ? rawFilename.substring(rawFilename.lastIndexOf('/') + 1) : rawFilename;
            Path filePath = uploadsPath.resolve(filename);
            if (!Files.exists(filePath)) {
                log.warn("Upload file not found on disk: {}", filePath.toAbsolutePath());
                return null;
            }
            byte[] bytes = Files.readAllBytes(filePath);
            String format = cloudinaryService.validateImageContent(bytes, filename, null);
            String rawId = filename.contains(".") ? filename.substring(0, filename.lastIndexOf('.')) : filename;
            String stablePublicId = "craftora/products/" + rawId;
            CloudinaryService.CloudinaryUploadResult result = cloudinaryService.uploadBytes(bytes, format, "craftora/products", stablePublicId);
            return new MigratedAsset(result.secureUrl(), result.publicId());
        }

        log.warn("Unrecognized image source format for migration: {}", sourceUrl);
        return null;
    }

    private boolean isCloudinaryUrl(String url) {
        return url != null && url.startsWith("https://res.cloudinary.com/");
    }

    private Path resolveFrontendImagesPath() {
        if (customFrontendDir != null && !customFrontendDir.isBlank()) {
            return Paths.get(customFrontendDir);
        }
        // Candidates for finding 'craftora-3d/public/images/products'
        String[] candidates = {
                "c:/Real Projects/craftora-3d/public/images/products",
                "../../../craftora-3d/public/images/products",
                "../../craftora-3d/public/images/products",
                "../craftora-3d/public/images/products",
                "craftora-3d/public/images/products"
        };
        for (String c : candidates) {
            Path p = Paths.get(c).toAbsolutePath().normalize();
            if (Files.exists(p) && Files.isDirectory(p)) {
                return p;
            }
        }
        return Paths.get("c:/Real Projects/craftora-3d/public/images/products");
    }

    private Path resolveUploadsPath() {
        String[] candidates = {
                uploadDir,
                "c:/Real Projects/craftora-backend/uploads",
                "../../uploads",
                "../uploads",
                "uploads"
        };
        for (String c : candidates) {
            Path p = Paths.get(c).toAbsolutePath().normalize();
            if (Files.exists(p) && Files.isDirectory(p)) {
                return p;
            }
        }
        return Paths.get(uploadDir).toAbsolutePath().normalize();
    }
}
