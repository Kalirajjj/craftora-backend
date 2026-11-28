-- =========================================================================
-- Craftora 3D: V2 Migration - Cloudinary Asset Identifiers
-- Adds public asset identifier fields for products and gallery images
-- =========================================================================

-- 1. Add image_public_id to products table
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns 
        WHERE table_name = 'products' AND column_name = 'image_public_id'
    ) THEN
        ALTER TABLE products ADD COLUMN image_public_id VARCHAR(255);
    END IF;
END $$;

-- 2. Add public_id to product_images table
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns 
        WHERE table_name = 'product_images' AND column_name = 'public_id'
    ) THEN
        ALTER TABLE product_images ADD COLUMN public_id VARCHAR(255);
    END IF;
END $$;

-- 3. Create index for fast lookup by public_id
CREATE INDEX IF NOT EXISTS idx_products_image_public_id ON products(image_public_id);
CREATE INDEX IF NOT EXISTS idx_product_images_public_id ON product_images(public_id);
