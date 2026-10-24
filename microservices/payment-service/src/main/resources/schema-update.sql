-- Schema updates for Payment Integration & Idempotent Webhooks (Phase 3)
ALTER TABLE IF EXISTS payment_transactions ADD COLUMN IF NOT EXISTS payment_order_id VARCHAR(100);
ALTER TABLE IF EXISTS payment_transactions ADD COLUMN IF NOT EXISTS provider VARCHAR(50) DEFAULT 'RAZORPAY';

CREATE INDEX IF NOT EXISTS idx_payment_transactions_payment_order_id ON payment_transactions(payment_order_id);
CREATE INDEX IF NOT EXISTS idx_payment_transactions_order_id ON payment_transactions(order_id);

CREATE TABLE IF NOT EXISTS payment_events (
    id BIGSERIAL PRIMARY KEY,
    event_id VARCHAR(100) NOT NULL UNIQUE,
    event_type VARCHAR(50) NOT NULL,
    payment_reference VARCHAR(100),
    order_id BIGINT,
    payload TEXT,
    status VARCHAR(30) NOT NULL,
    processed_at TIMESTAMP NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_payment_events_event_id ON payment_events(event_id);

-- Phase 4: Payment Outbox & Uniqueness Hardening
CREATE UNIQUE INDEX IF NOT EXISTS uq_payment_transactions_payment_order_id ON payment_transactions(payment_order_id) WHERE payment_order_id IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uq_payment_transactions_pending_order_id ON payment_transactions(order_id) WHERE status = 'PENDING';

CREATE TABLE IF NOT EXISTS payment_outbox (
    id BIGSERIAL PRIMARY KEY,
    event_id VARCHAR(100) NOT NULL UNIQUE,
    event_type VARCHAR(50) NOT NULL,
    aggregate_id VARCHAR(100) NOT NULL,
    payload TEXT NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    attempts INT NOT NULL DEFAULT 0,
    max_attempts INT NOT NULL DEFAULT 5,
    last_error TEXT,
    locked_at TIMESTAMP,
    lock_expires_at TIMESTAMP,
    next_attempt_at TIMESTAMP NOT NULL DEFAULT NOW(),
    created_at TIMESTAMP NOT NULL DEFAULT NOW(),
    processed_at TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_payment_outbox_claim 
ON payment_outbox (status, next_attempt_at, lock_expires_at);
CREATE INDEX IF NOT EXISTS idx_payment_outbox_aggregate 
ON payment_outbox (aggregate_id);
