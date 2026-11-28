package com.craftora.inventory.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Keeps the stock_reservations status CHECK constraint in step with the ReservationStatus enum.
 * Hibernate's ddl-auto=update never updates CHECK constraints, and schema-update.sql is only run
 * by hand, so the new RESTOCKED status would otherwise be rejected on existing databases.
 */
@Component
public class InventorySchemaUpdater {
    private static final Logger log = LoggerFactory.getLogger(InventorySchemaUpdater.class);
    private final JdbcTemplate jdbc;

    public InventorySchemaUpdater(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void updateStatusConstraint() {
        try {
            jdbc.execute("ALTER TABLE IF EXISTS stock_reservations DROP CONSTRAINT IF EXISTS stock_reservations_status_check");
            jdbc.execute("ALTER TABLE IF EXISTS stock_reservations ADD CONSTRAINT stock_reservations_status_check "
                    + "CHECK (status IN ('RESERVED', 'COMMITTED', 'CONFIRMED', 'RELEASED', 'EXPIRED', 'RESTOCKED'))");
            log.info("stock_reservations status constraint is up to date.");
        } catch (Exception ex) {
            log.error("Could not update stock_reservations status constraint: {}", ex.getMessage());
        }
    }
}
