package com.craftora.product.controller;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import com.craftora.product.model.Product;
import com.craftora.product.model.ProductImage;
import com.craftora.product.model.CustomizationField;
import com.craftora.product.repository.ProductRepository;
import com.craftora.product.service.ProductImageStorageService;
import org.springframework.transaction.annotation.Transactional;

@RestController
@RequestMapping("/api/products")
public class ProductController {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ProductController.class);
    private final ProductRepository productRepository;
    private final ProductImageStorageService imageStorageService;
    private com.craftora.product.repository.ProductReviewRepository reviewRepository;

    public ProductController(ProductRepository productRepository, ProductImageStorageService imageStorageService) {
        this.productRepository = productRepository;
        this.imageStorageService = imageStorageService;
    }

    private com.craftora.product.service.CategoryService categoryService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCategoryService(com.craftora.product.service.CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    /** Links the product to its admin-managed category (by id from the dropdown, or by name). */
    private void applyCategory(Product target, Long categoryId, String categoryName) {
        if (categoryService != null) {
            categoryService.applyCategory(target, categoryId, categoryName);
        } else {
            target.setCategory(categoryName.trim());
        }
    }

    private static boolean hasCategory(Product product) {
        return product.getCategoryId() != null
                || (product.getCategory() != null && !product.getCategory().isBlank());
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setReviewRepository(com.craftora.product.repository.ProductReviewRepository reviewRepository) {
        this.reviewRepository = reviewRepository;
    }

    /** Fills in each product's real average rating and review count from approved reviews. */
    private List<Product> withReviewStats(List<Product> products) {
        if (reviewRepository == null || products.isEmpty()) return products;
        java.util.Map<String, Object[]> stats = new java.util.HashMap<>();
        for (Object[] row : reviewRepository.ratingStatsByStatus(com.craftora.product.model.ReviewStatus.APPROVED)) {
            stats.put(String.valueOf(row[0]), row);
        }
        for (Product p : products) {
            Object[] row = stats.get(String.valueOf(p.getId()));
            if (row == null) {
                p.setRating(null);
                p.setReviewCount(0L);
            } else {
                double avg = ((Number) row[1]).doubleValue();
                p.setRating(java.math.BigDecimal.valueOf(avg).setScale(1, java.math.RoundingMode.HALF_UP));
                p.setReviewCount(((Number) row[2]).longValue());
            }
        }
        return products;
    }

    private Product withReviewStats(Product product) {
        withReviewStats(List.of(product));
        return product;
    }

    @GetMapping
    public List<Product> getAllProducts() {
        return withReviewStats(productRepository.findAll());
    }

    @GetMapping("/{id}")
    public ResponseEntity<Product> getProductById(@PathVariable Long id) {
        return productRepository.findById(id)
                .map(this::withReviewStats)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.<Product>status(HttpStatus.NOT_FOUND).build());
    }

    @GetMapping("/slug/{slug}")
    public ResponseEntity<Product> getProductBySlug(@PathVariable String slug) {
        return productRepository.findBySlug(slug)
                .map(this::withReviewStats)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.<Product>status(HttpStatus.NOT_FOUND).build());
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Product> createProduct(
            @RequestHeader(value = "X-User-Role", required = false) String authRole,
            @RequestPart("product") Product product,
            @RequestParam("images") List<MultipartFile> images) throws IOException {
        if (!"ROLE_ADMIN".equals(authRole)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin access required.");
        }
        if (product.getName() == null || product.getName().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product name is required.");
        }
        if (!hasCategory(product) || (categoryService == null && (product.getCategory() == null || product.getCategory().isBlank()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product category is required.");
        }
        if (product.getPrice() == null || product.getPrice().signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Price must be greater than zero.");
        }
        if (images == null || images.isEmpty() || images.size() > 10) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Upload between 1 and 10 product images.");
        }
        product.setId(null);
        product.setName(product.getName().trim());
        product.setCustomizationFields(cleanCustomizationFields(product.getCustomizationFields()));
        applyCategory(product, product.getCategoryId(), product.getCategory());
        if (product.getSlug() == null || product.getSlug().isBlank()) {
            product.setSlug(resolveUniqueSlug(product.getName(), null));
        } else {
            product.setSlug(resolveUniqueSlug(product.getSlug(), null));
        }
        if (product.getInStock() == null) {
            product.setInStock(true);
        }
        if (product.getFeatured() == null) {
            product.setFeatured(false);
        }
        product.setImages(new java.util.ArrayList<>());
        for (int index = 0; index < images.size(); index++) {
            ProductImageStorageService.StoredImage stored = imageStorageService.storeImage(images.get(index));
            product.addImage(new ProductImage(product, stored.imageUrl(), stored.publicId(), index));
            if (index == 0) {
                product.setImageUrl(stored.imageUrl());
                product.setImagePublicId(stored.publicId());
            }
        }
        Product saved = productRepository.save(product);
        return ResponseEntity.created(URI.create("/api/products/" + saved.getId())).body(saved);
    }

    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Product> updateProductJson(
            @PathVariable Long id,
            @RequestHeader(value = "X-User-Role", required = false) String authRole,
            @RequestBody Product changes) throws IOException {
        return updateProduct(id, authRole, changes, null);
    }

    @PutMapping(value = "/{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Product> updateProduct(
            @PathVariable Long id,
            @RequestHeader(value = "X-User-Role", required = false) String authRole,
            @RequestPart("product") Product changes,
            @RequestPart(value = "images", required = false) List<MultipartFile> images) throws IOException {
        if (!"ROLE_ADMIN".equals(authRole)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin access required.");
        }
        Product product = productRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found."));
        validateProduct(changes);
        if (images != null && !images.isEmpty() && images.size() > 10) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Upload up to 10 product images.");
        }
        product.setName(changes.getName().trim());
        applyCategory(product, changes.getCategoryId(), changes.getCategory());
        product.setDescription(changes.getDescription());
        product.setPrice(changes.getPrice());
        product.setDimensions(changes.getDimensions());
        product.setWeightGrams(changes.getWeightGrams());
        product.setAvailableColors(changes.getAvailableColors());
        log.info("Update product {}: received {} customization field(s)", id,
                changes.getCustomizationFields() == null ? "null" : changes.getCustomizationFields().size());
        if (changes.getCustomizationFields() != null) {
            product.setCustomizationFields(cleanCustomizationFields(changes.getCustomizationFields()));
        }
        product.setFeatured(changes.getFeatured() != null ? changes.getFeatured() : false);
        product.setInStock(changes.getInStock() != null ? changes.getInStock() : true);
        if (changes.getBadge() != null) {
            product.setBadge(changes.getBadge());
        }
        if (changes.getSlug() != null && !changes.getSlug().isBlank()) {
            product.setSlug(resolveUniqueSlug(changes.getSlug(), id));
        } else if (product.getSlug() == null || product.getSlug().isBlank() || !product.getName().equalsIgnoreCase(changes.getName())) {
            product.setSlug(resolveUniqueSlug(changes.getName(), id));
        }
        if (images != null && !images.isEmpty()) {
            java.util.Set<String> deletedTargets = new java.util.HashSet<>();
            for (ProductImage current : product.getImages()) {
                String target = current.getPublicId() != null ? current.getPublicId() : current.getImageUrl();
                if (target != null && deletedTargets.add(target)) {
                    imageStorageService.delete(current.getImageUrl(), current.getPublicId());
                }
            }
            String coverTarget = product.getImagePublicId() != null ? product.getImagePublicId() : product.getImageUrl();
            if (coverTarget != null && deletedTargets.add(coverTarget)) {
                imageStorageService.delete(product.getImageUrl(), product.getImagePublicId());
            }
            product.getImages().clear();
            for (int index = 0; index < images.size(); index++) {
                ProductImageStorageService.StoredImage stored = imageStorageService.storeImage(images.get(index));
                product.addImage(new ProductImage(product, stored.imageUrl(), stored.publicId(), index));
                if (index == 0) {
                    product.setImageUrl(stored.imageUrl());
                    product.setImagePublicId(stored.publicId());
                }
            }
        }
        Product saved = productRepository.save(product);
        log.info("Product {} saved with {} customization field(s)", id, saved.getCustomizationFields().size());
        return ResponseEntity.ok(saved);
    }

    /**
     * Checks the customization fields an admin set on a product and tidies them up.
     * Rejects anything the storefront couldn't show sensibly (blank or duplicate names, empty dropdowns, ...).
     */
    static java.util.List<CustomizationField> cleanCustomizationFields(java.util.List<CustomizationField> fields) {
        java.util.List<CustomizationField> cleaned = new java.util.ArrayList<>();
        if (fields == null) return cleaned;
        if (fields.size() > 10) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A product can have at most 10 customization fields.");
        }
        java.util.Set<String> labels = new java.util.HashSet<>();
        for (CustomizationField field : fields) {
            if (field == null) continue;
            String label = field.getLabel() == null ? "" : field.getLabel().trim();
            if (label.isEmpty() || label.length() > 60) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Each customization field needs a name of 1 to 60 characters.");
            }
            if (!labels.add(label.toLowerCase(java.util.Locale.ROOT))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Two customization fields are both called \"" + label + "\".");
            }
            String type = field.getType() == null ? "TEXT" : field.getType().trim().toUpperCase(java.util.Locale.ROOT);
            if (!CustomizationField.TYPES.contains(type)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown customization field type: " + field.getType());
            }
            CustomizationField clean = new CustomizationField();
            clean.setLabel(label);
            clean.setType(type);
            clean.setRequired(field.isRequired());
            if ("SELECT".equals(type)) {
                java.util.List<String> options = field.getOptions().stream()
                        .map(String::trim).filter(o -> !o.isEmpty()).distinct().toList();
                if (options.isEmpty() || options.size() > 30 || options.stream().anyMatch(o -> o.length() > 60)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "Dropdown \"" + label + "\" needs 1 to 30 options of up to 60 characters each.");
                }
                clean.setOptions(options);
            } else {
                int max = field.getMaxLength() == null ? ("TEXTAREA".equals(type) ? 200 : 30) : field.getMaxLength();
                if (max < 1 || max > 500) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "\"" + label + "\": max length must be between 1 and 500.");
                }
                clean.setMaxLength(max);
                String placeholder = field.getPlaceholder() == null ? "" : field.getPlaceholder().trim();
                if (!placeholder.isEmpty()) clean.setPlaceholder(placeholder.length() > 80 ? placeholder.substring(0, 80) : placeholder);
            }
            String whenField = field.getShowWhenField() == null ? "" : field.getShowWhenField().trim();
            if (!whenField.isEmpty()) {
                // The condition must point at a dropdown placed above this field, and at one of its options.
                CustomizationField parent = cleaned.stream()
                        .filter(f -> f.getLabel().equalsIgnoreCase(whenField) && "SELECT".equals(f.getType()))
                        .findFirst()
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                "\"" + label + "\": \"Show only when\" must use a dropdown field placed above it."));
                String whenValue = field.getShowWhenValue() == null ? "" : field.getShowWhenValue().trim();
                if (!parent.getOptions().contains(whenValue)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "\"" + label + "\": choose which \"" + parent.getLabel() + "\" option shows it.");
                }
                clean.setShowWhenField(parent.getLabel());
                clean.setShowWhenValue(whenValue);
            }
            cleaned.add(clean);
        }
        return cleaned;
    }

    private String resolveUniqueSlug(String candidateBase, Long currentId) {
        String base = Product.generateSlug(candidateBase);
        String candidate = base;
        int counter = 1;
        while (currentId == null
                ? productRepository.existsBySlug(candidate)
                : productRepository.existsBySlugAndIdNot(candidate, currentId)) {
            candidate = base + "-" + (++counter);
        }
        return candidate;
    }

    @DeleteMapping("/{id}")
    @Transactional
    public ResponseEntity<Void> deleteProduct(
            @PathVariable Long id,
            @RequestHeader(value = "X-User-Role", required = false) String authRole) throws IOException {
        if (!"ROLE_ADMIN".equals(authRole)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin access required.");
        }
        Product product = productRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found."));
        java.util.Set<String> deletedTargets = new java.util.HashSet<>();
        for (ProductImage image : product.getImages()) {
            String target = image.getPublicId() != null ? image.getPublicId() : image.getImageUrl();
            if (target != null && deletedTargets.add(target)) {
                imageStorageService.delete(image.getImageUrl(), image.getPublicId());
            }
        }
        String coverTarget = product.getImagePublicId() != null ? product.getImagePublicId() : product.getImageUrl();
        if (coverTarget != null && deletedTargets.add(coverTarget)) {
            imageStorageService.delete(product.getImageUrl(), product.getImagePublicId());
        }
        productRepository.delete(product);
        return ResponseEntity.noContent().build();
    }

    private void validateProduct(Product product) {
        if (product.getName() == null || product.getName().isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product name is required.");
        if (!hasCategory(product) || (categoryService == null && (product.getCategory() == null || product.getCategory().isBlank())))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product category is required.");
        if (product.getPrice() == null || product.getPrice().signum() <= 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Price must be greater than zero.");
    }
}
