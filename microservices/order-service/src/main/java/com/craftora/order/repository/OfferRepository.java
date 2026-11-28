package com.craftora.order.repository;

import com.craftora.order.model.Offer;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OfferRepository extends JpaRepository<Offer, Long> {
    Optional<Offer> findByCodeIgnoreCase(String code);
    List<Offer> findAllByActiveTrueOrderByCreatedAtDesc();
    List<Offer> findAllByOrderByCreatedAtDesc();
    boolean existsByCodeIgnoreCase(String code);
}
