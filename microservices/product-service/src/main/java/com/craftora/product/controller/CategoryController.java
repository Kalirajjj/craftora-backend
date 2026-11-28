package com.craftora.product.controller;

import com.craftora.product.model.Category;
import com.craftora.product.repository.CategoryRepository;
import com.craftora.product.repository.ProductRepository;
import com.craftora.product.service.CategoryService;
import com.craftora.product.service.ProductImageStorageService;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * Categories shown on the home page and chosen in the admin product form.
 *
 * Public:  GET /api/categories             (active categories, with product counts)
 * Admin:   GET /api/admin/categories       (all categories, including hidden ones)
 *          POST /api/admin/categories      (multipart: "category" JSON part + optional "image")
 *          PUT /api/admin/categories/{id}  (multipart: same parts; renaming updates the products)
 *          DELETE /api/admin/categories/{id} (refused while products still use it)
 */
@RestController
public class CategoryController {
    private static final Logger log = LoggerFactory.getLogger(CategoryController.class);
    private static final Set<String> IMAGE_TYPES = Set.of("image/jpeg", "image/jpg", "image/png", "image/webp");

    /** The JSON part sent by the admin form. */
    public record CategoryRequest(String name, String description, Integer displayOrder, Boolean active, Boolean removeImage) {}

    private final CategoryRepository categoryRepository;
    private final ProductRepository productRepository;
    private final CategoryService categoryService;
    private final ProductImageStorageService imageStorageService;

    public CategoryController(CategoryRepository categoryRepository, ProductRepository productRepository,
                              CategoryService categoryService, ProductImageStorageService imageStorageService) {
        this.categoryRepository = categoryRepository;
        this.productRepository = productRepository;
        this.categoryService = categoryService;
        this.imageStorageService = imageStorageService;
    }

    @GetMapping("/api/categories")
    public List<Category> listActive() {
        return categoryService.withProductCounts(categoryRepository.findByActiveTrueOrderByDisplayOrderAscNameAsc());
    }

    @GetMapping("/api/admin/categories")
    public List<Category> listAll(@RequestHeader(value = "X-User-Role", required = false) String authRole) {
        requireAdmin(authRole);
        return categoryService.withProductCounts(categoryRepository.findAllByOrderByDisplayOrderAscNameAsc());
    }

    @PostMapping(value = "/api/admin/categories", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Transactional
    public ResponseEntity<Category> create(
            @RequestHeader(value = "X-User-Role", required = false) String authRole,
            @RequestPart("category") CategoryRequest request,
            @RequestPart(value = "image", required = false) MultipartFile image) throws IOException {
        requireAdmin(authRole);
        String name = validName(request, null);

        Category category = new Category();
        category.setName(name);
        category.setSlug(categoryService.uniqueSlug(name, null));
        applyDetails(category, request);
        if (image != null && !image.isEmpty()) {
            checkImage(image);
            ProductImageStorageService.StoredImage stored = imageStorageService.storeImage(image);
            category.setImageUrl(stored.imageUrl());
            category.setImagePublicId(stored.publicId());
        }
        Category saved = categoryRepository.save(category);
        saved.setProductCount(0L);
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    @PutMapping(value = "/api/admin/categories/{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Transactional
    public Category update(
            @RequestHeader(value = "X-User-Role", required = false) String authRole,
            @PathVariable Long id,
            @RequestPart("category") CategoryRequest request,
            @RequestPart(value = "image", required = false) MultipartFile image) throws IOException {
        requireAdmin(authRole);
        Category category = categoryRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Category not found."));
        String name = validName(request, id);
        boolean renamed = !name.equals(category.getName());
        boolean slugChanged = !CategoryService.slugify(name).equals(CategoryService.slugify(category.getName()));

        category.setName(name);
        if (slugChanged) {
            category.setSlug(categoryService.uniqueSlug(name, id));
        }
        applyDetails(category, request);

        String oldImageUrl = category.getImageUrl();
        String oldPublicId = category.getImagePublicId();
        boolean replaceImage = image != null && !image.isEmpty();
        if (replaceImage) {
            checkImage(image);
            ProductImageStorageService.StoredImage stored = imageStorageService.storeImage(image);
            category.setImageUrl(stored.imageUrl());
            category.setImagePublicId(stored.publicId());
        } else if (Boolean.TRUE.equals(request.removeImage())) {
            category.setImageUrl(null);
            category.setImagePublicId(null);
        }
        Category saved = categoryRepository.save(category);

        if ((replaceImage || Boolean.TRUE.equals(request.removeImage())) && oldImageUrl != null) {
            deleteImageQuietly(oldImageUrl, oldPublicId);
        }
        if (renamed) {
            categoryService.syncProductNames(saved);
        }
        saved.setProductCount(productRepository.countByCategoryId(saved.getId()));
        return saved;
    }

    @DeleteMapping("/api/admin/categories/{id}")
    @Transactional
    public ResponseEntity<Void> delete(
            @RequestHeader(value = "X-User-Role", required = false) String authRole,
            @PathVariable Long id) {
        requireAdmin(authRole);
        Category category = categoryRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Category not found."));
        long inUse = productRepository.countByCategoryId(id);
        if (inUse > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    inUse + (inUse == 1 ? " product uses" : " products use")
                            + " this category. Move them to another category first, or hide the category instead.");
        }
        categoryRepository.delete(category);
        if (category.getImageUrl() != null) {
            deleteImageQuietly(category.getImageUrl(), category.getImagePublicId());
        }
        return ResponseEntity.noContent().build();
    }

    private void requireAdmin(String authRole) {
        if (!"ROLE_ADMIN".equals(authRole)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin access required.");
        }
    }

    private String validName(CategoryRequest request, Long excludeId) {
        String name = request == null ? null : CategoryService.cleanName(request.name());
        if (name == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Category name is required.");
        }
        if (name.length() > CategoryService.MAX_NAME_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Category name must be at most " + CategoryService.MAX_NAME_LENGTH + " characters.");
        }
        boolean taken = excludeId == null
                ? categoryRepository.findByNameIgnoreCase(name).isPresent()
                : categoryRepository.existsByNameIgnoreCaseAndIdNot(name, excludeId);
        if (taken) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A category called \"" + name + "\" already exists.");
        }
        return name;
    }

    private void applyDetails(Category category, CategoryRequest request) {
        String description = request.description() == null ? null : request.description().trim();
        if (description != null && description.length() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Description must be at most 500 characters.");
        }
        category.setDescription(description == null || description.isEmpty() ? null : description);
        int order = request.displayOrder() == null ? 0 : request.displayOrder();
        category.setDisplayOrder(Math.max(0, Math.min(order, 9999)));
        category.setActive(request.active() == null || request.active());
    }

    private void checkImage(MultipartFile image) {
        String type = image.getContentType() == null ? "" : image.getContentType().toLowerCase(Locale.ROOT);
        if (!IMAGE_TYPES.contains(type)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a JPEG, PNG or WebP image.");
        }
    }

    private void deleteImageQuietly(String imageUrl, String publicId) {
        try {
            imageStorageService.delete(imageUrl, publicId);
        } catch (Exception ex) {
            log.warn("Could not delete old category image {}: {}", imageUrl, ex.getMessage());
        }
    }
}
