CREATE TABLE accounts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    account_type VARCHAR(16) NOT NULL CHECK (account_type IN ('CUSTOMER', 'AGENT', 'SUPPORT', 'ADMIN')),
    display_name VARCHAR(120) NOT NULL CHECK (btrim(display_name) <> ''),
    phone VARCHAR(20) UNIQUE,
    email VARCHAR(254) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL CHECK (btrim(password_hash) <> ''),
    verification_level VARCHAR(16) NOT NULL DEFAULT 'BASIC' CHECK (verification_level IN ('BASIC', 'VERIFIED')),
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'DISABLED')),
    is_blocked BOOLEAN NOT NULL DEFAULT FALSE,
    block_source VARCHAR(16),
    block_reason_code VARCHAR(80),
    block_reason TEXT,
    blocked_by_account_id UUID REFERENCES accounts (id) ON DELETE RESTRICT,
    blocked_at TIMESTAMPTZ,
    blocked_until TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT accounts_normalized_email CHECK (
        email <> '' AND email = lower(email) AND email !~ '[[:space:]]'
    ),
    CONSTRAINT accounts_customer_mobile CHECK (
        account_type <> 'CUSTOMER' OR (phone IS NOT NULL AND phone ~ '^01[0125][0-9]{8}$')
    ),
    CONSTRAINT accounts_block_details CHECK (
        (NOT is_blocked AND block_source IS NULL AND block_reason_code IS NULL
            AND block_reason IS NULL AND blocked_by_account_id IS NULL
            AND blocked_at IS NULL AND blocked_until IS NULL)
        OR (is_blocked AND block_source IS NOT NULL AND block_reason_code IS NOT NULL
            AND blocked_at IS NOT NULL AND (
                (block_source = 'MANUAL' AND blocked_by_account_id IS NOT NULL)
                OR (block_source = 'VELOCITY' AND blocked_by_account_id IS NULL AND blocked_until IS NOT NULL)
            ))
    ),
    CONSTRAINT accounts_block_window CHECK (blocked_until IS NULL OR blocked_until > blocked_at)
);

CREATE TABLE wallets (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_account_id UUID NOT NULL UNIQUE REFERENCES accounts (id) ON DELETE RESTRICT,
    currency CHAR(3) NOT NULL DEFAULT 'EGP' CHECK (currency = 'EGP'),
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' CHECK (btrim(status) <> ''),
    lock_version BIGINT NOT NULL DEFAULT 0 CHECK (lock_version >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE ledger_accounts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    wallet_id UUID REFERENCES wallets (id) ON DELETE RESTRICT,
    biller_id UUID, -- V8 adds the foreign key after V3 creates the biller catalog.
    code VARCHAR(100) NOT NULL UNIQUE CHECK (btrim(code) <> ''),
    account_kind VARCHAR(32) NOT NULL,
    normal_side VARCHAR(6) NOT NULL,
    currency CHAR(3) NOT NULL DEFAULT 'EGP' CHECK (currency ~ '^[A-Z]{3}$'),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    UNIQUE (wallet_id, account_kind),
    UNIQUE (biller_id, account_kind, currency),
    CONSTRAINT ledger_accounts_kind_details CHECK (
        (account_kind IN ('WALLET_AVAILABLE', 'WALLET_HELD') AND wallet_id IS NOT NULL
            AND biller_id IS NULL AND normal_side = 'CREDIT' AND currency = 'EGP')
        OR (account_kind = 'BILLER_PAYABLE' AND wallet_id IS NULL
            AND biller_id IS NOT NULL AND normal_side = 'CREDIT')
        OR (account_kind = 'FEE_REVENUE' AND wallet_id IS NULL
            AND biller_id IS NULL AND normal_side = 'CREDIT')
        OR (account_kind IN ('TOPUP_CLEARING', 'COMMISSION_EXPENSE') AND wallet_id IS NULL
            AND biller_id IS NULL AND normal_side = 'DEBIT')
    )
);
