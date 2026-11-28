-- Update stock_reservations_status_check constraint
ALTER TABLE IF EXISTS stock_reservations DROP CONSTRAINT IF EXISTS stock_reservations_status_check;
ALTER TABLE IF EXISTS stock_reservations ADD CONSTRAINT stock_reservations_status_check CHECK (status IN ('RESERVED', 'COMMITTED', 'CONFIRMED', 'RELEASED', 'EXPIRED', 'RESTOCKED'));

-- Partial unique index ensuring at most one active reservation per order and product
CREATE UNIQUE INDEX IF NOT EXISTS uq_active_reservation_order_product
ON stock_reservations (order_id, product_id)
WHERE status IN ('RESERVED', 'COMMITTED', 'CONFIRMED');
