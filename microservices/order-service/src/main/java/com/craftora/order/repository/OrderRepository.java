package com.craftora.order.repository;

import com.craftora.order.model.Order;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface OrderRepository extends JpaRepository<Order, Long> {
    List<Order> findAllByCustomerEmailIgnoreCaseOrderByCreatedAtDesc(String customerEmail);
    /** "My orders": leaves out orders from an account the customer deleted. */
    List<Order> findAllByCustomerEmailIgnoreCaseAndAccountDeletedAtIsNullOrderByCreatedAtDesc(String customerEmail);
    /** Orders placed with this phone number (stored as 10 digits), from any account. */
    List<Order> findAllByCustomerPhone(String customerPhone);
    List<Order> findAllByOrderByCreatedAtDesc();
    java.util.Optional<Order> findByIdempotencyKey(String idempotencyKey);
    java.util.Optional<Order> findByPaymentOrderId(String paymentOrderId);
}
