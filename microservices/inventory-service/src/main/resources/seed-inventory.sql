-- Idempotent inventory seed script for curated products (IDs 15-26)
INSERT INTO inventory_items (product_id, available_stock, reserved_stock, reorder_threshold, updated_at)
VALUES
(15, 50, 0, 10, NOW()),
(16, 50, 0, 10, NOW()),
(17, 50, 0, 10, NOW()),
(18, 50, 0, 10, NOW()),
(19, 50, 0, 10, NOW()),
(20, 50, 0, 10, NOW()),
(21, 50, 0, 10, NOW()),
(22, 50, 0, 10, NOW()),
(23, 50, 0, 10, NOW()),
(24, 50, 0, 10, NOW()),
(25, 50, 0, 10, NOW()),
(26, 50, 0, 10, NOW())
ON CONFLICT (product_id) DO NOTHING;
