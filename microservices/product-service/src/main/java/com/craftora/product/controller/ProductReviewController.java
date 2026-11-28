package com.craftora.product.controller;

import com.craftora.product.model.ProductReview;
import com.craftora.product.model.ReviewStatus;
import com.craftora.product.repository.ProductReviewRepository;
import com.craftora.product.service.ProductImageStorageService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@RestController
public class ProductReviewController {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ProductReviewController.class);
    private final ProductReviewRepository reviewRepository;
    private final ProductImageStorageService imageStorageService;
    private final org.springframework.web.client.RestClient orderClient;
    private String cloudinaryCloudName = "";

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCloudinaryCloudName(
            @org.springframework.beans.factory.annotation.Value("${cloudinary.cloud-name:}") String cloudName) {
        this.cloudinaryCloudName = cloudName == null ? "" : cloudName.trim();
    }

    private static final java.util.regex.Pattern LOCAL_UPLOAD =
            java.util.regex.Pattern.compile("^/uploads/[0-9a-fA-F-]{36}\\.(jpg|png|webp)$");

    /**
     * Review photos must be images uploaded through /api/customer/reviews/upload (our own storage),
     * never arbitrary web addresses. Photos already on the review being edited are kept as they are.
     */
    List<String> acceptedReviewImages(List<String> requested, List<String> alreadyOnReview) {
        if (requested == null) return null;
        java.util.Set<String> existing = alreadyOnReview == null ? java.util.Set.of() : new java.util.HashSet<>(alreadyOnReview);
        List<String> accepted = new java.util.ArrayList<>();
        for (String raw : requested) {
            if (raw == null || raw.isBlank()) continue;
            String url = raw.trim();
            boolean ok = existing.contains(url)
                    || LOCAL_UPLOAD.matcher(url).matches()
                    || (!cloudinaryCloudName.isEmpty()
                        && url.startsWith("https://res.cloudinary.com/" + cloudinaryCloudName + "/image/upload/")
                        && url.length() <= 500);
            if (!ok) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Review photos must be uploaded through Craftora. Please re-attach your photos.");
            }
            if (accepted.size() < 5) accepted.add(url);
        }
        return accepted;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ProductReviewController(ProductReviewRepository reviewRepository, ProductImageStorageService imageStorageService,
                                   @org.springframework.beans.factory.annotation.Value("${services.order.url:http://localhost:8084}") String orderServiceUrl) {
        this.reviewRepository = reviewRepository;
        this.imageStorageService = imageStorageService;
        var factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(java.time.Duration.ofSeconds(3));
        factory.setReadTimeout(java.time.Duration.ofSeconds(5));
        this.orderClient = org.springframework.web.client.RestClient.builder()
                .baseUrl(orderServiceUrl.replaceAll("/$", ""))
                .requestFactory(factory)
                .requestInterceptor(com.craftora.product.config.InternalAuthFilter.outgoingInterceptor())
                .build();
    }

    public ProductReviewController(ProductReviewRepository reviewRepository, ProductImageStorageService imageStorageService) {
        this(reviewRepository, imageStorageService, "http://localhost:8084");
    }

    /** Only customer identities (never admin ids, which live in a different table) can own reviews. */
    private static Long customerOnly(Long userId, String role) {
        return "ROLE_CUSTOMER".equals(role) ? userId : null;
    }

    private static void requireAdmin(String role) {
        if (!"ROLE_ADMIN".equals(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin access required.");
        }
    }

    private static String decodeName(String encoded) {
        if (encoded == null || encoded.isBlank()) return null;
        try {
            return java.net.URLDecoder.decode(encoded, java.nio.charset.StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /** Asks order-service whether this customer has a paid order containing the product. */
    private boolean hasPurchased(String email, String productId) {
        if (email == null || email.isBlank() || productId == null || !productId.matches("\\d+")) return false;
        try {
            Map<?, ?> resp = orderClient.get()
                    .uri(uri -> uri.path("/api/internal/orders/purchased")
                            .queryParam("email", email).queryParam("productId", productId).build())
                    .retrieve()
                    .body(Map.class);
            return resp != null && Boolean.TRUE.equals(resp.get("purchased"));
        } catch (Exception ex) {
            log.warn("Verified-purchase lookup failed for product {}: {}", productId, ex.getMessage());
            return false;
        }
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
            String name = r.getCustomerName() != null ? r.getCustomerName() : "Verified Customer";
            return new ReviewResponse(
                    r.getId(),
                    r.getProductId(),
                    r.getCustomerId(),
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
        List<ProductReview> allApproved = reviewRepository.findByProductIdAndStatus(productId, ReviewStatus.APPROVED);
        long total = allApproved.size();
        double avg = total > 0
                ? allApproved.stream().mapToInt(ProductReview::getRating).average().orElse(0.0)
                : 0.0;
        avg = Math.round(avg * 10.0) / 10.0;

        Map<Integer, Long> distribution = new HashMap<>();
        for (int i = 1; i <= 5; i++) distribution.put(i, 0L);
        for (ProductReview r : allApproved) {
            distribution.put(r.getRating(), distribution.getOrDefault(r.getRating(), 0L) + 1L);
        }

        ReviewSummary summary = new ReviewSummary(avg, total, distribution);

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
     * Submit a review (Customer authenticated via Gateway header or auth)
     */
    @PostMapping("/api/products/{productId}/reviews")
    @ResponseStatus(HttpStatus.CREATED)
    public ReviewResponse submitReview(
            @PathVariable String productId,
            @RequestBody CreateReviewRequest request,
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestHeader(value = "X-User-Role", required = false) String userRole,
            @RequestHeader(value = "X-User-Email", required = false) String userEmail,
            @RequestHeader(value = "X-User-Name", required = false) String encodedName
    ) {
        Long customerId = customerOnly(userId, userRole);
        String customerName = decodeName(encodedName);
        if (customerId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in to write a review.");
        }

        var existing = reviewRepository.findByProductIdAndCustomerId(productId, customerId);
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
        review.setCustomerId(customerId);
        review.setCustomerName(customerName != null && !customerName.isBlank() ? customerName.trim() : "Verified Customer");
        review.setRating(request.rating());
        review.setComment(request.comment().trim());
        // Decided by the server from real paid orders, never by what the browser claims
        review.setVerifiedPurchase(hasPurchased(userEmail, productId));
        review.setStatus(ReviewStatus.APPROVED);
        List<String> photos = acceptedReviewImages(request.images(), List.of());
        if (photos != null && !photos.isEmpty()) {
            review.setImages(photos);
        }

        ProductReview saved = reviewRepository.save(review);
        return ReviewResponse.from(saved);
    }

    /**
     * Edit own review
     */
    @PutMapping("/api/customer/reviews/{id}")
    public ReviewResponse updateReview(
            @PathVariable Long id,
            @RequestBody UpdateReviewRequest request,
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestHeader(value = "X-User-Role", required = false) String userRole
    ) {
        Long customerId = customerOnly(userId, userRole);
        if (customerId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in.");
        }

        ProductReview review = reviewRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Review not found."));

        if (!review.getCustomerId().equals(customerId)) {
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
            review.setImages(acceptedReviewImages(request.images(), review.getImages()));
        }

        ProductReview updated = reviewRepository.save(review);
        return ReviewResponse.from(updated);
    }

    /**
     * Delete own review
     */
    @DeleteMapping("/api/customer/reviews/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteReview(
            @PathVariable Long id,
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestHeader(value = "X-User-Role", required = false) String userRole
    ) {
        Long customerId = customerOnly(userId, userRole);
        if (customerId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in.");
        }

        ProductReview review = reviewRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Review not found."));

        if (!review.getCustomerId().equals(customerId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You can only delete your own reviews.");
        }

        reviewRepository.delete(review);
    }

    /**
     * Upload photos for review
     */
    @PostMapping(value = "/api/customer/reviews/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, String> uploadReviewImage(
            @RequestParam("file") MultipartFile file,
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestHeader(value = "X-User-Role", required = false) String userRole
    ) throws IOException {
        Long customerId = customerOnly(userId, userRole);
        if (customerId == null) {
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
            @RequestHeader(value = "X-User-Id", required = false) Long userId,
            @RequestHeader(value = "X-User-Role", required = false) String userRole
    ) {
        Long customerId = customerOnly(userId, userRole);
        if (customerId == null) {
            return null;
        }

        return reviewRepository.findByProductIdAndCustomerId(productId, customerId)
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
            @RequestParam(defaultValue = "20") int limit,
            @RequestHeader(value = "X-User-Role", required = false) String userRole
    ) {
        requireAdmin(userRole);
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
            @RequestParam ReviewStatus status,
            @RequestHeader(value = "X-User-Role", required = false) String userRole
    ) {
        requireAdmin(userRole);
        ProductReview review = reviewRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Review not found."));

        review.setStatus(status);
        return ReviewResponse.from(reviewRepository.save(review));
    }
}
