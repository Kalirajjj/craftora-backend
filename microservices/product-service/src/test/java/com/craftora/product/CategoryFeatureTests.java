package com.craftora.product;

import com.craftora.product.controller.CategoryController;
import com.craftora.product.controller.CategoryController.CategoryRequest;
import com.craftora.product.controller.ProductController;
import com.craftora.product.model.Category;
import com.craftora.product.model.Product;
import com.craftora.product.repository.CategoryRepository;
import com.craftora.product.repository.ProductRepository;
import com.craftora.product.service.ProductImageStorageService;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Admin-managed categories and their link to products. Every test is rolled back. */
@SpringBootTest
@Transactional
class CategoryFeatureTests {
    private static final String ADMIN = "ROLE_ADMIN";

    @Autowired private CategoryController categoryController;
    @Autowired private ProductController productController;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private ProductRepository productRepository;
    @MockitoBean private ProductImageStorageService imageStorageService;

    private static MockMultipartFile png(String name) {
        return new MockMultipartFile("image", name, "image/png", new byte[] {1, 2, 3});
    }

    private Category create(String name, int order) throws Exception {
        return categoryController.create(ADMIN, new CategoryRequest(name, "About " + name, order, true, false), null).getBody();
    }

    private Product newProduct(String name, Long categoryId, String categoryName) throws Exception {
        Product p = new Product();
        p.setName(name);
        p.setCategoryId(categoryId);
        p.setCategory(categoryName);
        p.setPrice(new BigDecimal("499"));
        when(imageStorageService.storeImage(any())).thenReturn(new ProductImageStorageService.StoredImage("/uploads/p.png", null));
        return productController.createProduct(ADMIN, p, List.of(png("p.png"))).getBody();
    }

    @Test
    void customersCannotManageCategories() {
        var ex = assertThrows(ResponseStatusException.class,
                () -> categoryController.create("ROLE_CUSTOMER", new CategoryRequest("Lamps", null, 0, true, false), null));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        assertThrows(ResponseStatusException.class, () -> categoryController.listAll(null));
    }

    @Test
    void createsCategoryWithImageAndSlug() throws Exception {
        when(imageStorageService.storeImage(any())).thenReturn(
                new ProductImageStorageService.StoredImage("https://res.cloudinary.com/x/cat.png", "craftora/cat"));
        Category c = categoryController.create(ADMIN,
                new CategoryRequest("  Home   Décor & Lamps ", "Lights", 2, true, false), png("cat.png")).getBody();
        assertNotNull(c.getId());
        assertEquals("Home Décor & Lamps", c.getName());
        assertEquals("home-decor-and-lamps", c.getSlug());
        assertEquals("https://res.cloudinary.com/x/cat.png", c.getImageUrl());
        assertEquals(2, c.getDisplayOrder());
    }

    @Test
    void rejectsDuplicateBlankAndNonImage() throws Exception {
        create("Planters", 0);
        var dup = assertThrows(ResponseStatusException.class, () -> create("planters", 0));
        assertEquals(HttpStatus.CONFLICT, dup.getStatusCode());
        var blank = assertThrows(ResponseStatusException.class, () -> create("   ", 0));
        assertEquals(HttpStatus.BAD_REQUEST, blank.getStatusCode());
        var svg = assertThrows(ResponseStatusException.class, () -> categoryController.create(ADMIN,
                new CategoryRequest("Vases", null, 0, true, false),
                new MockMultipartFile("image", "x.svg", "image/svg+xml", new byte[] {1})));
        assertEquals(HttpStatus.BAD_REQUEST, svg.getStatusCode());
    }

    @Test
    void productUsesChosenCategoryAndRenameFollows() throws Exception {
        Category desk = create("Desk Gear", 0);
        Product p = newProduct("Pen Stand", desk.getId(), "something else");
        assertEquals(desk.getId(), p.getCategoryId());
        assertEquals("Desk Gear", p.getCategory(), "the name comes from the chosen category");

        categoryController.update(ADMIN, desk.getId(), new CategoryRequest("Desk Accessories Pro", null, 1, true, false), null);
        productRepository.flush();
        assertEquals("Desk Accessories Pro", productRepository.findById(p.getId()).orElseThrow().getCategory());

        Category listed = categoryController.listAll(ADMIN).stream()
                .filter(c -> c.getId().equals(desk.getId())).findFirst().orElseThrow();
        assertEquals(1L, listed.getProductCount());
    }

    @Test
    void oldClientsSendingOnlyANameStillWork() throws Exception {
        Product p = newProduct("Mini Dragon", null, "Fantasy Figures");
        Category made = categoryRepository.findByNameIgnoreCase("fantasy figures").orElseThrow();
        assertEquals(made.getId(), p.getCategoryId());
        Product q = newProduct("Big Dragon", null, "FANTASY figures");
        assertEquals(made.getId(), q.getCategoryId(), "matching ignores case");
    }

    @Test
    void unknownCategoryIdIsRejected() {
        var ex = assertThrows(ResponseStatusException.class, () -> newProduct("Ghost", 987654321L, null));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    void deleteRefusedWhileInUseAndHiddenCategoriesAreNotPublic() throws Exception {
        Category toys = create("Toys", 0);
        newProduct("Fidget", toys.getId(), null);
        var ex = assertThrows(ResponseStatusException.class, () -> categoryController.delete(ADMIN, toys.getId()));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());

        categoryController.update(ADMIN, toys.getId(), new CategoryRequest("Toys", null, 0, false, false), null);
        assertTrue(categoryController.listActive().stream().noneMatch(c -> c.getId().equals(toys.getId())));

        Category empty = create("Empty Shelf", 0);
        categoryController.delete(ADMIN, empty.getId());
        assertFalse(categoryRepository.existsById(empty.getId()));
    }

    @Test
    void replacingTheImageDeletesTheOldOne() throws Exception {
        when(imageStorageService.storeImage(any()))
                .thenReturn(new ProductImageStorageService.StoredImage("/uploads/old.png", null))
                .thenReturn(new ProductImageStorageService.StoredImage("/uploads/new.png", null));
        Category c = categoryController.create(ADMIN, new CategoryRequest("Wall Art", null, 0, true, false), png("a.png")).getBody();
        Category updated = categoryController.update(ADMIN, c.getId(), new CategoryRequest("Wall Art", null, 0, true, false), png("b.png"));
        assertEquals("/uploads/new.png", updated.getImageUrl());
        verify(imageStorageService).delete(eq("/uploads/old.png"), any());
    }
}
