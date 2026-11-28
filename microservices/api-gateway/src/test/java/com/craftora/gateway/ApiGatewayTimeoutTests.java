package com.craftora.gateway;

import com.craftora.gateway.service.GatewayRouterService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.lang.reflect.Field;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest
class ApiGatewayTimeoutTests {

    @Autowired
    private GatewayRouterService routerService;

    @Test
    void test1_httpClientConnectTimeoutConfigured() throws Exception {
        Field clientField = GatewayRouterService.class.getDeclaredField("httpClient");
        clientField.setAccessible(true);
        HttpClient client = (HttpClient) clientField.get(routerService);

        assertNotNull(client);
        assertTrue(client.connectTimeout().isPresent());
        assertEquals(Duration.ofSeconds(3), client.connectTimeout().get(),
                "API Gateway HttpClient connect timeout must be configured to 3 seconds");
    }

    @Test
    void test2_downstreamTimeout_returns504GatewayTimeout() throws Exception {
        GatewayRouterService testRouter = new GatewayRouterService(
                "http://localhost:8081",
                "http://localhost:8082",
                "http://localhost:8083",
                "http://localhost:8084",
                "http://localhost:8085",
                "http://localhost:8086",
                new com.craftora.gateway.config.InternalServiceSecret("test-only-internal-secret-not-for-production")
        );

        HttpClient mockClient = mock(HttpClient.class);
        when(mockClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new HttpTimeoutException("Downstream read timed out after 5 seconds"));

        Field clientField = GatewayRouterService.class.getDeclaredField("httpClient");
        clientField.setAccessible(true);
        clientField.set(testRouter, mockClient);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/products");
        MockHttpServletResponse response = new MockHttpServletResponse();

        testRouter.proxyRequest(request, response);

        assertEquals(504, response.getStatus(), "Gateway must return HTTP 504 on downstream timeout");
        assertTrue(response.getContentAsString().contains("Gateway Timeout"),
                "Response body must indicate gateway timeout");
    }
}
