DROP INDEX idempotency_records_lookup_idx;

CREATE INDEX audit_events_occurred_at_id_idx
    ON audit_events (occurred_at DESC, id DESC);

CREATE INDEX audit_events_actor_account_id_idx
    ON audit_events (actor_account_id);
