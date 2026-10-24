package com.craftora.inventory.repository;

import com.craftora.inventory.model.ReservationStatus;
import com.craftora.inventory.model.StockReservation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface StockReservationRepository extends JpaRepository<StockReservation, Long> {
    List<StockReservation> findByOrderId(Long orderId);
    List<StockReservation> findByProductId(Long productId);
    List<StockReservation> findByOrderIdAndProductId(Long orderId, Long productId);
    List<StockReservation> findByStatusAndExpiresAtBefore(ReservationStatus status, LocalDateTime dateTime);
}
