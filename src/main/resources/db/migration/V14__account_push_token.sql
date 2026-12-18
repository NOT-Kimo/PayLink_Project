ALTER TABLE accounts
    ADD COLUMN push_token VARCHAR(255);

ALTER TABLE accounts
    ADD CONSTRAINT accounts_push_token_valid
    CHECK (
        push_token IS NULL
        OR (
            btrim(push_token) <> ''
            AND push_token = btrim(push_token)
            AND push_token !~ '[[:space:][:cntrl:]]'
        )
    );
