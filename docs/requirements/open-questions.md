# Open Questions & Decisions

Ambiguities found in `docs/brief.md` that need team decisions.

| # | Question | Source | Decision | Decided by | Date |
|---|----------|--------|----------|------------|------|
| 1 | What is the exact wallet top-up flow? Brief says "simulated card or agent cash" but gives no step-by-step. | §2.2, FR-4 | | | |
| 2 | How does a customer upgrade from basic to verified? Admin action, document upload, or automatic? | FR-2 | | | |
| 3 | Should the audit log be a single central table or one per module? | FR-25 | | | |
| 4 | What are the time limits and detailed flow for refunding a Completed payment? | FR-27 | | | |
| 5 | What is the exact CSV format for NetCo batch files (fields, delimiter, encoding)? | §2.4 | | | |
| 6 | How do agents (shops) authenticate differently from customers? | §2.1 | | | |
| 7 | What authentication/authorization mechanism to use (JWT, session-based, OAuth2)? | §3.4 | | | |
| 8 | What push-notification infrastructure (FCM, APNs, mock)? | FR-22 | | | |
| 9 | What is the exact format of the settlement file for reconciliation? | §2.2 step 9 | | | |
| 10 | Is the promotion configuration done via API, config file, or database? | §2.6 | | | |
| 11 | What happens to the agent commission when a payment is refunded? | FR-17, FR-27 | | | |
| 12 | Should the velocity-rule block affect only payments or also inquiries? | §2.6 | | | |
