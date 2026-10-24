package com.craftora.gateway.controller;

import com.craftora.gateway.service.GatewayRouterService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class GatewayController {

    private final GatewayRouterService routerService;

    public GatewayController(GatewayRouterService routerService) {
        this.routerService = routerService;
    }

    @RequestMapping(value = {"/api/**", "/uploads/**"})
    public void forward(HttpServletRequest request, HttpServletResponse response) throws Exception {
        routerService.proxyRequest(request, response);
    }
}
