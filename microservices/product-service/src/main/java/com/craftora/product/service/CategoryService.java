package com.craftora.product.service;

import com.craftora.product.model.Category;
import com.craftora.product.model.Product;
import com.craftora.product.repository.CategoryRepository;
import com.craftora.product.repository.ProductRepository;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CategoryService {
    public static final int MAX_NAME_LENGTH = 120;

    private final CategoryRepository categoryRepository;
    private final ProductRepository productRepository;

    public CategoryService(CategoryRepository categoryRepository, ProductRepository productRepository) {
        this.categoryRepository = categoryRepository;
        this.productRepository = productRepository;
    }

    /** Collapses spaces and trims a category name; returns null when nothing is left. */
    public static String cleanName(String name) {
        if (name == null) return null;
        String cleaned = name.trim().replaceAll("\\s+", " ");
        return cleaned.isEmpty() ? null : cleaned;
    }

    public static String slugify(String value) {
        String base = Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replace("&", " and ")
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-+|-+$)", "");
        return base.isEmpty() ? "category" : base;
    }

    public String uniqueSlug(String name, Long excludeId) {
        String base = slugify(name);
        if (base.length() > 120) base = base.substring(0, 120);
        String candidate = base;
        int n = 2;
        while (excludeId == null ? categoryRepository.existsBySlug(candidate)
                : categoryRepository.existsBySlugAndIdNot(candidate, excludeId)) {
            candidate = base + "-" + n++;
        }
        return candidate;
    }

    /** Finds a category by name (ignoring case), creating it if it doesn't exist yet. */
    @Transactional
    public Category findOrCreate(String rawName) {
        String name = cleanName(rawName);
        if (name == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Product category is required.");
        }
        if (name.length() > MAX_NAME_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Category name must be at most " + MAX_NAME_LENGTH + " characters.");
        }
        return categoryRepository.findByNameIgnoreCase(name).orElseGet(() -> {
            Category category = new Category();
            category.setName(name);
            category.setSlug(uniqueSlug(name, null));
            category.setDisplayOrder(0);
            category.setActive(true);
            return categoryRepository.save(category);
        });
    }

    /**
     * Sets the product's category from the chosen categoryId (the admin dropdown). Older clients
     * that only send a category name still work: the name is matched, or a new category is made.
     */
    @Transactional
    public void applyCategory(Product product, Long categoryId, String categoryName) {
        Category category;
        if (categoryId != null) {
            category = categoryRepository.findById(categoryId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "The selected category no longer exists. Please choose another."));
        } else {
            category = findOrCreate(categoryName);
        }
        product.setCategoryId(category.getId());
        product.setCategory(category.getName());
    }

    /** Fills in productCount for each category. */
    public List<Category> withProductCounts(List<Category> categories) {
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : productRepository.countProductsByCategory()) {
            counts.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue());
        }
        for (Category c : categories) {
            c.setProductCount(counts.getOrDefault(c.getId(), 0L));
        }
        return categories;
    }

    /** After a rename, keeps the category name stored on each product in step. */
    @Transactional
    public void syncProductNames(Category category) {
        List<Product> products = productRepository.findByCategoryId(category.getId());
        for (Product p : products) {
            p.setCategory(category.getName());
        }
        productRepository.saveAll(products);
    }
}
