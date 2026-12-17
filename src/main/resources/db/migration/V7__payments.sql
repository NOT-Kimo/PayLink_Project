CREATE TABLE bill_inquiries (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    customer_account_id UUID NOT NULL REFERENCES accounts (id) ON DELETE RESTRICT,
    initiated_by_account_id UUID NOT NULL REFERENCES accounts (id) ON DELETE RESTRICT,
    service_id UUID NOT NULL REFERENCES biller_services (id) ON DELETE RESTRICT,
    input_values JSONB NOT NULL,
    status VARCHAR(16) NOT NULL,
    biller_reference VARCHAR(120),
    bill_amount NUMERIC(19,2),
    fee_amount NUMERIC(19,2),
    total_amount NUMERIC(19,2),
    error_code VARCHAR(80),
    expires_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (status IN ('QUOTED', 'FAILED')),
    CHECK (jsonb_typeof(input_values) = 'object'),
    CHECK (biller_reference IS NULL OR btrim(biller_reference) <> ''),
    CHECK (
        (status = 'QUOTED'
            AND bill_amount IS NOT NULL AND fee_amount IS NOT NULL
            AND total_amount IS NOT NULL AND expires_at IS NOT NULL
            AND error_code IS NULL)
        OR
        (status = 'FAILED'
            AND bill_amount IS NULL AND fee_amount IS NULL
            AND total_amount IS NULL AND expires_at IS NULL
            AND error_code IS NOT NULL AND btrim(error_code) <> '')
    ),
    CHECK (bill_amount IS NULL OR (bill_amount > 0 AND bill_amount <> 'NaN'::numeric)),
    CHECK (fee_amount IS NULL OR (fee_amount >= 0 AND fee_amount <> 'NaN'::numeric)),
    CHECK (total_amount IS NULL OR (total_amount > 0 AND total_amount <> 'NaN'::numeric)),
    CHECK (bill_amount IS NULL OR fee_amount IS NULL OR total_amount IS NULL
           OR total_amount = bill_amount + fee_amount)
);

CREATE INDEX bill_inquiries_customer_idx ON bill_inquiries (customer_account_id, created_at DESC);
CREATE INDEX bill_inquiries_expires_idx ON bill_inquiries (expires_at);

CREATE TABLE payments (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    reference VARCHAR(80) NOT NULL UNIQUE,
    customer_account_id UUID NOT NULL REFERENCES accounts (id) ON DELETE RESTRICT,
    initiated_by_account_id UUID NOT NULL REFERENCES accounts (id) ON DELETE RESTRICT,
    funding_wallet_id UUID NOT NULL REFERENCES wallets (id) ON DELETE RESTRICT,
    service_id UUID NOT NULL REFERENCES biller_services (id) ON DELETE RESTRICT,
    bill_inquiry_id UUID REFERENCES bill_inquiries (id) ON DELETE RESTRICT,
    input_values JSONB NOT NULL,
    fee_rule_id UUID REFERENCES fee_rules (id) ON DELETE RESTRICT,
    promotion_rule_id UUID REFERENCES fee_rules (id) ON DELETE RESTRICT,
    bill_amount NUMERIC(19,2) NOT NULL,
    fee_amount NUMERIC(19,2) NOT NULL,
    total_amount NUMERIC(19,2) NOT NULL,
    commission_agent_account_id UUID REFERENCES accounts (id) ON DELETE RESTRICT,
    commission_rate NUMERIC(9,6),
    commission_amount NUMERIC(19,2),
    commission_transaction_id UUID UNIQUE REFERENCES ledger_transactions (id) ON DELETE RESTRICT,
    commission_credited_at TIMESTAMPTZ,
    status VARCHAR(16) NOT NULL,
    biller_reference VARCHAR(120),
    failure_code VARCHAR(80),
    failure_reason TEXT,
    query_retry_count INTEGER NOT NULL DEFAULT 0,
    next_query_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finalized_at TIMESTAMPTZ,
    CHECK (btrim(reference) <> ''),
    CHECK (status IN ('Initiated', 'FundsHeld', 'SentToBiller', 'Completed', 'Failed',
                      'Unknown', 'Rejected', 'Refunded')),
    CHECK (jsonb_typeof(input_values) = 'object'),
    CHECK (bill_amount > 0 AND fee_amount >= 0 AND total_amount > 0),
    CHECK (bill_amount <> 'NaN'::numeric AND fee_amount <> 'NaN'::numeric
           AND total_amount <> 'NaN'::numeric),
    CHECK (total_amount = bill_amount + fee_amount),
    CHECK (query_retry_count >= 0 AND version >= 0),
    CHECK (biller_reference IS NULL OR btrim(biller_reference) <> ''),
    CHECK (failure_code IS NULL OR btrim(failure_code) <> ''),
    CHECK (
        (commission_agent_account_id IS NULL
            AND commission_rate IS NULL AND commission_amount IS NULL
            AND commission_transaction_id IS NULL AND commission_credited_at IS NULL)
        OR
        (commission_agent_account_id IS NOT NULL
            AND commission_rate IS NOT NULL AND commission_rate >= 0 AND commission_rate <= 1
            AND commission_amount IS NOT NULL AND commission_amount >= 0
            AND (commission_transaction_id IS NULL) = (commission_credited_at IS NULL)
            AND commission_amount = ROUND(fee_amount * commission_rate, 2)
            AND (commission_amount > 0
                OR (commission_transaction_id IS NULL AND commission_credited_at IS NULL)))
    ),
    CHECK (commission_rate IS NULL OR commission_rate <> 'NaN'::numeric),
    CHECK (commission_amount IS NULL OR commission_amount <> 'NaN'::numeric)
);

CREATE INDEX payments_customer_created_idx ON payments (customer_account_id, created_at);
CREATE INDEX payments_bill_inquiry_idx ON payments (bill_inquiry_id);
CREATE INDEX payments_status_idx ON payments (status);

CREATE TABLE payment_status_history (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    payment_id UUID NOT NULL REFERENCES payments (id) ON DELETE RESTRICT,
    actor_account_id UUID REFERENCES accounts (id) ON DELETE RESTRICT,
    sequence_number INTEGER NOT NULL CHECK (sequence_number > 0),
    previous_state VARCHAR(16),
    new_state VARCHAR(16) NOT NULL,
    event VARCHAR(80) NOT NULL CHECK (btrim(event) <> ''),
    reason TEXT,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (payment_id, sequence_number),
    CHECK (previous_state IS NULL OR previous_state IN
        ('Initiated', 'FundsHeld', 'SentToBiller', 'Completed', 'Failed',
         'Unknown', 'Rejected', 'Refunded')),
    CHECK (new_state IN
        ('Initiated', 'FundsHeld', 'SentToBiller', 'Completed', 'Failed',
         'Unknown', 'Rejected', 'Refunded')),
    CHECK (previous_state IS NULL OR previous_state <> new_state),
    CHECK ((sequence_number = 1) = (previous_state IS NULL)),
    CHECK (sequence_number <> 1 OR new_state = 'Initiated')
);

CREATE FUNCTION reject_payment_status_history_mutation() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'payment_status_history is append-only';
END;
$$;

CREATE TRIGGER payment_status_history_append_only
    BEFORE UPDATE OR DELETE ON payment_status_history
    FOR EACH ROW EXECUTE FUNCTION reject_payment_status_history_mutation();
