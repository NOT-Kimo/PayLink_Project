ALTER TABLE ledger_accounts
    ADD CONSTRAINT ledger_accounts_biller_fk
    FOREIGN KEY (biller_id)
    REFERENCES billers (id)
    ON DELETE RESTRICT;

ALTER TABLE ledger_transactions
    ADD CONSTRAINT ledger_transactions_payment_fk
    FOREIGN KEY (payment_id)
    REFERENCES payments (id)
    ON DELETE RESTRICT;

ALTER TABLE wallet_holds
    ADD CONSTRAINT wallet_holds_payment_fk
    FOREIGN KEY (payment_id)
    REFERENCES payments (id)
    ON DELETE RESTRICT;

ALTER TABLE idempotency_records
    ADD CONSTRAINT idempotency_records_payment_fk
    FOREIGN KEY (payment_id)
    REFERENCES payments (id)
    ON DELETE RESTRICT;

ALTER TABLE idempotency_records
    ADD CONSTRAINT idempotency_records_topup_fk
    FOREIGN KEY (topup_id)
    REFERENCES wallet_topups (id)
    ON DELETE RESTRICT;
