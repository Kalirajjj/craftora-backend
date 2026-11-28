package com.craftora.user.controller;

import com.craftora.user.model.AdminUser;
import com.craftora.user.repository.AdminUserRepository;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service-to-service only. The gateway blocks every /internal/ path, and InternalAuthFilter
 * rejects calls without the shared internal token, so only Craftora services can read this list.
 */
@RestController
@RequestMapping("/api/internal/admin-notifications")
public class AdminNotificationController {

    private final AdminUserRepository users;

    public AdminNotificationController(AdminUserRepository users) {
        this.users = users;
    }

    /** Email addresses of enabled admins who switched on "new order" emails. */
    @GetMapping("/new-order-emails")
    public NotificationEmails newOrderEmails() {
        List<String> emails = users.findAllByEnabledTrueAndEmailIsNotNull().stream()
                .filter(AdminUser::isNotifyNewOrders)
                .map(AdminUser::getEmail)
                .filter(email -> !email.isBlank())
                .distinct()
                .toList();
        return new NotificationEmails(emails);
    }

    public record NotificationEmails(List<String> emails) {}
}
