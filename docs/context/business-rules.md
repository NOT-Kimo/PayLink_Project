### 2.6 Business rules

These numbers are fixed so that every team solves the same problem. **Put them in configuration, not in code.**

| Rule | Value |
|---|---|
| Daily payment limit | 5,000 EGP for basic accounts, 30,000 EGP for verified accounts |
| Minimum and maximum single payment | 5 EGP and 10,000 EGP |
| Fee for electricity and water | Fixed 2.50 EGP |
| Fee for mobile top-up | 1.5% of the amount, minimum 1 EGP |
| Fee for internet | Tiered: 2 EGP up to 200 EGP, 4 EGP above |
| Promotion | During a promotion period the fee is 0 for one chosen biller (configurable start and end dates) |
| Agent commission | 40% of the service fee, credited to the agent's wallet when the payment completes |
| Velocity rule | More than 5 payments in 60 seconds from one account is blocked for 10 minutes |
| Biller timeout | 10 seconds for live billers; after that the payment becomes Unknown |
| Retries | A payment in Unknown is re-queried up to 3 times (after 1, 5 and 15 minutes) before it waits for reconciliation |
| Notification retry | An SMS or email that fails is retried 3 times, then marked undelivered |
| Rounding | All money uses exact decimal types, never floating point |
