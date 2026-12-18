CREATE TABLE outbox_events (
    id UUID PRIMARY KEY,
    event_key VARCHAR(200) NOT NULL UNIQUE CHECK (btrim(event_key) <> ''),
    type VARCHAR(80) NOT NULL CHECK (btrim(type) <> ''),
    schema_version INTEGER NOT NULL CHECK (schema_version > 0),
    routing_key VARCHAR(120) NOT NULL CHECK (btrim(routing_key) <> ''),
    occurred_at TIMESTAMPTZ NOT NULL,
    correlation_id VARCHAR(200) NOT NULL CHECK (btrim(correlation_id) <> ''),
    payload JSONB NOT NULL,
    attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    published_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX outbox_events_pending_idx
    ON outbox_events (next_attempt_at, occurred_at, id)
    WHERE published_at IS NULL;
