-- Per-variant images (FR-1.5). product_image.variant_id already exists (V2): NULL means "shared by all
-- variants", a value means "shown only when that variant is chosen". The search view must keep using the
-- shared images only, otherwise a product's search thumbnail could become one variant's picture.
-- Same columns as before, so CREATE OR REPLACE is enough and the old application version still works.
CREATE OR REPLACE VIEW product_summary AS
SELECT p.id,
       p.category_id,
       p.brand_id,
       p.seller_id,
       p.title,
       p.description,
       p.avg_rating,
       p.rating_count,
       p.created_at,
       a.min_price_paise,
       a.max_price_paise,
       a.total_stock,
       m.mrp_paise,
       img.url AS image_url
FROM product p
JOIN LATERAL (
    SELECT min(v.price_paise)              AS min_price_paise,
           max(v.price_paise)              AS max_price_paise,
           COALESCE(sum(i.available), 0)   AS total_stock
    FROM variant v
    LEFT JOIN inventory i ON i.variant_id = v.id
    WHERE v.product_id = p.id
) a ON a.min_price_paise IS NOT NULL
LEFT JOIN LATERAL (
    SELECT v.mrp_paise FROM variant v
    WHERE v.product_id = p.id
    ORDER BY v.price_paise, v.id
    LIMIT 1
) m ON true
LEFT JOIN LATERAL (
    SELECT pi.url FROM product_image pi
    WHERE pi.product_id = p.id AND pi.variant_id IS NULL
    ORDER BY pi.position, pi.id
    LIMIT 1
) img ON true;

CREATE INDEX idx_product_image_variant ON product_image (variant_id) WHERE variant_id IS NOT NULL;
