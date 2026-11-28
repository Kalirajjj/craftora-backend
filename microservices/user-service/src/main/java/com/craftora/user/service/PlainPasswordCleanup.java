package com.craftora.user.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * One-time security cleanup. Earlier versions stored every admin password in plain text in the
 * users.plain_password column. This removes that column on startup (it is a no-op once gone).
 */
@Component
public class PlainPasswordCleanup {
    private static final Logger log = LoggerFactory.getLogger(PlainPasswordCleanup.class);
    private final JdbcTemplate jdbc;

    public PlainPasswordCleanup(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void dropPlainPasswordColumn() {
        try {
            jdbc.execute("ALTER TABLE IF EXISTS users DROP COLUMN IF EXISTS plain_password");
            log.info("Ensured users.plain_password column is removed.");
        } catch (Exception ex) {
            log.error("Could not drop users.plain_password - remove it manually: {}", ex.getMessage());
        }
    }
}
