package com.craftora.order.repository;

import com.craftora.order.model.CheckoutIdempotency;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface CheckoutIdempotencyRepository extends JpaRepository<CheckoutIdempotency, String> {
    Optional<CheckoutIdempotency> findByIdempotencyKey(String idempotencyKey);
}
