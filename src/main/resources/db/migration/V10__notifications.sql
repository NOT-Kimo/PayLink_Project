CREATE TABLE notifications (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    template_code VARCHAR(80) NOT NULL CHECK (btrim(template_code) <> ''),
    recipient_account_id UUID NOT NULL REFERENCES accounts (id) ON DELETE RESTRICT,
    -- Phase 2 bridge until V7/V8 add the payments table and its foreign key.
    payment_reference VARCHAR(120),
    event_key VARCHAR(160) NOT NULL CHECK (btrim(event_key) <> ''),
    channel VARCHAR(8) NOT NULL CHECK (channel IN ('SMS', 'EMAIL', 'PUSH')),
    destination TEXT NOT NULL CHECK (btrim(destination) <> ''),
    rendered_subject TEXT,
    rendered_body TEXT NOT NULL CHECK (btrim(rendered_body) <> ''),
    status VARCHAR(24) NOT NULL
        CHECK (status IN ('PENDING', 'RETRY_PENDING', 'SENT', 'UNDELIVERED')),
    retry_count INTEGER NOT NULL DEFAULT 0 CHECK (retry_count >= 0),
    next_attempt_at TIMESTAMPTZ,
    last_attempt_at TIMESTAMPTZ,
    last_error_code VARCHAR(80),
    sent_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (event_key, recipient_account_id, channel)
);

CREATE INDEX notifications_unfinished_idx ON notifications (status, next_attempt_at);
CREATE INDEX notifications_payment_reference_idx ON notifications (payment_reference);
