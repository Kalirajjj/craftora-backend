package com.craftora.craftora_backend.controller;

import com.craftora.craftora_backend.model.CustomerAccount;
import com.craftora.craftora_backend.model.ProductReview;
import com.craftora.craftora_backend.model.ReviewStatus;
import com.craftora.craftora_backend.repository.ProductReviewRepository;
import com.craftora.craftora_backend.service.ProductImageStorageService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@RestController
public class ProductReviewController {

    private final ProductReviewRepository reviewRepository;
    private final ProductImageStorageService imageStorageService;

    public ProductReviewController(ProductReviewRepository reviewRepository, ProductImageStorageService imageStorageService) {
        this.reviewRepository = reviewRepository;
        this.imageStorageService = imageStorageService;
    }

    public record ReviewResponse(
            Long id,
            String productId,
            Long customerId,
            String customerName,
            int rating,
            String comment,
            boolean verifiedPurchase,
            String status,
            int helpfulCount,
            List<String> images,
            LocalDateTime createdAt,
            LocalDateTime updatedAt
    ) {
        public static ReviewResponse from(ProductReview r) {
            String name = r.getCustomer() != null ? r.getCustomer().getFullName() : "Verified Customer";
            return new ReviewResponse(
                    r.getId(),
                    r.getProductId(),
                    r.getCustomer() != null ? r.getCustomer().getId() : null,
                    name,
                    r.getRating(),
                    r.getComment(),
                    r.isVerifiedPurchase(),
                    r.getStatus().name(),
                    r.getHelpfulCount(),
                    r.getImages() != null ? r.getImages() : List.of(),
                    r.getCreatedAt(),
                    r.getUpdatedAt()
            );
        }
    }

    public record ReviewSummary(
            double averageRating,
            long totalReviews,
            Map<Integer, Long> distribution
    ) {}

    public record ReviewsListResponse(
            ReviewSummary summary,
            List<ReviewResponse> reviews,
            long totalElements,
            int totalPages,
            int currentPage,
            boolean hasMore
    ) {}

    public record CreateReviewRequest(
            int rating,
            String comment,
            List<String> images,
            Boolean verifiedPurchase
    ) {}

    public record UpdateReviewRequest(
            int rating,
            String comment,
            List<String> images
    ) {}

    /**
     * Public endpoint to get reviews and summary for a product.
     */
    @GetMapping("/api/products/{productId}/reviews")
    public ReviewsListResponse getProductReviews(
            @PathVariable String productId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "5") int limit,
            @RequestParam(required = false) Integer rating,
            @RequestParam(defaultValue = "false") boolean withPhotos,
            @RequestParam(defaultValue = "recent") String sortBy
    ) {
        // Build summary
        List<ProductReview> allApproved = reviewRepository.findByProductIdAndStatus(productId, ReviewStatus.APPROVED);
        long total = allApproved.size();
        double avg = total > 0
                ? allApproved.stream().mapToInt(ProductReview::getRating).average().orElse(5.0)
                : 5.0;
        // round to 1 decimal
        avg = Math.round(avg * 10.0) / 10.0;

        Map<Integer, Long> distribution = new HashMap<>();
        for (int i = 1; i <= 5; i++) distribution.put(i, 0L);
        for (ProductReview r : allApproved) {
            distribution.put(r.getRating(), distribution.getOrDefault(r.getRating(), 0L) + 1L);
        }

        ReviewSummary summary = new ReviewSummary(avg, total, distribution);

        // Sorting
        Sort sort = switch (sortBy.toLowerCase()) {
            case "highest" -> Sort.by(Sort.Direction.DESC, "rating").and(Sort.by(Sort.Direction.DESC, "createdAt"));
            case "lowest" -> Sort.by(Sort.Direction.ASC, "rating").and(Sort.by(Sort.Direction.DESC, "createdAt"));
            case "helpful" -> Sort.by(Sort.Direction.DESC, "helpfulCount").and(Sort.by(Sort.Direction.DESC, "createdAt"));
            default -> Sort.by(Sort.Direction.DESC, "createdAt");
        };

        Pageable pageable = PageRequest.of(Math.max(0, page), Math.max(1, limit), sort);

        Page<ProductReview> reviewPage;
        if (rating != null && rating >= 1 && rating <= 5) {
            reviewPage = reviewRepository.findByProductIdAndStatusAndRating(productId, ReviewStatus.APPROVED, rating, pageable);
        } else {
            reviewPage = reviewRepository.findByProductIdAndStatus(productId, ReviewStatus.APPROVED, pageable);
        }

        List<ReviewResponse> list = reviewPage.getContent().stream()
                .filter(r -> !withPhotos || (r.getImages() != null && !r.getImages().isEmpty()))
                .map(ReviewResponse::from)
                .collect(Collectors.toList());

        return new ReviewsListResponse(
                summary,
                list,
                reviewPage.getTotalElements(),
                reviewPage.getTotalPages(),
                page,
                reviewPage.hasNext()
        );
    }

    /**
     * Submit a review (Authenticated Customer)
     */
    @PostMapping("/api/products/{productId}/reviews")
    @ResponseStatus(HttpStatus.CREATED)
    public ReviewResponse submitReview(
            @PathVariable String productId,
            @RequestBody CreateReviewRequest request,
            Authentication authentication
    ) {
        if (authentication == null || !(authentication.getPrincipal() instanceof CustomerAccount customer)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in to write a review.");
        }

        // Check if customer already submitted a review
        var existing = reviewRepository.findByProductIdAndCustomerId(productId, customer.getId());
        if (existing.isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You have already reviewed this product.");
        }

        if (request.rating() < 1 || request.rating() > 5) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Rating must be between 1 and 5 stars.");
        }
        if (request.comment() == null || request.comment().trim().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Review comment is required.");
        }

        ProductReview review = new ProductReview();
        review.setProductId(productId);
        review.setCustomer(customer);
        review.setRating(request.rating());
        review.setComment(request.comment().trim());
        review.setVerifiedPurchase(Boolean.TRUE.equals(request.verifiedPurchase()));
        review.setStatus(ReviewStatus.APPROVED); // Default to approved so review appears immediately
        if (request.images() != null && !request.images().isEmpty()) {
            review.setImages(request.images().stream().limit(5).collect(Collectors.toList()));
        }

        ProductReview saved = reviewRepository.save(review);
        return ReviewResponse.from(saved);
    }

    /**
     * Edit own review (Authenticated Customer)
     */
    @PutMapping("/api/customer/reviews/{id}")
    public ReviewResponse updateReview(
            @PathVariable Long id,
            @RequestBody UpdateReviewRequest request,
            Authentication authentication
    ) {
        if (authentication == null || !(authentication.getPrincipal() instanceof CustomerAccount customer)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in.");
        }

        ProductReview review = reviewRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Review not found."));

        if (!review.getCustomer().getId().equals(customer.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You can only edit your own reviews.");
        }

        if (request.rating() < 1 || request.rating() > 5) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Rating must be between 1 and 5 stars.");
        }
        if (request.comment() == null || request.comment().trim().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Review comment is required.");
        }

        review.setRating(request.rating());
        review.setComment(request.comment().trim());
        if (request.images() != null) {
            review.setImages(request.images().stream().limit(5).collect(Collectors.toList()));
        }

        ProductReview updated = reviewRepository.save(review);
        return ReviewResponse.from(updated);
    }

    /**
     * Delete own review (Authenticated Customer)
     */
    @DeleteMapping("/api/customer/reviews/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteReview(
            @PathVariable Long id,
            Authentication authentication
    ) {
        if (authentication == null || !(authentication.getPrincipal() instanceof CustomerAccount customer)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in.");
        }

        ProductReview review = reviewRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Review not found."));

        if (!review.getCustomer().getId().equals(customer.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You can only delete your own reviews.");
        }

        reviewRepository.delete(review);
    }

    /**
     * Upload photos for review (Authenticated Customer)
     */
    @PostMapping(value = "/api/customer/reviews/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, String> uploadReviewImage(
            @RequestParam("file") MultipartFile file,
            Authentication authentication
    ) throws IOException {
        if (authentication == null || !(authentication.getPrincipal() instanceof CustomerAccount)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in to upload photos.");
        }

        String url = imageStorageService.store(file);
        return Map.of("url", url);
    }

    /**
     * Mark review as helpful
     */
    @PostMapping("/api/reviews/{id}/helpful")
    public Map<String, Object> markHelpful(@PathVariable Long id) {
        ProductReview review = reviewRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Review not found."));

        review.setHelpfulCount(review.getHelpfulCount() + 1);
        reviewRepository.save(review);

        return Map.of("helpfulCount", review.getHelpfulCount());
    }

    /**
     * Check if current customer already reviewed this product
     */
    @GetMapping("/api/customer/products/{productId}/my-review")
    public ReviewResponse getCustomerReviewForProduct(
            @PathVariable String productId,
            Authentication authentication
    ) {
        if (authentication == null || !(authentication.getPrincipal() instanceof CustomerAccount customer)) {
            return null;
        }

        return reviewRepository.findByProductIdAndCustomerId(productId, customer.getId())
                .map(ReviewResponse::from)
                .orElse(null);
    }

    /**
     * Admin: List all reviews for moderation
     */
    @GetMapping("/api/admin/reviews")
    public Page<ReviewResponse> getAdminReviews(
            @RequestParam(required = false) ReviewStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int limit
    ) {
        Pageable pageable = PageRequest.of(page, limit);
        Page<ProductReview> reviews = (status != null)
                ? reviewRepository.findByStatusOrderByCreatedAtDesc(status, pageable)
                : reviewRepository.findAllByOrderByCreatedAtDesc(pageable);

        return reviews.map(ReviewResponse::from);
    }

    /**
     * Admin: Update review moderation status
     */
    @PatchMapping("/api/admin/reviews/{id}/status")
    public ReviewResponse updateReviewStatus(
            @PathVariable Long id,
            @RequestParam ReviewStatus status
    ) {
        ProductReview review = reviewRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Review not found."));

        review.setStatus(status);
        return ReviewResponse.from(reviewRepository.save(review));
    }
}
