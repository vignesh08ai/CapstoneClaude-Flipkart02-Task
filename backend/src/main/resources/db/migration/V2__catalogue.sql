-- V2: catalogue (task T09). New tables only, so this is safe for a rolling deploy.
-- Money is BIGINT paise (decision D-7). Returns are per category (decision D-10).

CREATE EXTENSION IF NOT EXISTS pg_trgm;

CREATE TABLE category (
    id                 SMALLSERIAL PRIMARY KEY,
    slug               VARCHAR(40)  NOT NULL UNIQUE,
    name               VARCHAR(80)  NOT NULL,
    -- Days after delivery; 0 means the item cannot be returned (FR-5.2, FR-5.3).
    return_window_days INT          NOT NULL CHECK (return_window_days >= 0)
);

INSERT INTO category (slug, name, return_window_days) VALUES
    ('fashion',               'Fashion',                15),
    ('electronics',           'Electronics',            10),
    ('mobiles',               'Mobiles',                 7),
    ('home-furniture',        'Home & Furniture',       10),
    ('books',                 'Books',                   7),
    ('beauty-personal-care',  'Beauty & Personal Care',  7),
    ('grocery-perishables',   'Grocery & Perishables',   0);

CREATE TABLE brand (
    id   SERIAL PRIMARY KEY,
    name VARCHAR(80) NOT NULL UNIQUE
);

CREATE TABLE seller (
    id   SERIAL PRIMARY KEY,
    name VARCHAR(120) NOT NULL UNIQUE
);

CREATE TABLE product (
    id           BIGSERIAL PRIMARY KEY,
    -- Stable key from the import file, so re-importing updates instead of duplicating.
    external_ref VARCHAR(40)  NOT NULL UNIQUE,
    category_id  SMALLINT     NOT NULL REFERENCES category (id),
    brand_id     INT          NOT NULL REFERENCES brand (id),
    seller_id    INT          NOT NULL REFERENCES seller (id),
    title        VARCHAR(200) NOT NULL,
    description  TEXT         NOT NULL DEFAULT '',
    -- Ordered list: [{"name": "Fabric", "value": "Cotton"}, ...]
    specs        JSONB        NOT NULL DEFAULT '[]'::jsonb,
    avg_rating   NUMERIC(2,1) NOT NULL DEFAULT 0 CHECK (avg_rating BETWEEN 0 AND 5),
    rating_count INT          NOT NULL DEFAULT 0 CHECK (rating_count >= 0),
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE product_translation (
    product_id  BIGINT       NOT NULL REFERENCES product (id) ON DELETE CASCADE,
    locale      VARCHAR(5)   NOT NULL,
    title       VARCHAR(200) NOT NULL,
    description TEXT         NOT NULL DEFAULT '',
    PRIMARY KEY (product_id, locale)
);

CREATE TABLE variant (
    id          BIGSERIAL PRIMARY KEY,
    product_id  BIGINT      NOT NULL REFERENCES product (id) ON DELETE CASCADE,
    sku         VARCHAR(60) NOT NULL UNIQUE,
    size        VARCHAR(30),
    colour      VARCHAR(30),
    mrp_paise   BIGINT      NOT NULL CHECK (mrp_paise > 0),
    price_paise BIGINT      NOT NULL CHECK (price_paise > 0),
    CONSTRAINT variant_price_not_above_mrp CHECK (price_paise <= mrp_paise)
);

CREATE TABLE inventory (
    variant_id BIGINT PRIMARY KEY REFERENCES variant (id) ON DELETE CASCADE,
    -- Last line of defence against overselling (NFR-2); the order flow also guards with a conditional UPDATE.
    available  INT NOT NULL CHECK (available >= 0),
    version    INT NOT NULL DEFAULT 0
);

CREATE TABLE product_image (
    id         BIGSERIAL PRIMARY KEY,
    product_id BIGINT       NOT NULL REFERENCES product (id) ON DELETE CASCADE,
    variant_id BIGINT       REFERENCES variant (id) ON DELETE CASCADE,
    url        TEXT         NOT NULL,
    alt        VARCHAR(200) NOT NULL DEFAULT '',
    position   INT          NOT NULL DEFAULT 0
);

CREATE INDEX idx_product_category      ON product (category_id);
CREATE INDEX idx_product_brand         ON product (brand_id);
CREATE INDEX idx_product_rating        ON product (avg_rating);
CREATE INDEX idx_variant_product       ON variant (product_id);
CREATE INDEX idx_product_image_product ON product_image (product_id, position);

-- Trigram indexes make "contains" and prefix search fast and work for Hindi text too.
CREATE INDEX idx_product_title_trgm     ON product             USING gin (title gin_trgm_ops);
CREATE INDEX idx_brand_name_trgm        ON brand               USING gin (name gin_trgm_ops);
CREATE INDEX idx_translation_title_trgm ON product_translation USING gin (title gin_trgm_ops);

-- One row per sellable product with its price range, stock and first image.
-- Products without variants are not sellable and do not appear.
CREATE VIEW product_summary AS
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
    WHERE pi.product_id = p.id
    ORDER BY pi.position, pi.id
    LIMIT 1
) img ON true;
