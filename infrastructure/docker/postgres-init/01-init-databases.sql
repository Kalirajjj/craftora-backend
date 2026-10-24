-- 01-init-databases.sql
-- Create microservice databases
CREATE DATABASE craftora_users;
CREATE DATABASE craftora_products;
CREATE DATABASE craftora_cart;
CREATE DATABASE craftora_orders;
CREATE DATABASE craftora_payments;
CREATE DATABASE craftora_inventory;

-- Create service-specific least-privilege users
CREATE USER craftora_users_user WITH ENCRYPTED PASSWORD 'users_pass_dev';
CREATE USER craftora_products_user WITH ENCRYPTED PASSWORD 'products_pass_dev';
CREATE USER craftora_cart_user WITH ENCRYPTED PASSWORD 'cart_pass_dev';
CREATE USER craftora_orders_user WITH ENCRYPTED PASSWORD 'orders_pass_dev';
CREATE USER craftora_payments_user WITH ENCRYPTED PASSWORD 'payments_pass_dev';
CREATE USER craftora_inventory_user WITH ENCRYPTED PASSWORD 'inventory_pass_dev';

-- Assign database ownership to each service's user
ALTER DATABASE craftora_users OWNER TO craftora_users_user;
ALTER DATABASE craftora_products OWNER TO craftora_products_user;
ALTER DATABASE craftora_cart OWNER TO craftora_cart_user;
ALTER DATABASE craftora_orders OWNER TO craftora_orders_user;
ALTER DATABASE craftora_payments OWNER TO craftora_payments_user;
ALTER DATABASE craftora_inventory OWNER TO craftora_inventory_user;

-- Grant permissions
GRANT ALL PRIVILEGES ON DATABASE craftora_users TO craftora_users_user;
GRANT ALL PRIVILEGES ON DATABASE craftora_products TO craftora_products_user;
GRANT ALL PRIVILEGES ON DATABASE craftora_cart TO craftora_cart_user;
GRANT ALL PRIVILEGES ON DATABASE craftora_orders TO craftora_orders_user;
GRANT ALL PRIVILEGES ON DATABASE craftora_payments TO craftora_payments_user;
GRANT ALL PRIVILEGES ON DATABASE craftora_inventory TO craftora_inventory_user;
