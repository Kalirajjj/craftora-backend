package com.craftora.product.repository;

import com.craftora.product.model.ProductReview;
import com.craftora.product.model.ReviewStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProductReviewRepository extends JpaRepository<ProductReview, Long> {

    List<ProductReview> findByProductIdAndStatus(String productId, ReviewStatus status);

    Page<ProductReview> findByProductIdAndStatus(String productId, ReviewStatus status, Pageable pageable);

    @Query("SELECT r FROM ProductReview r WHERE r.productId = :productId AND r.status = :status AND (:rating IS NULL OR r.rating = :rating)")
    Page<ProductReview> findByProductIdAndStatusAndRating(
            @Param("productId") String productId,
            @Param("status") ReviewStatus status,
            @Param("rating") Integer rating,
            Pageable pageable
    );

    Optional<ProductReview> findByProductIdAndCustomerId(String productId, Long customerId);

    List<ProductReview> findByCustomerId(Long customerId);

    long countByProductIdAndStatus(String productId, ReviewStatus status);

    @Query("SELECT r.rating, COUNT(r) FROM ProductReview r WHERE r.productId = :productId AND r.status = :status GROUP BY r.rating")
    List<Object[]> countRatingsByProductIdAndStatus(@Param("productId") String productId, @Param("status") ReviewStatus status);

    /** Rows of [productId, averageRating, reviewCount] for every product with reviews in this status. */
    @Query("SELECT r.productId, AVG(r.rating), COUNT(r) FROM ProductReview r WHERE r.status = :status GROUP BY r.productId")
    List<Object[]> ratingStatsByStatus(@Param("status") ReviewStatus status);

    Page<ProductReview> findAllByOrderByCreatedAtDesc(Pageable pageable);

    Page<ProductReview> findByStatusOrderByCreatedAtDesc(ReviewStatus status, Pageable pageable);
}
