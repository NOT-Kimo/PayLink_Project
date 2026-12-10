CREATE TABLE billers (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code VARCHAR(40) NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9_-]{0,39}$'),
    name VARCHAR(120) NOT NULL CHECK (btrim(name) <> ''),
    integration_key VARCHAR(80) NOT NULL CHECK (btrim(integration_key) <> ''),
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'DISABLED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT billers_code_unique UNIQUE (code)
);

CREATE TABLE biller_services (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    biller_id UUID NOT NULL REFERENCES billers (id) ON DELETE RESTRICT,
    code VARCHAR(40) NOT NULL CHECK (code ~ '^[A-Z0-9][A-Z0-9_-]{0,39}$'),
    name VARCHAR(120) NOT NULL CHECK (btrim(name) <> ''),
    category VARCHAR(24) NOT NULL CHECK (btrim(category) <> ''),
    inquiry_supported BOOLEAN NOT NULL,
    currency CHAR(3) NOT NULL DEFAULT 'EGP' CHECK (currency = 'EGP'),
    min_amount NUMERIC(19,2) NOT NULL,
    max_amount NUMERIC(19,2) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'DISABLED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT biller_services_code_unique UNIQUE (biller_id, code),
    CONSTRAINT biller_services_amount_bounds CHECK (
        min_amount > 0 AND min_amount <= max_amount AND max_amount <> 'NaN'::numeric
    )
);

CREATE TABLE service_input_fields (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    service_id UUID NOT NULL REFERENCES biller_services (id) ON DELETE RESTRICT,
    field_code VARCHAR(40) NOT NULL CHECK (field_code ~ '^[a-z][a-z0-9_]{0,39}$'),
    label VARCHAR(120) NOT NULL CHECK (btrim(label) <> ''),
    data_type VARCHAR(16) NOT NULL CHECK (data_type IN ('STRING', 'DECIMAL')),
    required BOOLEAN NOT NULL,
    validation_pattern TEXT,
    display_order INTEGER NOT NULL CHECK (display_order >= 0),
    CONSTRAINT service_input_fields_code_unique UNIQUE (service_id, field_code)
);

INSERT INTO billers (id, code, name, integration_key) VALUES
    ('00000000-0000-0000-0000-000000000011', 'ELECTROCO', 'ElectroCo', 'ELECTROCO'),
    ('00000000-0000-0000-0000-000000000012', 'AQUACO', 'AquaCo', 'AQUACO'),
    ('00000000-0000-0000-0000-000000000013', 'TOPUPNET', 'TopUpNet', 'TOPUPNET');

INSERT INTO biller_services
    (id, biller_id, code, name, category, inquiry_supported, min_amount, max_amount)
VALUES
    ('00000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000011',
     'ELECTRICITY', 'Electricity bills', 'ELECTRICITY', TRUE, 5.00, 10000.00),
    ('00000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000012',
     'WATER', 'Water bills', 'WATER', TRUE, 5.00, 10000.00),
    ('00000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000013',
     'TOPUP', 'Mobile top-up', 'MOBILE', TRUE, 5.00, 10000.00);

INSERT INTO service_input_fields
    (service_id, field_code, label, data_type, required, validation_pattern, display_order)
VALUES
    ('00000000-0000-0000-0000-000000000001', 'meter_number', 'Meter number', 'STRING',
     TRUE, '^[0-9]{10}$', 0),
    ('00000000-0000-0000-0000-000000000002', 'customer_number', 'Customer number', 'STRING',
     TRUE, '^[0-9]{10}$', 0),
    ('00000000-0000-0000-0000-000000000003', 'phone_number', 'Mobile number', 'STRING',
     TRUE, '^01[0-9]{9}$', 0),
    ('00000000-0000-0000-0000-000000000003', 'topup_amount', 'Top-up amount', 'DECIMAL',
     TRUE, NULL, 1);
