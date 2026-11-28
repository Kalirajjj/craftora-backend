package com.craftora.user.service;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Signs in requests carrying a valid admin session token ("Bearer adm_..."). */
@Component
public class AdminSessionFilter extends OncePerRequestFilter {
    private final AdminSessionService adminSessions;

    public AdminSessionFilter(AdminSessionService adminSessions) {
        this.adminSessions = adminSessions;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String token = AdminSessionService.bearerToken(request.getHeader("Authorization"));
        if (token != null && SecurityContextHolder.getContext().getAuthentication() == null) {
            adminSessions.resolve(token).ifPresent(admin -> SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(admin.getUsername(), null,
                            List.of(new SimpleGrantedAuthority("ROLE_ADMIN")))));
        }
        chain.doFilter(request, response);
    }
}
