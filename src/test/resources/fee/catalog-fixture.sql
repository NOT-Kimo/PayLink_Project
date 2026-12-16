-- Additional admin scenarios in the disposable database after Flyway has applied V3 and V5.
INSERT INTO billers (id, code, name, integration_key) VALUES
    ('00000000-0000-0000-0000-0000000000c9', 'PROMOCO', 'Promotion test biller', 'PROMOCO'),
    ('00000000-0000-0000-0000-0000000000ca', 'OTHERCO', 'Other test biller', 'OTHERCO'),
    ('00000000-0000-0000-0000-0000000000cb', 'DEMOCO', 'Fee edit test biller', 'DEMOCO');

INSERT INTO biller_services
    (id, biller_id, code, name, category, inquiry_supported, min_amount, max_amount)
VALUES
    ('00000000-0000-0000-0000-000000000065', '00000000-0000-0000-0000-0000000000cb',
     'REPRICE', 'Live repricing test', 'INTERNET', FALSE, 5.00, 10000.00),
    ('00000000-0000-0000-0000-000000000066', '00000000-0000-0000-0000-0000000000cb',
     'INTERNET', 'Internet tier test', 'INTERNET', FALSE, 25.00, 400.00),
    ('00000000-0000-0000-0000-000000000067', '00000000-0000-0000-0000-0000000000cb',
     'ROLLBACK', 'Audit rollback test', 'INTERNET', FALSE, 5.00, 10000.00),
    ('00000000-0000-0000-0000-000000000068', '00000000-0000-0000-0000-0000000000c9',
     'PROMOTION', 'Promotion pricing test', 'INTERNET', FALSE, 5.00, 10000.00),
    ('00000000-0000-0000-0000-000000000069', '00000000-0000-0000-0000-0000000000cb',
     'CONCURRENCY', 'Concurrent writes test', 'INTERNET', FALSE, 5.00, 10000.00);
