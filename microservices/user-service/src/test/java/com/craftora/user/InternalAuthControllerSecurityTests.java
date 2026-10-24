package com.craftora.user;

import com.craftora.user.controller.InternalAuthController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class InternalAuthControllerSecurityTests {

    @Autowired
    private InternalAuthController authController;

    @Test
    void testNullAuthorizationHeaderReturnsUnauthorized() {
        ResponseEntity<InternalAuthController.AuthValidationResponse> res = authController.validate(null);
        assertEquals(HttpStatus.UNAUTHORIZED, res.getStatusCode());
        assertNotNull(res.getBody());
        assertFalse(res.getBody().authenticated());
        assertEquals("ANONYMOUS", res.getBody().role());
    }

    @Test
    void testBlankAuthorizationHeaderReturnsUnauthorized() {
        ResponseEntity<InternalAuthController.AuthValidationResponse> res = authController.validate("   ");
        assertEquals(HttpStatus.UNAUTHORIZED, res.getStatusCode());
        assertNotNull(res.getBody());
        assertFalse(res.getBody().authenticated());
    }

    @Test
    void testInvalidBearerTokenReturnsUnauthorized() {
        ResponseEntity<InternalAuthController.AuthValidationResponse> res =
                authController.validate("Bearer non-existent-session-token-xyz");
        assertEquals(HttpStatus.UNAUTHORIZED, res.getStatusCode());
        assertNotNull(res.getBody());
        assertFalse(res.getBody().authenticated());
    }

    @Test
    void testInvalidBasicAuthCredentialsReturnsUnauthorized() {
        String invalidBasic = "Basic " + Base64.getEncoder().encodeToString("admin:WrongPassword!".getBytes(StandardCharsets.UTF_8));
        ResponseEntity<InternalAuthController.AuthValidationResponse> res = authController.validate(invalidBasic);
        assertEquals(HttpStatus.UNAUTHORIZED, res.getStatusCode());
        assertNotNull(res.getBody());
        assertFalse(res.getBody().authenticated());
    }

    @Test
    void testMalformattedBasicAuthReturnsUnauthorized() {
        String malformatted = "Basic " + Base64.getEncoder().encodeToString("badformatno-colon".getBytes(StandardCharsets.UTF_8));
        ResponseEntity<InternalAuthController.AuthValidationResponse> res = authController.validate(malformatted);
        assertEquals(HttpStatus.UNAUTHORIZED, res.getStatusCode());
        assertFalse(res.getBody().authenticated());
    }
}
