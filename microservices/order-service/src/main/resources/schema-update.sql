-- Schema updates for Order-to-Payment Lifecycle (Phase 3)
ALTER TABLE IF EXISTS orders ADD COLUMN IF NOT EXISTS payment_order_id VARCHAR(100);
ALTER TABLE IF EXISTS orders ADD COLUMN IF NOT EXISTS payment_transaction_id VARCHAR(100);
ALTER TABLE IF EXISTS orders ADD COLUMN IF NOT EXISTS reservation_ids VARCHAR(500);
ALTER TABLE IF EXISTS orders ADD COLUMN IF NOT EXISTS idempotency_key VARCHAR(128);
ALTER TABLE IF EXISTS orders ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP;

CREATE UNIQUE INDEX IF NOT EXISTS uq_orders_idempotency_key ON orders(idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_orders_payment_order_id ON orders(payment_order_id);

CREATE TABLE IF NOT EXISTS checkout_idempotency (
    idempotency_key VARCHAR(128) PRIMARY KEY,
    order_id BIGINT NOT NULL,
    status_code INT NOT NULL,
    response_body TEXT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);

-- Phase 4: Order Outbox for Reliable Downstream Consistency
CREATE TABLE IF NOT EXISTS order_outbox (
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

CREATE INDEX IF NOT EXISTS idx_order_outbox_claim 
ON order_outbox (status, next_attempt_at, lock_expires_at);
CREATE INDEX IF NOT EXISTS idx_order_outbox_aggregate 
ON order_outbox (aggregate_id);
