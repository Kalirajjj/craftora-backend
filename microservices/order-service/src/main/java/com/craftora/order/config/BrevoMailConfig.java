package com.craftora.order.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.mail.javamail.JavaMailSender;

/**
 * Uses Brevo's HTTPS email API when the BREVO_API_KEY environment variable is set (Railway).
 * Spring Boot's SMTP sender backs off automatically because a JavaMailSender bean already exists.
 * Without BREVO_API_KEY (local development) nothing here is created and SMTP is used as before.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "brevo", name = "api-key")
public class BrevoMailConfig {

    @Bean
    @Primary
    public JavaMailSender brevoApiMailSender(
            @Value("${brevo.api-key}") String apiKey,
            @Value("${brevo.api-url:https://api.brevo.com/v3/smtp/email}") String apiUrl) {
        return new BrevoApiMailSender(apiKey, apiUrl);
    }
}
