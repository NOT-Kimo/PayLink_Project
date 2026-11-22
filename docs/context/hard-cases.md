### 2.7 Hard cases your system must handle

These are the situations that make the project realistic. Each one becomes at least one automated test.

| # | Situation | Required outcome |
|---|---|---|
| 1 | The mobile app sends the same payment twice because the network was slow | One payment, one charge; the second request returns the first result |
| 2 | ElectroCo takes 12 seconds to answer | Payment becomes Unknown, customer is told it is being processed, money stays held |
| 3 | AquaCo refuses with an error code | Payment becomes Failed, hold is released, customer gets an SMS with a clear reason |
| 4 | Two payments from the same wallet arrive at the same moment and the balance covers only one | One succeeds, the other is Rejected; the balance never goes negative |
| 5 | The SMS provider is down when a payment completes | The payment still completes; the SMS is retried and finally marked undelivered |
| 6 | TopUpNet calls the callback twice with "success" | Payment completes once; the second callback is ignored and logged |
| 7 | The nightly settlement file lists a payment PayLink has as Failed | The difference is flagged in the reconciliation report for support to review |
| 8 | A new biller must be added | Only a new integration and configuration are added; existing modules are unchanged |
