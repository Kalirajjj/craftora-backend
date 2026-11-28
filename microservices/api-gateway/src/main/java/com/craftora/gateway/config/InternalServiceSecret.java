package com.craftora.gateway.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Holds the shared INTERNAL_SERVICE_SECRET. The gateway is the public entry point, so it does not
 * require this token on incoming requests; it attaches it to every request it forwards so that the
 * downstream services can tell gateway traffic apart from direct calls to their URLs.
 */
@Component
public class InternalServiceSecret {

    public static final String HEADER = "X-Internal-Token";
    private final String secret;

    public InternalServiceSecret(@Value("${internal.service.secret}") String secret) {
        if (secret == null || secret.isBlank() || secret.length() < 24) {
            throw new IllegalStateException(
                    "INTERNAL_SERVICE_SECRET must be set to a random value of at least 24 characters.");
        }
        this.secret = secret;
    }

    public String secret() {
        return secret;
    }
}
