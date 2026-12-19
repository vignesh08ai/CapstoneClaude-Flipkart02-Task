-- V7: orders (task T20, decisions D-36 to D-44). New tables only, safe for a rolling deploy.
--
-- Money is BIGINT paise (D-7). An order is split into one sub-order per seller (D-1); status, tracking and
-- cancelling belong to the sub-order. Prices, the coupon share and the return window are COPIED onto the order
-- line when the order is placed, so later catalogue, coupon or category changes never alter a past order (FR-5.2).
--
-- Personal data (name, phone, email, address) lives in the plain columns of "orders". It is NOT encrypted at the
-- column level; encryption at rest is a property of the database volume (T35, T37) and is a known gap (D-42).
-- No card number, UPI id or any other payment credential is stored anywhere: only the method and the outcome.
--
-- The order must outlive the guest session that placed it (orders are kept 7 years, D-11), so the session
-- link is cleared, not cascaded, when the session is deleted.

CREATE TABLE orders (
    -- Internal key. Never shown to clients: a sequential number would let anyone walk through orders (D-36).
    id                    BIGSERIAL    PRIMARY KEY,
    -- What the customer sees and quotes: "SF-" and 12 random characters, 60 bits (D-36).
    public_id             VARCHAR(20)  NOT NULL UNIQUE CHECK (public_id ~ '^SF-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$'),
    guest_session_id      UUID         REFERENCES guest_session (id) ON DELETE SET NULL,
    -- FR-3.6: one order per (session, key). request_hash catches the same key used for a different request (F-10).
    idempotency_key       VARCHAR(64)  NOT NULL,
    request_hash          CHAR(64)     NOT NULL,
    contact_name          VARCHAR(80)  NOT NULL,
    contact_phone         VARCHAR(10)  NOT NULL,
    contact_email         VARCHAR(254) NOT NULL,
    address_line1         VARCHAR(120) NOT NULL,
    address_line2         VARCHAR(120),
    address_landmark      VARCHAR(80),
    address_city          VARCHAR(60)  NOT NULL,
    address_state         VARCHAR(60)  NOT NULL,
    -- Indian PIN code: six digits, the first not 0 (FR-3.1).
    address_pin           CHAR(6)      NOT NULL CHECK (address_pin ~ '^[1-9][0-9]{5}$'),
    payment_method        VARCHAR(4)   NOT NULL CHECK (payment_method IN ('UPI', 'CARD', 'COD')),
    -- The coupon used, copied (code) so the order still says what was applied if the coupon row is deleted.
    coupon_id             BIGINT       REFERENCES coupon (id) ON DELETE SET NULL,
    coupon_code           VARCHAR(40),
    mrp_total_paise       BIGINT       NOT NULL CHECK (mrp_total_paise >= 0),
    items_value_paise     BIGINT       NOT NULL CHECK (items_value_paise >= 0),
    coupon_discount_paise BIGINT       NOT NULL CHECK (coupon_discount_paise >= 0),
    delivery_paise        BIGINT       NOT NULL CHECK (delivery_paise >= 0),
    total_paise           BIGINT       NOT NULL CHECK (total_paise >= 0),
    placed_at             TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- The backstop for double submits: even if two requests with one key raced past the application checks,
-- the database refuses the second order.
CREATE UNIQUE INDEX uq_orders_session_key ON orders (guest_session_id, idempotency_key);
CREATE INDEX idx_orders_session ON orders (guest_session_id, placed_at DESC);

CREATE TABLE sub_order (
    id                    BIGSERIAL    PRIMARY KEY,
    order_id              BIGINT       NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    seller_id             INT          NOT NULL REFERENCES seller (id),
    seller_name           VARCHAR(120) NOT NULL,
    status                VARCHAR(20)  NOT NULL DEFAULT 'PLACED'
        CHECK (status IN ('PLACED', 'PACKED', 'SHIPPED', 'OUT_FOR_DELIVERY', 'DELIVERED', 'DELIVERY_FAILED', 'CANCELLED')),
    -- Optimistic lock for every status change (D-6, T26).
    version               INT          NOT NULL DEFAULT 0,
    items_value_paise     BIGINT       NOT NULL CHECK (items_value_paise >= 0),
    coupon_share_paise    BIGINT       NOT NULL CHECK (coupon_share_paise >= 0),
    delivery_charge_paise BIGINT       NOT NULL CHECK (delivery_charge_paise >= 0),
    -- items value - coupon share + delivery: what this shipment costs (and what a refund of all of it would be).
    total_paise           BIGINT       NOT NULL CHECK (total_paise >= 0),
    delivered_at          TIMESTAMPTZ,
    UNIQUE (order_id, seller_id)
);

CREATE TABLE order_line (
    id                 BIGSERIAL    PRIMARY KEY,
    sub_order_id       BIGINT       NOT NULL REFERENCES sub_order (id) ON DELETE CASCADE,
    variant_id         BIGINT       NOT NULL REFERENCES variant (id),
    product_id         BIGINT       NOT NULL,
    -- What the customer saw when ordering, copied so the order still reads the same if the catalogue changes.
    title              VARCHAR(200) NOT NULL,
    sku                VARCHAR(60)  NOT NULL,
    size               VARCHAR(30),
    colour             VARCHAR(30),
    image_url          TEXT,
    quantity           INT          NOT NULL CHECK (quantity > 0),
    unit_price_paise   BIGINT       NOT NULL CHECK (unit_price_paise >= 0),
    mrp_paise          BIGINT       NOT NULL CHECK (mrp_paise >= 0),
    line_price_paise   BIGINT       NOT NULL CHECK (line_price_paise >= 0),
    -- This line's share of the coupon discount (D-30). A refund of the line includes it (D-9).
    coupon_share_paise BIGINT       NOT NULL CHECK (coupon_share_paise >= 0),
    -- Copied from the category at placement (FR-5.2); 0 = not returnable (FR-5.3).
    return_window_days INT          NOT NULL CHECK (return_window_days >= 0)
);

CREATE INDEX idx_order_line_sub_order ON order_line (sub_order_id);
CREATE INDEX idx_order_line_variant ON order_line (variant_id);

-- One row per payment attempt. A successful attempt belongs to its order; a failed one has no order (the order
-- was never placed, FR-3.5) and is kept only as a record of the attempt, without any personal data.
CREATE TABLE payment_attempt (
    id               BIGSERIAL    PRIMARY KEY,
    order_id         BIGINT       REFERENCES orders (id) ON DELETE CASCADE,
    guest_session_id UUID         REFERENCES guest_session (id) ON DELETE SET NULL,
    method           VARCHAR(4)   NOT NULL CHECK (method IN ('UPI', 'CARD', 'COD')),
    state            VARCHAR(10)  NOT NULL CHECK (state IN ('PENDING', 'CAPTURED', 'FAILED', 'VOIDED', 'REFUNDED')),
    amount_paise     BIGINT       NOT NULL CHECK (amount_paise >= 0),
    -- The mock gateway's reference. Never a card number, UPI id or token.
    reference        VARCHAR(40),
    failure_code     VARCHAR(40),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_payment_attempt_order ON payment_attempt (order_id);

-- Status history of a shipment: the first row is written when the order is placed.
CREATE TABLE sub_order_status_event (
    id           BIGSERIAL   PRIMARY KEY,
    sub_order_id BIGINT      NOT NULL REFERENCES sub_order (id) ON DELETE CASCADE,
    status       VARCHAR(20) NOT NULL,
    occurred_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_status_event_sub_order ON sub_order_status_event (sub_order_id, occurred_at);
