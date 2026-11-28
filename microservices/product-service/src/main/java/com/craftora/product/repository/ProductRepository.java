package com.craftora.product.repository;

import com.craftora.product.model.Product;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ProductRepository extends JpaRepository<Product, Long> {
    Optional<Product> findBySlug(String slug);
    boolean existsBySlug(String slug);
    boolean existsBySlugAndIdNot(String slug, Long id);
    long countByCategoryId(Long categoryId);
    java.util.List<Product> findByCategoryId(Long categoryId);

    @org.springframework.data.jpa.repository.Query("select p.categoryId, count(p) from Product p where p.categoryId is not null group by p.categoryId")
    java.util.List<Object[]> countProductsByCategory();
}
