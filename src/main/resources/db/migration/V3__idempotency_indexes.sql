CREATE TABLE idempotency_keys (
    user_id BIGINT NOT NULL REFERENCES users (id),
    operation VARCHAR(32) NOT NULL,
    request_key VARCHAR(128) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    reservation_id UUID REFERENCES reservations (id),
    error_code VARCHAR(32),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (user_id, operation, request_key),
    CHECK (reservation_id IS NULL OR error_code IS NULL)
);

CREATE INDEX reservations_pending_expiration_idx ON reservations (expires_at, id) WHERE status = 'PENDING';
CREATE INDEX reservations_user_created_idx ON reservations (user_id, created_at DESC, id DESC);
CREATE INDEX reservations_event_created_idx ON reservations (event_id, created_at DESC, id DESC);
CREATE INDEX events_open_starts_idx ON events (starts_at, id) WHERE status = 'OPEN';
