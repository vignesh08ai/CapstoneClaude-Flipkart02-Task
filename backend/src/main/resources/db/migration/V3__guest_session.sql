-- V3: guest sessions (task T07, decision D-17). New table only, safe for a rolling deploy.
--
-- There are no user accounts. A visitor gets a random session token in a cookie; the cart and the
-- orders placed from it belong to this session. The token itself is never stored, only its SHA-256
-- hash, so a database leak does not let anyone take over a live session.
CREATE TABLE guest_session (
    id           UUID        PRIMARY KEY,
    token_hash   BYTEA       NOT NULL UNIQUE,
    -- Shown to the browser once and sent back in the X-CSRF-Token header on state-changing requests.
    csrf_token   VARCHAR(64) NOT NULL,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at   TIMESTAMPTZ NOT NULL
);

-- The daily cleanup job finds expired sessions by this column.
CREATE INDEX idx_guest_session_expires ON guest_session (expires_at);
