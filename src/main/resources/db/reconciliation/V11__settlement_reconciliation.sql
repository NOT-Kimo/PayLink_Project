CREATE TABLE settlement_files (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    biller_id UUID NOT NULL REFERENCES billers (id) ON DELETE RESTRICT,
    file_name TEXT NOT NULL CHECK (btrim(file_name) <> ''),
    content_hash VARCHAR(64) NOT NULL CHECK (content_hash ~ '^[0-9a-f]{64}$'),
    settlement_date DATE NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('PROCESSED', 'REJECTED')),
    received_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    processed_at TIMESTAMPTZ,
    error_code VARCHAR(80),
    CONSTRAINT settlement_files_biller_hash_unique UNIQUE (biller_id, content_hash),
    CONSTRAINT settlement_files_outcome_check CHECK (
        (status = 'PROCESSED' AND processed_at IS NOT NULL AND error_code IS NULL)
        OR (status = 'REJECTED' AND processed_at IS NOT NULL AND error_code IS NOT NULL)
    )
);

CREATE TABLE settlement_records (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    settlement_file_id UUID NOT NULL REFERENCES settlement_files (id) ON DELETE RESTRICT,
    -- V7 payments is not on main yet; the deferred FK is attached once payments exists.
    payment_id UUID,
    row_number INTEGER NOT NULL CHECK (row_number > 0),
    payment_reference VARCHAR(80),
    biller_reference VARCHAR(120),
    amount NUMERIC(19,2) NOT NULL CHECK (amount > 0),
    external_status VARCHAR(40) NOT NULL CHECK (external_status IN ('SUCCESS', 'FAILED')),
    normalized_status VARCHAR(16) NOT NULL CHECK (normalized_status IN ('CONFIRMED', 'REFUSED')),
    normalized_data JSONB,
    CONSTRAINT settlement_records_row_unique UNIQUE (settlement_file_id, row_number),
    CONSTRAINT settlement_records_reference_check CHECK (
        payment_reference IS NOT NULL OR biller_reference IS NOT NULL
    )
);

CREATE TABLE reconciliation_discrepancies (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    settlement_file_id UUID NOT NULL REFERENCES settlement_files (id) ON DELETE RESTRICT,
    settlement_record_id UUID REFERENCES settlement_records (id) ON DELETE RESTRICT,
    -- V7 payments is not on main yet; the deferred FK is attached once payments exists.
    payment_id UUID,
    resolved_by_account_id UUID REFERENCES accounts (id) ON DELETE RESTRICT,
    payment_reference_snapshot VARCHAR(80),
    biller_reference_snapshot VARCHAR(120),
    discrepancy_type VARCHAR(32) NOT NULL CHECK (discrepancy_type IN (
        'STATUS_MISMATCH',
        'AMOUNT_MISMATCH',
        'MISSING_LOCAL_PAYMENT',
        'MISSING_IN_SETTLEMENT',
        'RESOLUTION_CONFLICT'
    )),
    local_status_snapshot VARCHAR(16),
    biller_status_snapshot VARCHAR(16),
    local_amount_snapshot NUMERIC(19,2),
    biller_amount_snapshot NUMERIC(19,2),
    status VARCHAR(16) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'RESOLVED')),
    resolution_note TEXT,
    detected_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    resolved_at TIMESTAMPTZ,
    CONSTRAINT reconciliation_discrepancies_unique UNIQUE NULLS NOT DISTINCT
        (settlement_file_id, settlement_record_id, payment_id, discrepancy_type),
    CONSTRAINT reconciliation_discrepancies_reference_check CHECK (
        settlement_record_id IS NOT NULL OR payment_id IS NOT NULL
    )
);

CREATE UNIQUE INDEX settlement_records_payment_reference_unique
    ON settlement_records (settlement_file_id, payment_reference)
    WHERE payment_reference IS NOT NULL;
CREATE INDEX settlement_files_biller_date_idx
    ON settlement_files (biller_id, settlement_date);
CREATE INDEX settlement_records_file_idx
    ON settlement_records (settlement_file_id);
CREATE INDEX reconciliation_discrepancies_file_idx
    ON reconciliation_discrepancies (settlement_file_id);
CREATE INDEX reconciliation_discrepancies_payment_idx
    ON reconciliation_discrepancies (payment_id);
