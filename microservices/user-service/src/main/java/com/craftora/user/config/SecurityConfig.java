package com.craftora.user.config;

import com.craftora.user.service.AdminSessionFilter;
import com.craftora.user.service.CustomerSessionFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final CustomerSessionFilter customerSessionFilter;
    private final AdminSessionFilter adminSessionFilter;

    public SecurityConfig(CustomerSessionFilter customerSessionFilter, AdminSessionFilter adminSessionFilter) {
        this.customerSessionFilter = customerSessionFilter;
        this.adminSessionFilter = adminSessionFilter;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .cors(Customizer.withDefaults())
            .csrf(csrf -> csrf.disable())
            .sessionManagement(session -> session
                    .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                    .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                    .requestMatchers(
                            "/api/customer/auth/register",
                            "/api/customer/auth/login",
                            "/api/customer/auth/verify",
                            "/api/customer/auth/registration-info",
                            "/api/customer/auth/complete-registration",
                            "/api/customer/auth/resend-verification",
                            "/api/customer/auth/forgot-password",
                            "/api/customer/auth/reset-password",
                            "/api/internal/auth/**",
                            "/api/internal/admin-notifications/**"
                    ).permitAll()
                    .requestMatchers("/api/customer/**").hasRole("CUSTOMER")
                    .requestMatchers(HttpMethod.POST, "/api/admin/session").permitAll()
                    .requestMatchers(HttpMethod.DELETE, "/api/admin/session").permitAll()
                    .requestMatchers(HttpMethod.GET, "/api/admin/session").hasRole("ADMIN")
                    .requestMatchers("/api/admin/users", "/api/admin/users/**").hasRole("ADMIN")
                    .requestMatchers("/api/**").denyAll()
                    .anyRequest().permitAll());

        // Admins and customers both use session tokens; HTTP Basic (password on every request) is gone.
        http.addFilterBefore(adminSessionFilter, UsernamePasswordAuthenticationFilter.class);
        http.addFilterBefore(customerSessionFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /** static: lets other beans (e.g. AdminSessionService, used by the security filters) get it without a circular dependency. */
    @Bean
    static PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
