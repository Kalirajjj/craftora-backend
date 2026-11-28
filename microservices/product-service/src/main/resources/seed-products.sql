-- Idempotent seed script for curated products with Cloudinary-ready asset identifiers
INSERT INTO products (name, slug, description, price, image_url, image_public_id, category, badge, rating, featured, dimensions, weight_grams, in_stock, created_at)
VALUES
('Astronaut Desk Sculpture', 'astronaut-desk-sculpture', 'Minimal futuristic astronaut sculpture designed for modern workspaces, featuring a reflective metallic visor and ultra-smooth matte finish.', 899.00, '/images/products/astronaut.svg', 'craftora/products/seed-astronaut-desk-sculpture', 'Desk Accessories', 'BESTSELLER', 4.8, true, '90 x 85 x 180 mm', 240, true, CURRENT_TIMESTAMP),
('Cyber Samurai Bust', 'cyber-samurai-bust', 'Intricate neo-Tokyo cybernetic warrior bust with high-detail crest horns, layered segmented armor plates, and precision ventilated visor.', 1499.00, '/images/products/cyber-samurai.svg', 'craftora/products/seed-cyber-samurai-bust', 'Characters', 'LIMITED', 4.9, true, '140 x 110 x 220 mm', 420, true, CURRENT_TIMESTAMP),
('Geometric Voronoi Table Lamp', 'geometric-voronoi-table-lamp', 'Algorithmic cellular Voronoi lamp casting organic shadow matrices. Accommodates standard warm ambient LED filaments.', 1850.00, '/images/products/voronoi-lamp.svg', 'craftora/products/seed-geometric-voronoi-table-lamp', 'Home Décor', 'FEATURED', 4.9, true, '160 x 160 x 260 mm', 380, true, CURRENT_TIMESTAMP),
('Artisan Articulated Crystal Dragon', 'artisan-articulated-crystal-dragon', 'Multi-segmented print-in-place articulated dragon with gemstone faceted scales, flexible fluid movement, and dual-color silk sheen.', 1299.00, '/images/products/crystal-dragon.svg', 'craftora/products/seed-artisan-articulated-crystal-dragon', 'Collectibles', 'BESTSELLER', 5.0, true, '450 x 60 x 40 mm', 310, true, CURRENT_TIMESTAMP),
('Architectural Bauhaus Pen Holder', 'architectural-bauhaus-pen-holder', 'Spiral lofted geometry optimized for high-end desk setups. Heavy weighted base provides rock-solid stability for pens and styluses.', 599.00, '/images/products/bauhaus-holder.svg', 'craftora/products/seed-architectural-bauhaus-pen-holder', 'Desk Accessories', 'NEW', 4.7, false, '100 x 100 x 110 mm', 180, true, CURRENT_TIMESTAMP),
('Minimalist Low-Poly Succulent Planter', 'minimalist-low-poly-succulent-planter', 'Multi-faceted modern geometric planter engineered with integrated internal drainage reservoir for desktop flora.', 749.00, '/images/products/succulent-planter.svg', 'craftora/products/seed-minimalist-low-poly-succulent-planter', 'Home Décor', 'POPULAR', 4.8, false, '110 x 110 x 95 mm', 260, true, CURRENT_TIMESTAMP),
('Custom Dual-Tone Monogram Keychain', 'custom-dual-tone-monogram-keychain', 'Personalized dual-extrusion monogram tag built with impact-resistant engineering thermoplastic and reinforced lanyard eyelet.', 249.00, '/images/products/custom-keychain.svg', 'craftora/products/seed-custom-dual-tone-monogram-keychain', 'Keychains', 'CUSTOM', 4.9, false, '60 x 25 x 6 mm', 25, true, CURRENT_TIMESTAMP),
('Futuristic Mecha Falcon Miniature', 'futuristic-mecha-falcon-miniature', 'Sharp-angled robotic bird of prey featuring swept geometric wings and mechanical feathers sculpted for miniature collectors.', 999.00, '/images/products/mecha-falcon.svg', 'craftora/products/seed-futuristic-mecha-falcon-miniature', 'Miniatures', 'NEW', 4.8, false, '120 x 95 x 110 mm', 140, true, CURRENT_TIMESTAMP),
('Personalized LED Lithophane Frame', 'personalized-led-lithophane-frame', 'Custom photo converted into microscopic 3D topographic relief, brought to life through backlit warm diffuse LED illumination.', 1699.00, '/images/products/lithophane-frame.svg', 'craftora/products/seed-personalized-led-lithophane-frame', 'Personalized', 'CUSTOM', 4.9, false, '180 x 50 x 150 mm', 350, true, CURRENT_TIMESTAMP),
('Levitating Geometric Planter Base', 'levitating-geometric-planter-base', 'Maglev suspension technology spins a faceted dodecahedron planter in mid-air. True conversation starter for futuristic interiors.', 2299.00, '/images/products/levitating-planter.svg', 'craftora/products/seed-levitating-geometric-planter-base', 'Home Décor', 'PREMIUM', 4.9, true, '130 x 130 x 140 mm', 550, true, CURRENT_TIMESTAMP),
('Gamer Headphone Stand & Dock', 'gamer-headphone-stand-dock', 'Ergonomic cantilevered cradle designed to eliminate headband tension, with integrated bottom cable channel and controller perch.', 1199.00, '/images/products/headphone-stand.svg', 'craftora/products/seed-gamer-headphone-stand-dock', 'Desk Accessories', 'POPULAR', 4.8, false, '150 x 140 x 280 mm', 480, true, CURRENT_TIMESTAMP),
('Custom Embossed Executive Nameplate', 'custom-embossed-executive-nameplate', 'Precision beveled desk prism featuring sharp metallic lettering, custom title embossing, and premium weighted base.', 799.00, '/images/products/executive-nameplate.svg', 'craftora/products/seed-custom-embossed-executive-nameplate', 'Personalized', 'CUSTOM', 4.9, false, '220 x 40 x 45 mm', 210, true, CURRENT_TIMESTAMP)
ON CONFLICT (slug) DO NOTHING;

-- Populate available colors
INSERT INTO product_available_colors (product_id, color)
SELECT p.id, c.color
FROM products p
JOIN (
  VALUES
  ('astronaut-desk-sculpture', 'Titanium White'),
  ('astronaut-desk-sculpture', 'Matte Black'),
  ('astronaut-desk-sculpture', 'Gold Visor'),
  ('cyber-samurai-bust', 'Cyberpunk Red'),
  ('cyber-samurai-bust', 'Obsidian Black'),
  ('cyber-samurai-bust', 'Neon Teal'),
  ('geometric-voronoi-table-lamp', 'Warm Amber'),
  ('geometric-voronoi-table-lamp', 'Arctic White'),
  ('geometric-voronoi-table-lamp', 'Emerald Green'),
  ('artisan-articulated-crystal-dragon', 'Mystic Purple/Gold'),
  ('artisan-articulated-crystal-dragon', 'Emerald/Blue'),
  ('artisan-articulated-crystal-dragon', 'Fire Opal'),
  ('architectural-bauhaus-pen-holder', 'Concrete Grey'),
  ('architectural-bauhaus-pen-holder', 'Midnight Navy'),
  ('architectural-bauhaus-pen-holder', 'Terracotta'),
  ('minimalist-low-poly-succulent-planter', 'Carrara Marble'),
  ('minimalist-low-poly-succulent-planter', 'Basalt Black'),
  ('minimalist-low-poly-succulent-planter', 'Sand Dune'),
  ('custom-dual-tone-monogram-keychain', 'Black / Neon Teal'),
  ('custom-dual-tone-monogram-keychain', 'White / Crimson'),
  ('custom-dual-tone-monogram-keychain', 'Navy / Gold'),
  ('futuristic-mecha-falcon-miniature', 'Slate Gray'),
  ('futuristic-mecha-falcon-miniature', 'Stealth Black'),
  ('futuristic-mecha-falcon-miniature', 'Chrome Primer'),
  ('personalized-led-lithophane-frame', 'Warm Wood / White'),
  ('personalized-led-lithophane-frame', 'Ebony / White'),
  ('levitating-geometric-planter-base', 'Matte Obsidian'),
  ('levitating-geometric-planter-base', 'Quartz White'),
  ('gamer-headphone-stand-dock', 'Stealth Carbon'),
  ('gamer-headphone-stand-dock', 'Cyber Teal'),
  ('gamer-headphone-stand-dock', 'Hyper Red'),
  ('custom-embossed-executive-nameplate', 'Gold / Matte Black'),
  ('custom-embossed-executive-nameplate', 'Silver / Navy'),
  ('custom-embossed-executive-nameplate', 'Rose Gold / White')
) AS c(slug, color) ON p.slug = c.slug
WHERE NOT EXISTS (
  SELECT 1 FROM product_available_colors pac WHERE pac.product_id = p.id AND pac.color = c.color
);

-- Populate primary image in product_images
INSERT INTO product_images (product_id, image_url, public_id, display_order)
SELECT p.id, p.image_url, p.image_public_id, 0
FROM products p
WHERE p.slug IN (
  'astronaut-desk-sculpture', 'cyber-samurai-bust', 'geometric-voronoi-table-lamp',
  'artisan-articulated-crystal-dragon', 'architectural-bauhaus-pen-holder',
  'minimalist-low-poly-succulent-planter', 'custom-dual-tone-monogram-keychain',
  'futuristic-mecha-falcon-miniature', 'personalized-led-lithophane-frame',
  'levitating-geometric-planter-base', 'gamer-headphone-stand-dock',
  'custom-embossed-executive-nameplate'
)
AND NOT EXISTS (
  SELECT 1 FROM product_images pi WHERE pi.product_id = p.id AND pi.image_url = p.image_url
);
