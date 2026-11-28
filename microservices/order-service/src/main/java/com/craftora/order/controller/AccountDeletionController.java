package com.craftora.order.controller;

import com.craftora.order.model.CustomQuoteRequest;
import com.craftora.order.model.Order;
import com.craftora.order.model.OrderStatus;
import com.craftora.order.model.QuoteStatus;
import com.craftora.order.repository.CustomQuoteRequestRepository;
import com.craftora.order.repository.OrderRepository;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/**
 * Customer account deletion, order side.
 * A customer can delete their account only when nothing is still in progress:
 * no paid / COD order waiting to be printed, shipped or refunded, and no open custom print request.
 */
@RestController
@RequestMapping("/api")
public class AccountDeletionController {
    private static final Logger log = LoggerFactory.getLogger(AccountDeletionController.class);

    /** Orders in these states are still being handled, so the account can't be deleted yet. */
    private static final Set<String> IN_PROGRESS = Set.of(
            OrderStatus.PAYMENT_PROCESSING, OrderStatus.CONFIRMED, OrderStatus.PRINTING,
            OrderStatus.SHIPPED, OrderStatus.UNFULFILLABLE_REFUND_REQUIRED);

    private final OrderRepository orders;
    private final CustomQuoteRequestRepository quotes;

    public AccountDeletionController(OrderRepository orders, CustomQuoteRequestRepository quotes) {
        this.orders = orders;
        this.quotes = quotes;
    }

    public record OpenOrder(Long id, String status) {}
    public record OpenQuote(String referenceCode, String status) {}
    public record DeletionCheck(boolean canDelete, List<OpenOrder> openOrders, List<OpenQuote> openQuotes) {}

    /** Customer: can I delete my account? (shown in the delete-account popup) */
    @GetMapping("/customer/orders/deletion-check")
    public DeletionCheck check(@RequestHeader(value = "X-User-Email", required = false) String email,
                               @RequestHeader(value = "X-User-Id", required = false) Long accountId) {
        if (email == null || email.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in again.");
        }
        return evaluate(email, accountId);
    }

    /**
     * Called by user-service just before it deletes the account (internal token required;
     * the gateway never forwards /internal/ paths). Re-checks, then removes the order history
     * from the customer's view. Orders stay on record for the shop's accounts.
     */
    @PostMapping("/internal/account-deletion")
    @Transactional
    public ResponseEntity<?> apply(@RequestBody Map<String, Object> body) {
        String email = body == null ? null : String.valueOf(body.getOrDefault("email", "")).trim();
        Long accountId = null;
        Object id = body == null ? null : body.get("accountId");
        if (id instanceof Number n) accountId = n.longValue();
        if (email == null || email.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Email is required."));
        }
        DeletionCheck check = evaluate(email, accountId);
        if (!check.canDelete()) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(check);
        }
        LocalDateTime now = LocalDateTime.now();
        List<Order> mine = orders.findAllByCustomerEmailIgnoreCaseOrderByCreatedAtDesc(email);
        for (Order o : mine) {
            if (o.getAccountDeletedAt() == null) o.setAccountDeletedAt(now);
        }
        orders.saveAll(mine);
        log.info("Account deletion: hid {} order(s) for {}", mine.size(), email.toLowerCase(Locale.ROOT));
        return ResponseEntity.ok(check);
    }

    private DeletionCheck evaluate(String email, Long accountId) {
        List<OpenOrder> openOrders = new ArrayList<>();
        for (Order o : orders.findAllByCustomerEmailIgnoreCaseOrderByCreatedAtDesc(email)) {
            String status = o.getOrderStatus() == null ? "" : o.getOrderStatus().toUpperCase(Locale.ROOT);
            if (o.getAccountDeletedAt() == null && IN_PROGRESS.contains(status)) {
                openOrders.add(new OpenOrder(o.getId(), status));
            }
        }
        List<OpenQuote> openQuotes = new ArrayList<>();
        List<CustomQuoteRequest> myQuotes = new ArrayList<>();
        if (accountId != null) myQuotes.addAll(quotes.findAllByCustomerAccountIdAndDeletedFalseOrderByCreatedAtDesc(accountId));
        myQuotes.addAll(quotes.findAllByEmailIgnoreCaseAndCustomerAccountIdIsNull(email));
        for (CustomQuoteRequest q : myQuotes) {
            if (!q.isDeleted() && q.getStatus() != null && q.getStatus() != QuoteStatus.COMPLETED) {
                openQuotes.add(new OpenQuote(q.getReferenceCode(), q.getStatus().name()));
            }
        }
        return new DeletionCheck(openOrders.isEmpty() && openQuotes.isEmpty(), openOrders, openQuotes);
    }
}
