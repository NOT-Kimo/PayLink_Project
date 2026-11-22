### 2.4 The billers you integrate with

Each biller is a mock server. The instructors give you the contract below; you may write the mock servers yourselves (a small program that follows the contract and can be told to fail on purpose).

| Biller | Service | Protocol and format | Behaviour you must handle |
|---|---|---|---|
| ElectroCo | Electricity bills | REST, JSON | Fast (under 1 second). Inquiry by meter number. Payment confirmed immediately |
| AquaCo | Water bills | SOAP-style XML over HTTP | Slower (2 to 4 seconds). Different field names and error codes. Rejects payments above the bill amount |
| TopUpNet | Mobile top-up | REST, JSON, asynchronous | Replies "accepted" first, then calls your callback URL minutes later with "success" or "failed" |
| NetCo | Internet bills | Daily batch CSV file | No live inquiry; PayLink uploads a file of payments once per day and receives a result file the next morning |

**Phase 2 change request:** ElectroCo announces a new API version (v2): field names change, amounts move from pounds to piasters, and every request must be signed. Your architecture must absorb this by changing only the ElectroCo integration, not the rest of the system.
