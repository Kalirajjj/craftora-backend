package com.craftora.craftora_backend.controller;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import com.craftora.craftora_backend.model.ContactMessage;
import com.craftora.craftora_backend.repository.ContactMessageRepository;

@RestController
@RequestMapping("/api")
public class ContactMessageController {

    private final ContactMessageRepository messageRepository;

    public ContactMessageController(ContactMessageRepository messageRepository) {
        this.messageRepository = messageRepository;
    }

    // Public contact submission
    @PostMapping("/contact")
    public ResponseEntity<Map<String, Object>> submitContactMessage(@RequestBody ContactSubmissionRequest request) {
        if (request.name() == null || request.name().trim().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Name is required.");
        }
        if (request.email() == null || !request.email().contains("@") || request.email().trim().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A valid email address is required.");
        }
        if (request.message() == null || request.message().trim().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message content is required.");
        }

        String phone = request.phone() == null ? "" : request.phone().trim();
        ContactMessage contactMessage = new ContactMessage(
                request.name().trim(),
                request.email().trim().toLowerCase(),
                phone,
                request.message().trim()
        );

        ContactMessage saved = messageRepository.save(contactMessage);

        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "success", true,
                "message", "Your message has been sent successfully. We will get back to you shortly.",
                "id", saved.getId()
        ));
    }

    // Admin: List messages with filter (ALL, UNREAD, READ) and summary counts
    @GetMapping("/admin/messages")
    public MessagesListResponse getAdminMessages(@RequestParam(defaultValue = "ALL") String filter) {
        List<ContactMessage> list;
        String normalizedFilter = filter.toUpperCase();

        if ("UNREAD".equals(normalizedFilter)) {
            list = messageRepository.findByIsReadOrderByCreatedAtDesc(false);
        } else if ("READ".equals(normalizedFilter)) {
            list = messageRepository.findByIsReadOrderByCreatedAtDesc(true);
        } else {
            list = messageRepository.findAllByOrderByCreatedAtDesc();
        }

        long unreadCount = messageRepository.countByIsRead(false);
        long readCount = messageRepository.countByIsRead(true);
        long totalCount = unreadCount + readCount;

        return new MessagesListResponse(list, totalCount, unreadCount, readCount);
    }

    // Admin: Toggle or set read status
    @PatchMapping("/admin/messages/{id}/read")
    public ResponseEntity<ContactMessage> updateReadStatus(
            @PathVariable Long id,
            @RequestBody(required = false) Map<String, Boolean> body) {
        ContactMessage message = messageRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found."));

        boolean isRead = true;
        if (body != null && body.containsKey("isRead")) {
            isRead = body.get("isRead");
        }

        message.setRead(isRead);
        ContactMessage updated = messageRepository.save(message);
        return ResponseEntity.ok(updated);
    }

    // Admin: Delete customer message
    @DeleteMapping("/admin/messages/{id}")
    public ResponseEntity<Void> deleteMessage(@PathVariable Long id) {
        if (!messageRepository.existsById(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found.");
        }
        messageRepository.deleteById(id);
        return ResponseEntity.noContent().build();
    }

    public record ContactSubmissionRequest(String name, String email, String phone, String message) {}

    public record MessagesListResponse(
            List<ContactMessage> messages,
            long totalCount,
            long unreadCount,
            long readCount
    ) {}
}
