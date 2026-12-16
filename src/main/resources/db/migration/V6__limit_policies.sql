CREATE TABLE limit_policies (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    verification_level VARCHAR(16) NOT NULL,
    min_payment NUMERIC(19,2) NOT NULL,
    max_payment NUMERIC(19,2) NOT NULL,
    daily_payment_limit NUMERIC(19,2) NOT NULL,
    velocity_max_payments INTEGER NOT NULL,
    velocity_window_seconds INTEGER NOT NULL,
    velocity_block_seconds INTEGER NOT NULL,
    effective_from TIMESTAMPTZ NOT NULL,
    effective_to TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (verification_level IN ('BASIC', 'VERIFIED')),
    CHECK (min_payment > 0 AND max_payment > 0 AND daily_payment_limit > 0),
    CHECK (min_payment <= max_payment),
    CHECK (min_payment <> 'NaN'::numeric AND max_payment <> 'NaN'::numeric
           AND daily_payment_limit <> 'NaN'::numeric),
    CHECK (velocity_max_payments > 0 AND velocity_window_seconds > 0 AND velocity_block_seconds > 0),
    CHECK (isfinite(effective_from) AND (effective_to IS NULL OR (isfinite(effective_to) AND effective_from < effective_to))),
    UNIQUE (verification_level, effective_from),
    EXCLUDE USING gist (verification_level WITH =, tstzrange(effective_from, effective_to, '[)') WITH &&)
);

INSERT INTO limit_policies (verification_level, min_payment, max_payment, daily_payment_limit,
    velocity_max_payments, velocity_window_seconds, velocity_block_seconds, effective_from, effective_to)
VALUES ('BASIC',    5.00, 10000.00,  5000.00, 5, 60, 600, '1970-01-01 00:00:00+00', NULL),
       ('VERIFIED', 5.00, 10000.00, 30000.00, 5, 60, 600, '1970-01-01 00:00:00+00', NULL);
