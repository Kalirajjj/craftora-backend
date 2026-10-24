package com.craftora.order.repository;

import com.craftora.order.model.Order;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface OrderRepository extends JpaRepository<Order, Long> {
    List<Order> findAllByCustomerEmailIgnoreCaseOrderByCreatedAtDesc(String customerEmail);
    List<Order> findAllByOrderByCreatedAtDesc();
    java.util.Optional<Order> findByIdempotencyKey(String idempotencyKey);
    java.util.Optional<Order> findByPaymentOrderId(String paymentOrderId);
}
