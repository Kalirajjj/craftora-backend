package com.craftora.inventory.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Service-to-service authentication.
 *
 * Every request reaching this service must carry the shared INTERNAL_SERVICE_SECRET in the
 * X-Internal-Token header. The API gateway adds it to every request it forwards, and services add it
 * to calls they make to each other (see {@link #outgoingInterceptor()}). This means identity headers
 * such as X-User-Role can only ever come from the gateway, even if someone reaches this service's
 * URL directly.
 *
 * Only the health endpoint is exempt so the hosting platform can probe it.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class InternalAuthFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Internal-Token";
    private static volatile String sharedSecret;

    public InternalAuthFilter(@Value("${internal.service.secret}") String secret) {
        if (secret == null || secret.isBlank() || secret.length() < 24) {
            throw new IllegalStateException(
                    "INTERNAL_SERVICE_SECRET must be set to a random value of at least 24 characters.");
        }
        sharedSecret = secret;
    }

    /** Adds the internal token to outgoing RestClient calls to other Craftora services. */
    public static ClientHttpRequestInterceptor outgoingInterceptor() {
        return (request, body, execution) -> {
            String secret = sharedSecret;
            if (secret != null) {
                request.getHeaders().set(HEADER, secret);
            }
            return execution.execute(request, body);
        };
    }

    public static String secret() {
        return sharedSecret;
    }

    public static boolean matches(String presented) {
        String secret = sharedSecret;
        if (presented == null || secret == null) return false;
        return MessageDigest.isEqual(presented.getBytes(StandardCharsets.UTF_8), secret.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.equals("/actuator/health") || path.startsWith("/actuator/health/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!matches(request.getHeader(HEADER))) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"Forbidden: requests must come through the Craftora API gateway.\"}");
            return;
        }
        chain.doFilter(request, response);
    }
}
