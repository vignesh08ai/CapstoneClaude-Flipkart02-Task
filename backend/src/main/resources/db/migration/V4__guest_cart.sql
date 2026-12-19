-- V4: guest cart (task T17, decisions D-24 and D-25). New tables only, safe for a rolling deploy.
--
-- A cart belongs to exactly one guest session (D-17) and is removed together with it: when the session
-- ends, or when the nightly cleanup deletes it after 30 days without a visit (FR-2.3). No separate
-- expiry is stored, so the cart can never outlive the session that owns it.
CREATE TABLE cart (
    -- One cart per session: the session id is the key.
    session_id UUID        PRIMARY KEY REFERENCES guest_session (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE cart_item (
    session_id UUID        NOT NULL REFERENCES cart (session_id) ON DELETE CASCADE,
    -- A variant that is deleted from the catalogue disappears from the cart.
    variant_id BIGINT      NOT NULL REFERENCES variant (id) ON DELETE CASCADE,
    -- The upper limit per line is enforced by the application (D-24); the database only guards against nonsense.
    quantity   INT         NOT NULL CHECK (quantity > 0),
    added_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- One line per variant: adding the same variant again changes the quantity, never adds a second line.
    PRIMARY KEY (session_id, variant_id)
);

CREATE INDEX idx_cart_item_variant ON cart_item (variant_id);
