CREATE TABLE biller_attempts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    payment_id UUID NOT NULL REFERENCES payments (id) ON DELETE RESTRICT,
    attempt_number INTEGER NOT NULL CHECK (attempt_number > 0),
    operation VARCHAR(24) NOT NULL CHECK (btrim(operation) <> ''),
    status VARCHAR(16) NOT NULL CHECK (btrim(status) <> ''),
    normalized_outcome VARCHAR(24)
        CHECK (normalized_outcome IS NULL OR normalized_outcome IN
            ('CONFIRMED', 'REFUSED', 'ACCEPTED', 'NO_FINAL_RESULT')),
    biller_reference VARCHAR(120),
    response_code VARCHAR(80),
    error_code VARCHAR(80),
    normalized_response JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    CONSTRAINT biller_attempts_payment_number_unique UNIQUE (payment_id, attempt_number),
    CHECK (biller_reference IS NULL OR btrim(biller_reference) <> ''),
    CHECK (response_code IS NULL OR btrim(response_code) <> ''),
    CHECK (error_code IS NULL OR btrim(error_code) <> ''),
    CHECK (normalized_response IS NULL OR jsonb_typeof(normalized_response) = 'object'),
    CHECK (finished_at IS NULL OR started_at IS NULL OR finished_at >= started_at)
);

CREATE TABLE callback_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    biller_id UUID NOT NULL REFERENCES billers (id) ON DELETE RESTRICT,
    payment_id UUID REFERENCES payments (id) ON DELETE RESTRICT,
    event_key VARCHAR(160) NOT NULL CHECK (btrim(event_key) <> ''),
    payment_reference VARCHAR(80) NOT NULL CHECK (btrim(payment_reference) <> ''),
    result VARCHAR(16) NOT NULL CHECK (result IN ('CONFIRMED', 'REFUSED')),
    processing_status VARCHAR(16) NOT NULL
        CHECK (processing_status IN ('PROCESSED', 'UNKNOWN', 'CONFLICT')),
    normalized_payload JSONB,
    duplicate_count INTEGER NOT NULL DEFAULT 0 CHECK (duplicate_count >= 0),
    first_received_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_received_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    processed_at TIMESTAMPTZ,
    CONSTRAINT callback_events_biller_event_unique UNIQUE (biller_id, event_key),
    CHECK (normalized_payload IS NULL OR jsonb_typeof(normalized_payload) = 'object'),
    CHECK (last_received_at >= first_received_at)
);

CREATE INDEX callback_events_payment_reference_idx ON callback_events (payment_reference);
