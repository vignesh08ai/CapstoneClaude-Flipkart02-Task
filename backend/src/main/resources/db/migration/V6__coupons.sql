-- V6: coupons (task T15a, decisions D-30 to D-33). New table and one new nullable column: safe for a rolling deploy.
--
-- Money is BIGINT paise (D-7). A coupon is a percentage or a flat amount (FR-2.6). The usage count is only
-- raised when an order is placed (T23), never when a coupon is applied to a cart.
CREATE TABLE coupon (
    id                 BIGSERIAL PRIMARY KEY,
    -- Typed by the shopper; matched without regard to upper or lower case (unique index below).
    code               VARCHAR(40)  NOT NULL CHECK (code = btrim(code) AND length(code) >= 1),
    description        VARCHAR(200) NOT NULL DEFAULT '',
    type               VARCHAR(10)  NOT NULL CHECK (type IN ('PERCENT', 'FLAT')),
    -- PERCENT: whole percent 1 to 100. FLAT: amount in paise.
    value              BIGINT       NOT NULL CHECK (value > 0),
    -- Cap on a PERCENT discount, in paise. NULL means no cap. Not used for FLAT.
    max_discount_paise BIGINT       CHECK (max_discount_paise > 0),
    -- Items value (after product discounts, before delivery) the cart needs to reach. 0 means no minimum.
    min_order_paise    BIGINT       NOT NULL DEFAULT 0 CHECK (min_order_paise >= 0),
    valid_from         TIMESTAMPTZ  NOT NULL,
    valid_to           TIMESTAMPTZ  NOT NULL,
    -- How many orders may use the coupon. NULL means unlimited.
    usage_limit        INT          CHECK (usage_limit > 0),
    used_count         INT          NOT NULL DEFAULT 0 CHECK (used_count >= 0),
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT coupon_percent_range CHECK (type <> 'PERCENT' OR value <= 100),
    CONSTRAINT coupon_cap_only_percent CHECK (type = 'PERCENT' OR max_discount_paise IS NULL),
    CONSTRAINT coupon_window CHECK (valid_from < valid_to)
);

CREATE UNIQUE INDEX uq_coupon_code_ci ON coupon (lower(code));

-- One coupon per cart. If the coupon row is ever deleted the cart simply loses it.
ALTER TABLE cart ADD COLUMN coupon_id BIGINT REFERENCES coupon (id) ON DELETE SET NULL;
