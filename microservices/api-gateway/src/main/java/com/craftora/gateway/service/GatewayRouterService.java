package com.craftora.gateway.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Enumeration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.craftora.gateway.config.InternalServiceSecret;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class GatewayRouterService {
    private static final Logger log = LoggerFactory.getLogger(GatewayRouterService.class);

    private static final Set<String> HOP_BY_HOP_HEADERS = Set.of(
            "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
            "te", "trailers", "transfer-encoding", "upgrade", "host"
    );

    public static final Set<String> CORS_HEADERS = Set.of(
            "access-control-allow-origin", "access-control-allow-credentials",
            "access-control-allow-methods", "access-control-allow-headers",
            "access-control-expose-headers", "access-control-max-age"
    );

    public static final Set<String> CLIENT_FORBIDDEN_HEADERS = Set.of(
            "x-user-id", "x-user-email", "x-user-role", "x-user-name", "x-gateway-auth",
            "x-internal-token", "x-internal-secret", "x-customer-id", "x-customer-name"
    );

    private final String userServiceUrl;
    private final String productServiceUrl;
    private final String cartServiceUrl;
    private final String orderServiceUrl;
    private final String paymentServiceUrl;
    private final String inventoryServiceUrl;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    // Cache auth validations for 30s to avoid hammering user-service on rapid requests.
    // Bounded and swept regularly so it cannot grow without limit.
    private static final int MAX_AUTH_CACHE_ENTRIES = 10_000;
    private final Map<String, CachedAuth> authCache = new ConcurrentHashMap<>();
    private final InternalServiceSecret internalSecret;
    private RateLimiter rateLimiter = new RateLimiter();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setRateLimiter(RateLimiter rateLimiter) {
        if (rateLimiter != null) this.rateLimiter = rateLimiter;
    }

    public GatewayRouterService(
            @Value("${services.user.url:http://localhost:8081}") String userServiceUrl,
            @Value("${services.product.url:http://localhost:8082}") String productServiceUrl,
            @Value("${services.cart.url:http://localhost:8083}") String cartServiceUrl,
            @Value("${services.order.url:http://localhost:8084}") String orderServiceUrl,
            @Value("${services.payment.url:http://localhost:8085}") String paymentServiceUrl,
            @Value("${services.inventory.url:http://localhost:8086}") String inventoryServiceUrl,
            InternalServiceSecret internalSecret) {
        this.internalSecret = internalSecret;
        this.userServiceUrl = userServiceUrl.replaceAll("/$", "");
        this.productServiceUrl = productServiceUrl.replaceAll("/$", "");
        this.cartServiceUrl = cartServiceUrl.replaceAll("/$", "");
        this.orderServiceUrl = orderServiceUrl.replaceAll("/$", "");
        this.paymentServiceUrl = paymentServiceUrl.replaceAll("/$", "");
        this.inventoryServiceUrl = inventoryServiceUrl.replaceAll("/$", "");
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    public enum RouteCategory {
        PUBLIC,
        CUSTOMER,
        ADMIN,
        INTERNAL_ONLY
    }

    public RouteCategory classifyRoute(String method, String path) {
        String upperMethod = method.toUpperCase();

        if ("OPTIONS".equals(upperMethod)) {
            return RouteCategory.PUBLIC;
        }

        // Admin sign-in / sign-out: the user-service checks the password or revokes the token itself.
        if (path.equals("/api/admin/session") && ("POST".equals(upperMethod) || "DELETE".equals(upperMethod))) {
            return RouteCategory.PUBLIC;
        }

        // Internal service-to-service endpoints blocked from external gateway ingress
        if (path.matches("^/api/orders/[^/]+/(confirm-payment|fail-payment|expire)/?$")
                || path.contains("/internal/") || path.endsWith("/internal")
                || path.startsWith("/api/payments/create-order")) {
            return RouteCategory.INTERNAL_ONLY;
        }

        // Public offers list and coupon preview (checkout recalculates everything server-side)
        if (path.equals("/api/offers") && "GET".equals(upperMethod)) {
            return RouteCategory.PUBLIC;
        }
        if (path.equals("/api/offers/validate") && "POST".equals(upperMethod)) {
            return RouteCategory.PUBLIC;
        }
        // Public store settings (e.g. free delivery amount); admin editing goes through /api/admin/settings
        if (path.equals("/api/settings/public") && "GET".equals(upperMethod)) {
            return RouteCategory.PUBLIC;
        }

        // Public user auth endpoints (excluding /me)
        if (path.startsWith("/api/customer/auth/") && !path.equals("/api/customer/auth/me")) {
            return RouteCategory.PUBLIC;
        }

        // Public static uploads & health
        if (path.startsWith("/uploads/") || path.equals("/api/health")) {
            return RouteCategory.PUBLIC;
        }

        // Public contact message submission
        if (path.equals("/api/contact") && "POST".equals(upperMethod)) {
            return RouteCategory.PUBLIC;
        }

        // Public helpful review votes
        if (path.matches("^/api/reviews/[^/]+/helpful$") && "POST".equals(upperMethod)) {
            return RouteCategory.PUBLIC;
        }

        // Public payment provider webhooks (cryptographically verified via HMAC signature by payment-service)
        if (path.startsWith("/api/payments/webhook") && "POST".equals(upperMethod)) {
            return RouteCategory.PUBLIC;
        }

        // Public payment provider configuration (public key ID for client SDK)
        if (path.equals("/api/payments/config") && "GET".equals(upperMethod)) {
            return RouteCategory.PUBLIC;
        }

        // Public catalog browsing (GET only, strictly non-admin)
        if ("GET".equals(upperMethod)) {
            if ((path.equals("/api/products") || path.startsWith("/api/products/") ||
                 path.startsWith("/api/categories") || path.startsWith("/api/reviews")) &&
                !path.startsWith("/api/admin/")) {
                return RouteCategory.PUBLIC;
            }
        }

        // ADMIN endpoints
        if (path.startsWith("/api/admin/") || path.equals("/api/admin/session") ||
            path.startsWith("/api/inventory/") ||
            (!"GET".equals(upperMethod) && path.startsWith("/api/categories")) ||
            (("POST".equals(upperMethod) || "PUT".equals(upperMethod) || "DELETE".equals(upperMethod)) && path.startsWith("/api/products"))) {
            return RouteCategory.ADMIN;
        }

        // All other paths require authenticated customer identity
        return RouteCategory.CUSTOMER;
    }

    public AuthUser validateAuthorization(String authHeader) {
        if (authHeader == null || authHeader.isBlank()) {
            return new AuthUser(false, null, null, "ANONYMOUS", null);
        }

        CachedAuth cached = authCache.get(authHeader);
        if (cached != null && cached.expiresAt.isAfter(Instant.now())) {
            return cached.user;
        }

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(userServiceUrl + "/api/internal/auth/validate"))
                    .timeout(Duration.ofSeconds(3))
                    .header("Authorization", authHeader)
                    .header(InternalServiceSecret.HEADER, internalSecret.secret())
                    .GET()
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) {
                AuthUser user = objectMapper.readValue(response.body(), AuthUser.class);
                if (user.authenticated()) {
                    if (authCache.size() >= MAX_AUTH_CACHE_ENTRIES) {
                        evictExpiredAuth();
                        if (authCache.size() >= MAX_AUTH_CACHE_ENTRIES) authCache.clear();
                    }
                    authCache.put(authHeader, new CachedAuth(user, Instant.now().plusSeconds(30)));
                    return user;
                }
            }
        } catch (Exception ex) {
            log.warn("Auth validation call to user-service failed: {}", ex.getMessage());
        }

        return new AuthUser(false, null, null, "ANONYMOUS", null);
    }

    public String resolveTargetBaseUrl(String path) {
        if (path.startsWith("/api/customer/auth") ||
            path.startsWith("/api/customer/profile") ||
            path.startsWith("/api/customer/addresses") ||
            path.equals("/api/customer/account") ||
            path.startsWith("/api/admin/users") ||
            path.equals("/api/admin/session")) {
            return userServiceUrl;
        }

        if (path.startsWith("/api/customer/cart")) {
            return cartServiceUrl;
        }

        if (path.startsWith("/api/custom-requests") ||
            path.startsWith("/api/admin/custom-requests") ||
            path.startsWith("/api/contact") ||
            path.startsWith("/api/admin/messages") ||
            path.startsWith("/api/customer/quotes") ||
            path.startsWith("/api/orders") ||
            path.startsWith("/api/customer/orders") ||
            path.startsWith("/api/admin/orders") ||
            path.startsWith("/api/offers") ||
            path.startsWith("/api/admin/offers") ||
            path.equals("/api/settings/public") ||
            path.startsWith("/api/admin/settings")) {
            return orderServiceUrl;
        }

        if (path.startsWith("/api/payments")) {
            return paymentServiceUrl;
        }

        if (path.startsWith("/api/inventory")) {
            return inventoryServiceUrl;
        }

        if (path.startsWith("/api/products") ||
            path.startsWith("/api/categories") ||
            path.startsWith("/api/admin/categories") ||
            path.startsWith("/api/reviews") ||
            path.startsWith("/api/customer/reviews") ||
            path.startsWith("/api/customer/products") ||
            path.startsWith("/api/admin/reviews") ||
            path.startsWith("/uploads/")) {
            return productServiceUrl;
        }

        return null;
    }

    public void proxyRequest(HttpServletRequest request, HttpServletResponse response) throws Exception {
        String path = request.getRequestURI();
        String method = request.getMethod().toUpperCase();

        // Refuse ambiguous paths (matrix params, dot-segments, encoded slashes/dots, double slashes)
        // so route classification can never disagree with how the downstream service reads the path.
        if (!isCleanPath(path)) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST, "Invalid request path");
            return;
        }
        String targetBaseUrl = resolveTargetBaseUrl(path);

        // Spam / abuse limits on public actions (sign-up, contact form, votes, coupon guessing...)
        RateLimiter.Decision limit = rateLimiter.check(method, path,
                RateLimiter.clientIp(request.getHeader("X-Forwarded-For"), request.getRemoteAddr()));
        if (!limit.allowed()) {
            response.setStatus(429);
            response.setHeader("Retry-After", String.valueOf(limit.retryAfterSeconds()));
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"Too many requests. Please wait a little and try again.\",\"message\":\"Too many requests. Please wait a little and try again.\"}");
            return;
        }

        if (targetBaseUrl == null) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND, "No microservice registered for path: " + path);
            return;
        }

        // 1. Enforce Gateway Authentication & Authorization Perimeter
        RouteCategory category = classifyRoute(method, path);

        if (category == RouteCategory.INTERNAL_ONLY) {
            response.setContentType("application/json");
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.getWriter().write("{\"error\":\"Forbidden: Internal-only resource cannot be invoked directly.\"}");
            return;
        }

        String authHeader = request.getHeader("Authorization");
        AuthUser authUser = validateAuthorization(authHeader);

        if (category == RouteCategory.ADMIN) {
            if (!authUser.authenticated()) {
                response.setContentType("application/json");
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.getWriter().write("{\"error\":\"Authentication required for admin resources.\"}");
                return;
            }
            if (!"ROLE_ADMIN".equals(authUser.role())) {
                response.setContentType("application/json");
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                response.getWriter().write("{\"error\":\"Forbidden: Admin access required.\"}");
                return;
            }
        } else if (category == RouteCategory.CUSTOMER) {
            if (!authUser.authenticated()) {
                response.setContentType("application/json");
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.getWriter().write("{\"error\":\"Authentication required.\"}");
                return;
            }
        }

        // 2. Build Downstream Request
        String targetUrl = targetBaseUrl + path;
        String queryString = request.getQueryString();
        if (queryString != null && !queryString.isBlank()) {
            targetUrl += "?" + queryString;
        }

        String contentType = request.getContentType();
        boolean isUpload = contentType != null && contentType.toLowerCase().startsWith("multipart/");
        // Payment refunds and file uploads legitimately take longer than ordinary API calls.
        boolean slowRoute = isUpload || path.endsWith("/refund");
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                .uri(URI.create(targetUrl))
                .timeout(Duration.ofSeconds(slowRoute ? 60 : 10));

        // Copy client headers, strictly stripping client-spoofed internal identity headers and hop-by-hop headers
        Enumeration<String> headerNames = request.getHeaderNames();
        if (headerNames != null) {
            while (headerNames.hasMoreElements()) {
                String headerName = headerNames.nextElement();
                String lowerHeader = headerName.toLowerCase();
                if (!HOP_BY_HOP_HEADERS.contains(lowerHeader) && !CLIENT_FORBIDDEN_HEADERS.contains(lowerHeader)) {
                    Enumeration<String> values = request.getHeaders(headerName);
                    while (values.hasMoreElements()) {
                        String value = values.nextElement();
                        try {
                            requestBuilder.header(headerName, value);
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                }
            }
        }

        // Inject verified Gateway identity headers downstream
        requestBuilder.header("X-Gateway-Auth", "verified");
        requestBuilder.header(InternalServiceSecret.HEADER, internalSecret.secret());
        if (authUser.authenticated()) {
            if (authUser.userId() != null) {
                requestBuilder.header("X-User-Id", String.valueOf(authUser.userId()));
            }
            if (authUser.email() != null) {
                requestBuilder.header("X-User-Email", authUser.email());
            }
            if (authUser.role() != null) {
                requestBuilder.header("X-User-Role", authUser.role());
            }
            if (authUser.name() != null && !authUser.name().isBlank()) {
                // URL-encoded so names with non-ASCII characters are safe in an HTTP header
                requestBuilder.header("X-User-Name",
                        java.net.URLEncoder.encode(authUser.name(), java.nio.charset.StandardCharsets.UTF_8));
            }
        }

        if ("GET".equals(method)) {
            requestBuilder.GET();
        } else if ("DELETE".equals(method)) {
            requestBuilder.DELETE();
        } else {
            // Stream the body instead of buffering it in memory (uploads can be up to 52 MB).
            long length = request.getContentLengthLong();
            var input = request.getInputStream();
            HttpRequest.BodyPublisher streamed = HttpRequest.BodyPublishers.ofInputStream(() -> input);
            requestBuilder.method(method, length >= 0
                    ? HttpRequest.BodyPublishers.fromPublisher(streamed, length)
                    : streamed);
        }

        HttpResponse<InputStream> downstreamResponse;
        try {
            downstreamResponse = httpClient.send(
                    requestBuilder.build(),
                    HttpResponse.BodyHandlers.ofInputStream()
            );
        } catch (java.net.http.HttpTimeoutException ex) {
            log.error("Downstream request timed out: uri={}, error={}", targetUrl, ex.getMessage());
            response.setStatus(HttpServletResponse.SC_GATEWAY_TIMEOUT);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"Gateway Timeout: downstream microservice took too long to respond.\"}");
            return;
        } catch (IOException ex) {
            log.error("Downstream I/O failure: uri={}, error={}", targetUrl, ex.getMessage());
            response.setStatus(HttpServletResponse.SC_BAD_GATEWAY);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"Bad Gateway: downstream microservice is unreachable.\"}");
            return;
        }

        response.setStatus(downstreamResponse.statusCode());

        // Copy downstream headers to response, explicitly omitting downstream CORS headers so Gateway remains the single CORS authority
        downstreamResponse.headers().map().forEach((headerName, headerValues) -> {
            String lowerName = headerName.toLowerCase();
            if (!HOP_BY_HOP_HEADERS.contains(lowerName) && !CORS_HEADERS.contains(lowerName)) {
                for (String val : headerValues) {
                    response.addHeader(headerName, val);
                }
            }
        });

        try (InputStream in = downstreamResponse.body(); OutputStream out = response.getOutputStream()) {
            in.transferTo(out);
            out.flush();
        }
    }

    static boolean isCleanPath(String path) {
        if (path == null || !path.startsWith("/")) return false;
        String lower = path.toLowerCase();
        return !lower.contains(";") && !lower.contains("//") && !lower.contains("/./") && !lower.contains("/../")
                && !lower.endsWith("/.") && !lower.endsWith("/..") && !lower.contains("%2e") && !lower.contains("%2f")
                && !lower.contains("%5c") && !lower.contains("\\");
    }

    @Scheduled(fixedDelay = 60_000)
    public void evictExpiredAuth() {
        Instant now = Instant.now();
        authCache.entrySet().removeIf(e -> e.getValue().expiresAt.isBefore(now));
    }

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    public record AuthUser(boolean authenticated, Long userId, String email, String role, String name) {}
    private record CachedAuth(AuthUser user, Instant expiresAt) {}
}
