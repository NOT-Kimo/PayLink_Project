CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE fee_rules (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    service_id UUID REFERENCES biller_services(id),
    biller_id UUID REFERENCES billers(id),
    name VARCHAR(120),
    rule_type VARCHAR(16) NOT NULL,
    enabled BOOLEAN NOT NULL,
    fixed_amount NUMERIC(19,2),
    percentage_rate NUMERIC(9,6),
    minimum_fee NUMERIC(19,2),
    effective_from TIMESTAMPTZ NOT NULL,
    effective_to TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (isfinite(effective_from) AND (effective_to IS NULL OR (isfinite(effective_to) AND effective_from < effective_to))),
    CHECK (fixed_amount <> 'NaN'::numeric AND percentage_rate <> 'NaN'::numeric AND minimum_fee <> 'NaN'::numeric),
    CHECK (CASE WHEN rule_type = 'PROMOTION' THEN biller_id IS NOT NULL AND service_id IS NULL
                ELSE service_id IS NOT NULL AND biller_id IS NULL END),
    CHECK (CASE rule_type
        WHEN 'FIXED' THEN fixed_amount IS NOT NULL AND fixed_amount >= 0
                      AND percentage_rate IS NULL AND minimum_fee IS NULL
        WHEN 'PERCENTAGE' THEN percentage_rate IS NOT NULL AND percentage_rate >= 0
                      AND minimum_fee IS NOT NULL AND minimum_fee >= 0 AND fixed_amount IS NULL
        WHEN 'TIERED' THEN fixed_amount IS NULL AND percentage_rate IS NULL AND minimum_fee IS NULL
        WHEN 'PROMOTION' THEN name IS NOT NULL AND btrim(name) <> '' AND effective_to IS NOT NULL
                      AND fixed_amount IS NOT NULL AND fixed_amount = 0
                      AND percentage_rate IS NULL AND minimum_fee IS NULL
        ELSE FALSE END),
    EXCLUDE USING gist (service_id WITH =, tstzrange(effective_from, effective_to, '[)') WITH &&)
        WHERE (enabled AND service_id IS NOT NULL),
    EXCLUDE USING gist (biller_id WITH =, tstzrange(effective_from, effective_to, '[)') WITH &&)
        WHERE (enabled AND biller_id IS NOT NULL)
);

CREATE TABLE fee_tiers (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    fee_rule_id UUID NOT NULL REFERENCES fee_rules(id) ON DELETE CASCADE,
    lower_bound NUMERIC(19,2) NOT NULL CHECK (lower_bound >= 0),
    upper_bound NUMERIC(19,2) CHECK (upper_bound > lower_bound),
    fee_amount NUMERIC(19,2) NOT NULL CHECK (fee_amount >= 0),
    CHECK (lower_bound <> 'NaN'::numeric AND upper_bound <> 'NaN'::numeric AND fee_amount <> 'NaN'::numeric),
    UNIQUE (fee_rule_id, lower_bound)
);

-- Validate the final tier set, allowing PATCH to replace its rows within one transaction.
CREATE FUNCTION validate_fee_tiers(rule_id UUID) RETURNS VOID LANGUAGE plpgsql AS $$
DECLARE
    kind VARCHAR(16);
BEGIN
    SELECT rule_type INTO kind FROM fee_rules WHERE id = rule_id;
    IF NOT FOUND THEN RETURN; END IF;
    IF (kind = 'TIERED') <> EXISTS (SELECT 1 FROM fee_tiers WHERE fee_rule_id = rule_id) THEN
        RAISE EXCEPTION 'Only tiered rules must have tiers' USING ERRCODE = '23514';
    END IF;
    IF EXISTS (
        SELECT 1 FROM (
            SELECT lower_bound, row_number() OVER w AS position, lag(upper_bound) OVER w AS previous_end
            FROM fee_tiers WHERE fee_rule_id = rule_id WINDOW w AS (ORDER BY lower_bound)
        ) AS ordered WHERE position > 1 AND previous_end IS DISTINCT FROM lower_bound
    ) THEN
        RAISE EXCEPTION 'Fee tiers must be contiguous' USING ERRCODE = '23514';
    END IF;
END;
$$;

CREATE FUNCTION check_fee_tier_set() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_TABLE_NAME = 'fee_rules' THEN
        PERFORM validate_fee_tiers(NEW.id);
    ELSE
        IF TG_OP <> 'INSERT' THEN PERFORM validate_fee_tiers(OLD.fee_rule_id); END IF;
        IF TG_OP <> 'DELETE' THEN PERFORM validate_fee_tiers(NEW.fee_rule_id); END IF;
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER check_fee_rule_tiers AFTER INSERT OR UPDATE ON fee_rules
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_fee_tier_set();
CREATE CONSTRAINT TRIGGER check_changed_fee_tiers AFTER INSERT OR UPDATE OR DELETE ON fee_tiers
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_fee_tier_set();

-- Catalog owns these three service IDs; supply its V3 seed IDs as Flyway placeholders.
INSERT INTO fee_rules (service_id, rule_type, enabled, fixed_amount, percentage_rate, minimum_fee, effective_from)
VALUES ('${feeElectricityServiceId}', 'FIXED', TRUE, 2.50, NULL, NULL, '1970-01-01 00:00:00+00'),
       ('${feeWaterServiceId}',        'FIXED', TRUE, 2.50, NULL, NULL, '1970-01-01 00:00:00+00'),
       ('${feeMobileServiceId}',       'PERCENTAGE', TRUE, NULL, 0.015, 1.00, '1970-01-01 00:00:00+00');
