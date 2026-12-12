CREATE TABLE wallet_topups (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    wallet_id UUID NOT NULL REFERENCES wallets (id) ON DELETE RESTRICT,
    initiated_by_account_id UUID NOT NULL REFERENCES accounts (id) ON DELETE RESTRICT,
    completed_transaction_id UUID UNIQUE,
    method VARCHAR(24) NOT NULL CHECK (btrim(method) <> ''),
    external_reference VARCHAR(120),
    amount NUMERIC(19,2) NOT NULL CHECK (amount > 0),
    status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING', 'COMPLETED', 'DECLINED', 'FAILED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMPTZ
);

CREATE TABLE ledger_transactions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    payment_id UUID,
    topup_id UUID REFERENCES wallet_topups (id) ON DELETE RESTRICT,
    operation_key VARCHAR(160) NOT NULL UNIQUE CHECK (btrim(operation_key) <> ''),
    operation_type VARCHAR(32) NOT NULL CHECK (btrim(operation_type) <> ''),
    currency CHAR(3) NOT NULL DEFAULT 'EGP' CHECK (currency = 'EGP'),
    description TEXT,
    posted_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

ALTER TABLE wallet_topups
    ADD CONSTRAINT wallet_topups_completed_transaction_fk
    FOREIGN KEY (completed_transaction_id)
    REFERENCES ledger_transactions (id)
    ON DELETE RESTRICT;

CREATE TABLE ledger_entries (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    transaction_id UUID NOT NULL REFERENCES ledger_transactions (id) ON DELETE RESTRICT,
    ledger_account_id UUID NOT NULL REFERENCES ledger_accounts (id) ON DELETE RESTRICT,
    line_number INTEGER NOT NULL CHECK (line_number > 0),
    entry_side VARCHAR(6) NOT NULL CHECK (entry_side IN ('DEBIT', 'CREDIT')),
    amount NUMERIC(19,2) NOT NULL CHECK (amount > 0),
    UNIQUE (transaction_id, line_number)
);

CREATE TABLE wallet_holds (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    wallet_id UUID NOT NULL REFERENCES wallets (id) ON DELETE RESTRICT,
    payment_id UUID NOT NULL UNIQUE,
    hold_transaction_id UUID NOT NULL UNIQUE REFERENCES ledger_transactions (id) ON DELETE RESTRICT,
    resolution_transaction_id UUID UNIQUE REFERENCES ledger_transactions (id) ON DELETE RESTRICT,
    amount NUMERIC(19,2) NOT NULL CHECK (amount > 0),
    status VARCHAR(16) NOT NULL CHECK (status IN ('HELD', 'CAPTURED', 'RELEASED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    resolved_at TIMESTAMPTZ
);

CREATE TABLE audit_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_account_id UUID REFERENCES accounts (id) ON DELETE RESTRICT,
    ledger_transaction_id UUID REFERENCES ledger_transactions (id) ON DELETE RESTRICT,
    actor_type VARCHAR(16) NOT NULL CHECK (btrim(actor_type) <> ''),
    action VARCHAR(80) NOT NULL CHECK (btrim(action) <> ''),
    subject_type VARCHAR(40) NOT NULL CHECK (btrim(subject_type) <> ''),
    subject_id UUID,
    reason TEXT,
    correlation_id VARCHAR(120),
    metadata JSONB,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE idempotency_records (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    initiator_account_id UUID NOT NULL REFERENCES accounts (id) ON DELETE RESTRICT,
    operation VARCHAR(80) NOT NULL CHECK (btrim(operation) <> ''),
    idempotency_key VARCHAR(160) NOT NULL CHECK (btrim(idempotency_key) <> ''),
    request_hash VARCHAR(128) NOT NULL CHECK (btrim(request_hash) <> ''),
    status VARCHAR(16) NOT NULL CHECK (status IN ('CLAIMED', 'COMPLETED')),
    response_status INTEGER CHECK (response_status IS NULL OR response_status BETWEEN 100 AND 599),
    response_body TEXT,
    payment_id UUID,
    topup_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at TIMESTAMPTZ,
    UNIQUE (initiator_account_id, operation, idempotency_key)
);

CREATE INDEX audit_events_action_idx ON audit_events (action);
CREATE INDEX audit_events_subject_idx ON audit_events (subject_type, subject_id);
CREATE INDEX audit_events_correlation_idx ON audit_events (correlation_id);
CREATE INDEX idempotency_records_lookup_idx
    ON idempotency_records (initiator_account_id, operation, idempotency_key);
