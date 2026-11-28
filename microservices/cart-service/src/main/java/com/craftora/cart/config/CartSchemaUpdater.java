package com.craftora.cart.config;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Runs once at startup (safe to repeat). The cart used to allow only one line per
 * product + colour. Personalised products need one line per set of customization values,
 * so this replaces the old unique constraint with one that includes customization_key.
 * Hibernate (ddl-auto=update) adds new columns but never drops or changes constraints.
 */
@Component
public class CartSchemaUpdater {
    private static final Logger log = LoggerFactory.getLogger(CartSchemaUpdater.class);
    private final JdbcTemplate jdbc;

    public CartSchemaUpdater(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void updateCartLineUniqueness() {
        try {
            jdbc.update("UPDATE customer_cart_items SET customization_key = '' WHERE customization_key IS NULL");
            List<String> oldConstraints = jdbc.queryForList(
                    "SELECT conname FROM pg_constraint WHERE conrelid = 'customer_cart_items'::regclass "
                            + "AND contype = 'u' AND conname <> 'uq_cart_line'",
                    String.class);
            for (String name : oldConstraints) {
                jdbc.execute("ALTER TABLE customer_cart_items DROP CONSTRAINT \"" + name.replace("\"", "") + "\"");
                log.info("Dropped old cart unique constraint {}", name);
            }
            jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS uq_cart_line ON customer_cart_items "
                    + "(customer_id, product_id, selected_color, customization_key)");
        } catch (Exception ex) {
            log.error("Could not update cart line uniqueness: {}", ex.getMessage());
        }
    }
}
