package com.craftora.gateway;

import com.craftora.gateway.service.GatewayRouterService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class ApiGatewaySecurityTests {

    @Autowired
    private GatewayRouterService routerService;

    @Test
    void testPublicRouteClassification() {
        assertEquals(GatewayRouterService.RouteCategory.PUBLIC,
                routerService.classifyRoute("POST", "/api/customer/auth/login"));
        assertEquals(GatewayRouterService.RouteCategory.PUBLIC,
                routerService.classifyRoute("POST", "/api/customer/auth/register"));
        assertEquals(GatewayRouterService.RouteCategory.PUBLIC,
                routerService.classifyRoute("GET", "/api/products"));
        assertEquals(GatewayRouterService.RouteCategory.PUBLIC,
                routerService.classifyRoute("GET", "/api/products/42"));
        assertEquals(GatewayRouterService.RouteCategory.PUBLIC,
                routerService.classifyRoute("GET", "/uploads/hero.png"));
        assertEquals(GatewayRouterService.RouteCategory.PUBLIC,
                routerService.classifyRoute("POST", "/api/contact"));
        assertEquals(GatewayRouterService.RouteCategory.PUBLIC,
                routerService.classifyRoute("OPTIONS", "/api/customer/cart"));
    }

    @Test
    void testAdminRouteClassification() {
        assertEquals(GatewayRouterService.RouteCategory.ADMIN,
                routerService.classifyRoute("GET", "/api/admin/orders"));
        assertEquals(GatewayRouterService.RouteCategory.ADMIN,
                routerService.classifyRoute("PATCH", "/api/admin/orders/1"));
        assertEquals(GatewayRouterService.RouteCategory.ADMIN,
                routerService.classifyRoute("POST", "/api/products"));
        assertEquals(GatewayRouterService.RouteCategory.ADMIN,
                routerService.classifyRoute("PUT", "/api/products/10"));
        assertEquals(GatewayRouterService.RouteCategory.ADMIN,
                routerService.classifyRoute("DELETE", "/api/products/10"));
        assertEquals(GatewayRouterService.RouteCategory.ADMIN,
                routerService.classifyRoute("POST", "/api/inventory/stock"));
    }

    @Test
    void testCustomerRouteClassification() {
        assertEquals(GatewayRouterService.RouteCategory.CUSTOMER,
                routerService.classifyRoute("GET", "/api/customer/cart"));
        assertEquals(GatewayRouterService.RouteCategory.CUSTOMER,
                routerService.classifyRoute("POST", "/api/customer/cart"));
        assertEquals(GatewayRouterService.RouteCategory.CUSTOMER,
                routerService.classifyRoute("GET", "/api/orders/customer"));
        assertEquals(GatewayRouterService.RouteCategory.CUSTOMER,
                routerService.classifyRoute("POST", "/api/payments/process"));
    }

    @Test
    void testInternalOnlyRouteClassification() {
        assertEquals(GatewayRouterService.RouteCategory.INTERNAL_ONLY,
                routerService.classifyRoute("POST", "/api/orders/1/confirm-payment"));
        assertEquals(GatewayRouterService.RouteCategory.INTERNAL_ONLY,
                routerService.classifyRoute("POST", "/api/orders/42/fail-payment"));
        assertEquals(GatewayRouterService.RouteCategory.INTERNAL_ONLY,
                routerService.classifyRoute("POST", "/api/orders/100/expire"));
        assertEquals(GatewayRouterService.RouteCategory.INTERNAL_ONLY,
                routerService.classifyRoute("POST", "/api/orders/100/expire/"));
    }

    @Test
    void testForbiddenClientHeadersConfigured() {
        assertTrue(GatewayRouterService.CLIENT_FORBIDDEN_HEADERS.contains("x-user-id"));
        assertTrue(GatewayRouterService.CLIENT_FORBIDDEN_HEADERS.contains("x-user-email"));
        assertTrue(GatewayRouterService.CLIENT_FORBIDDEN_HEADERS.contains("x-user-role"));
        assertTrue(GatewayRouterService.CLIENT_FORBIDDEN_HEADERS.contains("x-gateway-auth"));
        assertTrue(GatewayRouterService.CLIENT_FORBIDDEN_HEADERS.contains("x-internal-token"));
        assertTrue(GatewayRouterService.CLIENT_FORBIDDEN_HEADERS.contains("x-internal-secret"));
    }

    @Test
    void testProxyRequestBlocksInternalOnlyRouteWith403Forbidden() throws Exception {
        org.springframework.mock.web.MockHttpServletRequest request = new org.springframework.mock.web.MockHttpServletRequest();
        request.setMethod("POST");
        request.setRequestURI("/api/orders/123/confirm-payment");
        // Even if client presents customer or admin auth header
        request.addHeader("Authorization", "Bearer fake-token");
        request.addHeader("X-Internal-Token", "malicious-secret");

        org.springframework.mock.web.MockHttpServletResponse response = new org.springframework.mock.web.MockHttpServletResponse();

        routerService.proxyRequest(request, response);

        assertEquals(403, response.getStatus());
        assertTrue(response.getContentAsString().contains("Internal-only resource cannot be invoked directly"));
    }

    @Test
    void testDownstreamCorsHeadersStrippingConfigured() {
        assertTrue(GatewayRouterService.CORS_HEADERS.contains("access-control-allow-origin"));
        assertTrue(GatewayRouterService.CORS_HEADERS.contains("access-control-allow-credentials"));
        assertTrue(GatewayRouterService.CORS_HEADERS.contains("access-control-allow-headers"));
        assertTrue(GatewayRouterService.CORS_HEADERS.contains("access-control-allow-methods"));
    }
}
