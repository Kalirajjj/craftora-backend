package com.craftora.order.repository;

import com.craftora.order.model.OrderOutbox;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface OrderOutboxRepository extends JpaRepository<OrderOutbox, Long> {

    Optional<OrderOutbox> findByEventId(String eventId);

    List<OrderOutbox> findByAggregateId(String aggregateId);

    @Query(value = """
        SELECT * FROM order_outbox
        WHERE (status = 'PENDING' AND next_attempt_at <= :now)
           OR (status = 'PROCESSING' AND lock_expires_at <= :now)
        ORDER BY id ASC
        LIMIT :limit
        FOR UPDATE SKIP LOCKED
        """, nativeQuery = true)
    List<OrderOutbox> claimPendingEventsForUpdate(@Param("now") LocalDateTime now, @Param("limit") int limit);
}
