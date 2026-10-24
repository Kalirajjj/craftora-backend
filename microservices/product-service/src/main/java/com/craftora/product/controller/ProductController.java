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
import com.craftora.product.repository.ProductRepository;
import com.craftora.product.service.ProductImageStorageService;
import org.springframework.transaction.annotation.Transactional;

@RestController
@RequestMapping("/api/products")
public class ProductController {
    private final ProductRepository productRepository;
    private final ProductImageStorageService imageStorageService;

    public ProductController(ProductRepository productRepository, ProductImageStorageService imageStorageService) {
        this.productRepository = productRepository;
        this.imageStorageService = imageStorageService;
    }

    @GetMapping
    public List<Product> getAllProducts() {
        return productRepository.findAll();
    }

    @GetMapping("/{id}")
    public ResponseEntity<Product> getProductById(@PathVariable Long id) {
        return productRepository.findById(id)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.<Product>status(HttpStatus.NOT_FOUND).build());
    }

    @GetMapping("/slug/{slug}")
    public ResponseEntity<Product> getProductBySlug(@PathVariable String slug) {
        return productRepository.findBySlug(slug)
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
        if (product.getCategory() == null || product.getCategory().isBlank()) {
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
        product.setCategory(product.getCategory().trim());
        if (product.getSlug() == null || product.getSlug().isBlank()) {
            product.setSlug(resolveUniqueSlug(product.getName(), null));
        } else {
            product.setSlug(resolveUniqueSlug(product.getSlug(), null));
        }
        if (product.getRating() == null) {
            product.setRating(new java.math.BigDecimal("5.0"));
        }
        if (product.getInStock() == null) {
            product.setInStock(true);
        }
        if (product.getFeatured() == null) {
            product.setFeatured(false);
        }
        product.setImages(new java.util.ArrayList<>());
        for (int index = 0; index < images.size(); index++) {
            String imageUrl = imageStorageService.store(images.get(index));
            product.addImage(new ProductImage(product, imageUrl, index));
            if (index == 0) product.setImageUrl(imageUrl);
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
        product.setCategory(changes.getCategory().trim());
        product.setDescription(changes.getDescription());
        product.setPrice(changes.getPrice());
        product.setDimensions(changes.getDimensions());
        product.setWeightGrams(changes.getWeightGrams());
        product.setAvailableColors(changes.getAvailableColors());
        product.setFeatured(changes.getFeatured() != null ? changes.getFeatured() : false);
        product.setInStock(changes.getInStock() != null ? changes.getInStock() : true);
        if (changes.getBadge() != null) {
            product.setBadge(changes.getBadge());
        }
        if (changes.getRating() != null) {
            product.setRating(changes.getRating());
        }
        if (changes.getSlug() != null && !changes.getSlug().isBlank()) {
            product.setSlug(resolveUniqueSlug(changes.getSlug(), id));
        } else if (product.getSlug() == null || product.getSlug().isBlank() || !product.getName().equalsIgnoreCase(changes.getName())) {
            product.setSlug(resolveUniqueSlug(changes.getName(), id));
        }
        if (images != null && !images.isEmpty()) {
            for (ProductImage current : product.getImages()) imageStorageService.delete(current.getImageUrl());
            product.getImages().clear();
            for (int index = 0; index < images.size(); index++) {
                String imageUrl = imageStorageService.store(images.get(index));
                product.addImage(new ProductImage(product, imageUrl, index));
                if (index == 0) product.setImageUrl(imageUrl);
            }
        }
        return ResponseEntity.ok(productRepository.save(product));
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
        for (ProductImage image : product.getImages()) imageStorageService.delete(image.getImageUrl());
        imageStorageService.delete(product.getImageUrl());
        productRepository.delete(product);
        return ResponseEntity.noContent().build();
    }

    private void validateProduct(Product product) {
        if (product.getName() == null || product.getName().isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product name is required.");
        if (product.getCategory() == null || product.getCategory().isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product category is required.");
        if (product.getPrice() == null || product.getPrice().signum() <= 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Price must be greater than zero.");
    }
}
