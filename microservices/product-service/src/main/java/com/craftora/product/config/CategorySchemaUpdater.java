package com.craftora.product.config;

import com.craftora.product.service.CategoryService;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Runs once at startup (safe to repeat):
 *  1. creates a category for every category name already used by a product,
 *  2. links each product to its category (products.category_id),
 *  3. adds the foreign key from products.category_id to product_categories.id.
 * Hibernate (ddl-auto=update) creates the table and column but never back-fills data.
 */
@Component
public class CategorySchemaUpdater {
    private static final Logger log = LoggerFactory.getLogger(CategorySchemaUpdater.class);
    private final JdbcTemplate jdbc;
    private final CategoryService categoryService;

    public CategorySchemaUpdater(JdbcTemplate jdbc, CategoryService categoryService) {
        this.jdbc = jdbc;
        this.categoryService = categoryService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void linkProductsToCategories() {
        try {
            List<String> names = jdbc.queryForList(
                    "SELECT DISTINCT TRIM(category) FROM products "
                            + "WHERE category_id IS NULL AND category IS NOT NULL AND TRIM(category) <> ''",
                    String.class);
            for (String name : names) {
                categoryService.findOrCreate(name);
            }
            int linked = jdbc.update(
                    "UPDATE products p SET category_id = c.id FROM product_categories c "
                            + "WHERE p.category_id IS NULL AND LOWER(TRIM(p.category)) = LOWER(c.name)");
            jdbc.update(
                    "UPDATE products p SET category = c.name FROM product_categories c "
                            + "WHERE p.category_id = c.id AND p.category IS DISTINCT FROM c.name");
            Integer fk = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM pg_constraint WHERE conname = 'fk_products_category'", Integer.class);
            if (fk == null || fk == 0) {
                jdbc.execute("ALTER TABLE products ADD CONSTRAINT fk_products_category "
                        + "FOREIGN KEY (category_id) REFERENCES product_categories(id) ON DELETE SET NULL");
            }
            log.info("Categories ready: {} new categories checked, {} products linked.", names.size(), linked);
        } catch (Exception ex) {
            log.error("Could not link products to categories: {}", ex.getMessage());
        }
    }
}
