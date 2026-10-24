package com.craftora.gateway;

import com.craftora.gateway.service.GatewayRouterService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class ApiGatewayApplicationTests {

    @Autowired
    private GatewayRouterService routerService;

    @Test
    void contextLoads() {
        assertNotNull(routerService, "GatewayRouterService should be loaded into context.");
    }

    @Test
    void testRouteResolution() {
        assertEquals("http://localhost:8081", routerService.resolveTargetBaseUrl("/api/customer/auth/login"));
        assertEquals("http://localhost:8081", routerService.resolveTargetBaseUrl("/api/customer/profile"));
        assertEquals("http://localhost:8081", routerService.resolveTargetBaseUrl("/api/admin/users"));
        assertEquals("http://localhost:8081", routerService.resolveTargetBaseUrl("/api/admin/session"));

        assertEquals("http://localhost:8082", routerService.resolveTargetBaseUrl("/api/products"));
        assertEquals("http://localhost:8082", routerService.resolveTargetBaseUrl("/api/reviews/1/helpful"));
        assertEquals("http://localhost:8082", routerService.resolveTargetBaseUrl("/uploads/image.png"));

        assertEquals("http://localhost:8083", routerService.resolveTargetBaseUrl("/api/customer/cart"));

        assertEquals("http://localhost:8084", routerService.resolveTargetBaseUrl("/api/custom-requests"));
        assertEquals("http://localhost:8084", routerService.resolveTargetBaseUrl("/api/contact"));
        assertEquals("http://localhost:8084", routerService.resolveTargetBaseUrl("/api/customer/quotes"));
        assertEquals("http://localhost:8084", routerService.resolveTargetBaseUrl("/api/orders"));
    }
}
