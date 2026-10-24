package com.craftora.payment.repository;

import com.craftora.payment.model.PaymentOutbox;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface PaymentOutboxRepository extends JpaRepository<PaymentOutbox, Long> {

    Optional<PaymentOutbox> findByEventId(String eventId);

    List<PaymentOutbox> findByAggregateId(String aggregateId);

    @Query(value = """
        SELECT * FROM payment_outbox
        WHERE (status = 'PENDING' AND next_attempt_at <= :now)
           OR (status = 'PROCESSING' AND lock_expires_at <= :now)
        ORDER BY id ASC
        LIMIT :limit
        FOR UPDATE SKIP LOCKED
        """, nativeQuery = true)
    List<PaymentOutbox> claimPendingEventsForUpdate(@Param("now") LocalDateTime now, @Param("limit") int limit);
}
