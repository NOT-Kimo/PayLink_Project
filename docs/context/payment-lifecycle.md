### 2.5 Payment life cycle

Every payment is in exactly one state. Your design must allow only the transitions below (this is the basis of your state diagram and State pattern).

| From | Event | To |
|---|---|---|
| Initiated | Fraud checks pass and wallet has enough funds | FundsHeld |
| Initiated | Fraud check fails or funds are insufficient | Rejected |
| FundsHeld | Request sent to biller | SentToBiller |
| SentToBiller | Biller confirms | Completed |
| SentToBiller | Biller refuses | Failed |
| SentToBiller | No answer within the timeout | Unknown |
| Unknown | Biller later confirms (callback, retry or settlement file) | Completed |
| Unknown | Biller later refuses, or reconciliation finds no payment | Failed |
| Failed | Hold released to the wallet | Refunded |

**Completed, Rejected and Refunded are final.** A payment in Unknown is never refunded automatically: money is only returned once the system is sure the biller did not receive it.
