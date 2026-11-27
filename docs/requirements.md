1) **Problem Summary:**

In traditional utility and service payments, customers face significant difficulty: visiting physical branches, waiting long queues during limited business hours, and handling physical cash. 

For billers (utility and telecom companies), maintaining physical collection centers and tellers brings about heavy operational overhead, delayed cash collection, and manual reconciliation errors. 

Furthermore, a large segment of the population relies on cash and lacks direct digital banking access. 

PayLink is an app similar to Fawry and it acts as an intermediary connecting billers directly with end customers and authorized agents.

For the customer, the app makes it easy to pay different kinds of bills, according to the billers in the app, with just a click of a button from home without the need to wait in queues or go anywhere.

For the billers, it helps them get their money fast and correctly without the need for physical collection centers and tellers to come and pay their bills as that would be an extra cost to pay.

The app itself generates revenue by charging a small service fee on each payment but it pays commission to agents (small shops with a PayLink terminal).

The app also carries a heavy responsibility as it holds customers' money in wallets, so it has to make sure that every transaction is sent and received by both ends correctly.

2) **Stakeholders:**

**External Actors:**

* Customers  
* Agents  
* Billers

**Internal Operations & Business:**

* Customer Support   
* System Administrator   
* Financial & Settlement Team   
* Product Owner

**Governance & Quality:**

* System Auditor

**Engineering & Delivery:**

* System Architects & Developers   
* DevOps

3) # **Non-functional requirements**

| Quality | Target |
| :---- | :---- |
| Correctness | Zero double charges and zero negative balances in the concurrency and duplicate tests |
| Performance | 100 payments per second sustained for 1 minute against the mock billers |
| Resilience | A biller outage does not stop payments to other billers |
| Modifiability | Adding a biller touches only the Biller Integration module and configuration |
| Auditability | 100% of money movements have an audit record with who, when and why |
| Testability | At least 70% line coverage on domain logic, measured in CI |

 

4) **User stories:**

**User Story \#1**

| User Story ID | US \#1 |
| :---- | :---- |
| **User Story Name**  | Customer Authentication |
| **Priority** | Must  |
| **Actors** | Guest Customer / Registered Customer / Agent / Support / Admin |
| **Description** | **As a** registered customer **I want to** authenticate with my credentials (email and password) **So that** I receive an authentication token and access my secure wallet and payment services.  The same email/password and JWT login mechanism applies to all account roles. Access to operations depends on the authenticated account’s role. |
| **Acceptance Criteria** | **Scenario 1 (Successful Login):  Given** an active customer account exists with email “karim@gmail.com” and password “Secret123\!” **When** the customer submits valid credentials to the login endpoint  **Then** the system returns an authentication token (JWT), the customer ID, verification level, and account status “ACTIVE”. **Scenario 2 (Invalid Credentials)**: **Given** an existing customer account **When** an incorrect password or non-existent email is submitted **Then** the system rejects the request with HTTP “401 Unauthorized” and an error message "Invalid credentials". **Scenario 3 (Blocked Account)**: **Given** a customer account that is currently BLOCKED (e.g., velocity check) **When** the customer submits valid credentials **Then** the system rejects the request with “HTTP 403 Forbidden” and message "Account is temporarily blocked".  |

**User Story \#2**

| User Story ID | US \#2 |
| :---- | :---- |
| **User Story Name**  | User Sign up |
| **Priority**  | Must |
| **Actors** |  Guest Customer (unauthenticated) |
| **Description** | **As a** new customer **I want to** register with my personal details (full name, email, Egyptian mobile number, password) **So that** I get an account with a basic verification level and an initial empty wallet.  |
| **Acceptance Criteria** | **Scenario 1 (Successful Registration with Wallet Creation):  Given** a guest provides a valid full name, valid email, valid Egyptian mobile number (01xxxxxxxxx), and a secure password **When** they submit the registration form **Then** a customer record is created with verification level BASIC, and a digital wallet is automatically provisioned with 0.00 EGP available balance, 0.00 EGP held balance, and daily payment limit 5,000.00 EGP. **Scenario 2 (Duplicate Phone or Email)**:  **Given** a customer already exists with phone number 01012345678 **When** a new registration request is submitted with the same phone number **Then** the system rejects the registration with “HTTP 409 Conflict” and the message "Account already exists with this phone number".  |

	

**User Story \#3**

| User Story ID | US \#3 |
| :---- | :---- |
| **User Story Name**  |  Customer Verification upgrade |
| **Priority** | Should |
| **Actors** | Basic Customer  |
| **Description** | **As a** basic customer **I want to** submit verification data (verified National ID / KYC identity proof) **So that** my account is upgraded to “VERIFIED” and my daily payment limit is increased from 5,000 EGP to 30,000 EGP.  |
| **Acceptance Criteria** | **Scenario 1 (Successful Upgrade): Given** an authenticated customer with verification level “BASIC” (daily limit 5,000.00 EGP) **When** the customer submits valid identity verification documents **Then** the customer's verification level changes to “VERIFIED”, And their daily payment limit is updated to 30,000.00 EGP (per configured business rules), And an audit log entry is written recording the upgrade. **Scenario 2 (Already Verified Customer): Given** a customer already at VERIFIED level **When** an upgrade request is submitted **Then** the system returns HTTP “400 Bad Request” with message "Customer is already verified".  |

**User Story \#4**

| User Story ID | US \#4 |
| :---- | :---- |
| **User Story Name**  | View Wallet Balance & Transaction History |
| **Priority** | Must |
| **Actors** |  Authenticated Customer  |
| **Description** | **As an** authenticated customer **I want to** view my wallet available balance, held balance, and recent transaction history **So that** I know how much money I can spend and can verify past payments and top-ups.  |
| **Acceptance Criteria** | **Scenario 1 (Retrieve Balances & Ledger History): Given** a customer with 1,250.00 EGP total ledger balance and an active hold of 352.50 EGP **When** the customer requests their wallet summary **Then** the response shows available\_balance \= 897.50 EGP and held\_balance \= 352.50 EGP, and a list of transactions ordered by date descending, showing transaction reference, timestamp, type (TOP\_UP, PAYMENT, REFUND), amount, and status. |

**User Story \#5**

| User Story ID | US \#5 |
| :---- | :---- |
| **User Story Name**  | Wallet Top Up via Simulated Card or Agent |
| **Priority** | Must |
| **Actors** |   Authenticated Customer / Agent  |
| **Description** | **As an** authenticated customer **I want to** top up my wallet using a payment card (simulated) or cash via an agent **So that** I have available funds in my wallet to pay utility bills.  |
| **Acceptance Criteria**  | **Scenario 1 (Successful Simulated Card Top-Up): Given** a customer with available balance 100.00 EGP **When** the customer requests a top-up of 250.00 EGP using a valid simulated card **Then** the payment gateway returns “success”, and an immutable “CREDIT” ledger entry of 250.00 EGP is written to the wallet, and the customer's available balance becomes 350.00 EGP. **Scenario 2 (Invalid or Non-positive Amount): When** the customer requests a top-up of 0.00 EGP or \-50.00 EGP **Then** the request is rejected with HTTP 400 Bad Request and message "Top-up amount must be greater than zero". **Scenario 3 (Payment Failure):** When the simulated card transaction is declined by the gateway Then no ledger entry is created, the balance is unchanged, and the customer is informed of the failure. **Scenario 4 (Successful Agent Cash Top-Up) Given** an authenticated agent has received cash from a customer **When** the agent confirms the customer and top-up amount **Then** the customer’s wallet is credited once through the ledger, the agent is recorded as the initiator, and the agent’s wallet is not debited. |

**User Story \#6**

| User Story ID | US \#6 |
| :---- | :---- |
| **User Story Name**  | Ledger Immutability & Computed Balances |
| **Priority** | Must |
| **Actors** | System / Financial Auditor / Customer  |
| **Description** | **As a** system auditor **I want** every balance change to produce an append-only ledger entry and all balances to be calculated from ledger entries **So that** balances are never directly overwritten and an exact mathematical audit trail exists for all funds.  |
| **Acceptance Criteria** | **Scenario 1 (Derived Balance Calculation): Given** a wallet with ledger entries: Top-Up \+500.00 EGP, Bill Payment \-150.00 EGP, Fee \-2.50 EGP, and an active hold of 50.00 EGP **When** the system computes the customer's balance **Then** total balance equals exactly 347.50 EGP (∑Credits−∑Debits), and available balance equals 297.50 EGP (Total−Holds). **Scenario 2 (Immutability Enforcement): Given** existing ledger entries in the database **When** any balance-affecting operation occurs **Then** existing ledger entries cannot be updated or deleted; only new entries may be appended.  |

**User Story \#7**

| User Story ID | US \#7 |
| :---- | :---- |
| **User Story Name**  | Biller & Service Management |
| **Priority** | Must |
| **Actors** |  Administrator |
| **Description** |  **As an** administrator **I want to** add, edit, and disable billers and their associated services (e.g., electricity meter, mobile top-up) **So that** the catalog stays up-to-date and disabled billers cannot receive customer payments. |
| **Acceptance Criteria** | **Scenario 1 (Add Biller and Service): Given** an authenticated admin **When** the admin creates a biller “ElectroCo” and a service “Postpaid Electricity” with required field “meter\_number” (regex “^\[0-9\]{10}\$”), min amount 5.00 EGP, max amount 10,000.00 EGP **Then** the biller and service are saved with status “ACTIVE” and immediately become available in the list. **Scenario 2 (Disable Service): Given** an active service Postpaid Electricity **When** the admin sets the service status to “DISABLED” **Then** customer bill inquiries for this service are rejected with message "Service is currently unavailable". |

**User Story \#8**

| User Story ID | US \#8 |
| :---- | :---- |
| **User Story Name**  | Browse Billers & Required Input Fields |
| **Priority** | Must |
| **Actors** | Authenticated Customer  |
| **Description** | **As an** authenticated customer **I want to** retrieve the list of active billers and view the required input fields for each service **So that** I know what identifier (e.g., meter number, landline number, phone number) I must provide to inquire and pay.  |
| **Acceptance Criteria** | **Scenario 1 (List Active Billers and Service Metadata): Given** active billers exist in the system (e.g., ElectroCo, AquaCo) **When** the customer requests the biller list **Then** the response returns all active billers and their active services, and each service includes metadata: service\_code, service\_name, min\_amount, max\_amount, and required\_fields (name, type, validation pattern). **Scenario 2 (Exclusion of Inactive Billers)**: **Given** a biller has status “DISABLED” **When** a customer requests the list **Then** the disabled biller is excluded from the returned list. |

**User Story \#9**

| User Story ID | US \#9 |
| :---- | :---- |
| **User Story Name**  |  Bill Inquiry  |
| **Priority** | Must |
| **Actors** |  Authenticated Customer  |
| **Description** |  **As an** authenticated customer  **I want to** inquire about a bill and view its amount, fee, and total payable amount  **So that** know how much I will be charged before confirming the payment.  |
| **Acceptance Criteria** | **Scenario 1 (Successful Bill Inquiry): Given** an authenticated customer  **When** the customer requests a bill inquiry  **Then** the system retrieves the bill information and returns the bill amount, fee, and total amount before payment.  **Scenario 2 (Invalid Bill Information):  Given** a customer is attempting to perform a bill inquiry **When** the customer submits invalid or incomplete bill details **Then** the system rejects the inquiry and displays an appropriate error message. |

**User Story \#10**

| User Story ID | US \#10 |
| :---- | :---- |
| **User Story Name**  | Wallet Bill Payment  |
| **Priority** | Must |
| **Actors** |  Registered Customer / Payment System  |
| **Description** |  **As a** registered customer  **I want to** pay a bill using my wallet balance  **So that** I can complete bill payments directly through PayLink |
| **Acceptance Criteria** | **Scenario 1 (Successful Wallet Payment): Given** a customer has a valid bill inquiry and sufficient wallet balance **When** the customer confirms the payment using the wallet **Then** the system processes the payment using the wallet balance.  **Scenario 2 (Insufficient Wallet Balance): Given** a customer has insufficient available wallet balance **When** the customer attempts to pay a bill **Then** the system rejects the payment and informs the customer that the balance is insufficient  |

**User Story \#11**

| User Story ID | US \#11 |
| :---- | :---- |
| **User Story Name**  |  Idempotent Payment Requests   |
| **Priority** | Must |
| **Actors** |  Customer / Payment System  |
| **Description** |  **As a** customer  **I want to** receive the original result when I submit the same payment request with the same idempotency key  **So that**I am not charged multiple times for the same payment.  |
| **Acceptance Criteria** | **Scenario 1 (Repeated Request with Same Key): Given** a payment request has already been submitted with a specific idempotency key  **When** the same request is submitted again using the same key  **Then** the system returns the original payment result without processing a new payment. **Scenario 2 (First-Time Payment Request): Given** a customer submits a payment request with a new idempotency key **When** the system receives the request for the first time **Then** the system processes the request and stores its result for future repeated requests. **Scenario 3 (Same Key with Different Request): Given** an idempotency key has already been used for a payment request **When** another request is submitted using the same key but with different payment details **Then** the system rejects the request with an error indicating that the key was already used with different details, does not process a new payment, and does not change the wallet.  |

**User Story \#12**

| User Story ID | US \#12 |
| :---- | :---- |
| **User Story Name**  | Payment Life Cycle Management  |
| **Priority** | Must |
| **Actors** | Payment System / Biller  |
| **Description** | **As a** payment system  **I want to** ensure every payment follows the allowed life cycle transitions **So that** payment statuses remain valid and consistent throughout the payment process. |
| **Acceptance Criteria** | **Scenario 1 (Successful Payment): Given** a payment in state "Initiated" **When** fraud checks pass and funds are available **Then** it moves to "FundsHeld", then "SentToBiller", then "Completed" when the biller confirms.  **Scenario 2 (Rejected Payment): Given** a payment in state “Initiated” **When** fraud checks fail or the wallet has insufficient funds **Then** the payment moves from Initiated to Rejected. **Scenario 3 (Failed Payment): Given** a payment has reached SentToBiller **When** the biller refuses the payment **Then** the payment moves to Failed. **Scenario 4 (Failed Payment Refunded): Given** a payment is in state "Failed" **When** the hold is released to the wallet **Then** the payment moves to "Refunded". . **Scenario 5 (Unknown Payment): Given** a payment has reached SentToBiller **When** the biller has not provided a final result within 10 seconds  **Then** the payment moves to Unknown. **Scenario 6 (Unknown Payment Resolution): Given** a payment is in Unknown state **When** the biller later confirms or refuses the payment, or reconciliation determines the result **Then** the payment moves to Completed if confirmed, or to Failed if refused or if no payment is found. An Unknown payment is never refunded directly.  **Scenario 7 (Invalid State Transition): Given** a payment is currently in a particular state **When** the system attempts a transition that is not allowed by the defined payment life cycle **Then** the system rejects the transition and keeps the payment in its current state. |

**User Story \#13**

| User Story ID | US \#13 |
| :---- | :---- |
| **User Story Name**  | Hold and Release Funds  |
| **Priority** | Must |
| **Actors** |  Customer / Payment System  |
| **Description** |  **As a customer**  **I want** the required payment amount to be held in my wallet before the biller is contacted and released if the payment fails  **So that** my money is protected and I am not charged for unsuccessful payments. |
| **Acceptance Criteria** | **Scenario 1 (Successful Funds Hold):** Given a customer has initiated a payment and has sufficient available wallet balance When fraud checks pass Then the system holds the required payment amount before sending the request to the biller. **Scenario 2 (Hold Confirmed):** Given the payment amount has been held successfully When the biller confirms the payment Then the system completes the payment and does not release the held funds as a failed-payment refund. **Scenario 3 (Hold Released):** Given a payment with funds held When the biller refuses the payment Then the payment enters Failed; the hold is released exactly once; the payment then becomes Refunded. **Scenario 4 (Concurrent Payments, Insufficient Balance for Both):** Given a wallet can fund only one of two payments When both payments arrive simultaneously Then only one obtains a hold, the other is Rejected, and the available balance never becomes negative.  |

**User Story \#14**

| User Story ID | US \#14 |
| :---- | :---- |
| **User Story Name**  | Unknown Payment Handling  |
| **Priority** | Must |
| **Actors** |  Payment System / Biller  |
| **Description** |  **As a** customer **I want** a payment that gets no answer from the biller to be handled safely **So that** I am not charged twice or refunded by mistake.  |
| **Acceptance Criteria** | **Scenario 1 (Payment Timeout):** Given a payment request has been sent to the biller When the biller has not provided a final result within 10 seconds, even if TopUpNet replied "accepted" Then the system marks the payment Unknown and retains the hold. **Scenario 2 (Retry Payment Inquiry):** Given a payment is in Unknown state When 1, 5 and 15 minutes have passed since it became Unknown Then the system re-queries the payment status at each of those times. A re-query only asks for status; it never resubmits the charge. **Scenario 3 (Retries Exhausted):** Given a payment is in Unknown state and all three re-queries returned no final result When the retries are exhausted Then the payment stays Unknown with the hold retained, and waits for a callback or reconciliation. The system does not resubmit the charge or refund the customer merely because retries are exhausted. **Scenario 4 (Biller Confirms Payment):** Given a payment is in Unknown state When the biller later confirms that the payment was successful Then the system changes the payment status to Completed. **Scenario 5 (Biller Refuses Payment):** Given a payment is in Unknown state When the biller later confirms that the payment failed Then the payment enters Failed; the hold is released exactly once; the payment then becomes Refunded. **Scenario 6 (Payment Not Found During Reconciliation):** Given a payment is in Unknown state When reconciliation determines that the biller did not receive or process the payment Then the payment enters Failed; the hold is released exactly once; the payment then becomes Refunded. |

**User Story \#15**

| User Story ID | US \#15 |
| :---- | :---- |
| **User Story Name**  | Asynchronous Callback from TopUpNet  |
| **Priority** | Must |
| **Actors** |  TopUpNet / Payment System  |
| **Description** |  **As a** payment system  **I want to** receive asynchronous payment callbacks from TopUpNet and ignore duplicate callbacks  **So that** payment results are updated correctly without processing the same notification more than once.  |
| **Acceptance Criteria** | **Scenario 1 (Callback Success):** Given a top-up payment in state SentToBiller or Unknown that TopUpNet replied to with "accepted" When TopUpNet calls the callback URL with the payment reference and "success" Then the payment becomes Completed, the hold becomes a final charge, and the customer is notified. **Scenario 2 (Callback Failed):** Given a top-up payment in state SentToBiller or Unknown that TopUpNet replied to with "accepted" When TopUpNet calls the callback with "failed" Then the payment enters Failed; the hold is released exactly once; the payment then becomes Refunded; the customer is notified with the reason. **Scenario 3 (Duplicate Callback):** Given a payment already Completed by a callback When TopUpNet sends the same "success" callback again Then the system answers HTTP 200 OK, does not change the payment or the wallet, and logs the duplicate. **Scenario 4 (Unknown Reference):** Given a callback with a payment reference that does not exist When the callback is received Then the system rejects it with HTTP 404 Not Found and logs the event. **Scenario 5 (Late Callback):** Given a TopUpNet payment became Unknown because no final result arrived within 10 seconds, even though TopUpNet replied "accepted" When TopUpNet later calls the callback with "success" or "failed" Then the payment moves to Completed or Failed accordingly (Failed then continues to Refunded as in Scenario 2). |

**User Story \#16**

| User Story ID | US \#16 |
| :---- | :---- |
| **User Story Name**  | Multi-Biller Support  |
| **Priority** | Must |
| **Actors** |  Payment System / Billers (ElectroCo, AquaCo, TopUpNet)  |
| **Description** | **As a** payment system **I want to** communicate with ElectroCo, AquaCo and TopUpNet, each through its own adapter **So that** customers can pay bills from billers that use different formats and every answer is translated into the same internal result.  |
| **Acceptance Criteria** | **Scenario 1 (ElectroCo, REST/JSON):Given** an active ElectroCo service and a valid meter number**When** a payment is sent to ElectroCo**Then** the system uses ElectroCo's REST/JSON API and the payment becomes "Completed" when ElectroCo confirms. **Scenario 2 (AquaCo, SOAP-style XML):Given** an active AquaCo service and a valid customer identifier**When** a payment is sent to AquaCo and AquaCo refuses it with an error code**Then** the system sends it as XML, maps AquaCo's error code to the internal result, and the payment becomes Failed, the hold is released, and the payment becomes Refunded.  **Scenario 3 (TopUpNet, asynchronous): Given** an active TopUpNet service and a valid mobile number **When** the payment is sent and TopUpNet replies "accepted" **Then** the payment stays SentToBiller with the money held until a final result arrives or the 10-second timeout passes (then Unknown, see US \#14 and \#15).  **Scenario 4 (Adding a new biller): Given** a new biller must be supported **When** it is added **Then** only a new adapter and configuration are added, and the other modules are unchanged. **Scenario 5  (NetCo deferred):  Given** NetCo is a daily batch CSV biller with no live inquiry  **When** the supported billers are defined for this release   **Then** NetCo support is deferred (optional per the brief) and no NetCo adapter is required now.  |

**User Story \#17**

| User Story ID | US \#17 |
| :---- | :---- |
| **User Story Name**  | Fee Calculation and Promotion |
| **Priority** | Must |
| **Actors** |  Payment System / Customer |
| **Description** |  **As a** customer **I want** the service fee to be calculated by the correct rule for   each biller **So that** I see the right fee and total before I pay. |
| **Acceptance Criteria** | **Scenario 1 (Fixed fee): Given** a 350.00 EGP electricity or water bill **When** the fee is calculated **Then** the fee is 2.50 EGP and the total is 352.50 EGP. **Scenario 2 (Percentage fee): Given** a mobile top-up with a fee of 1.5% and a minimum of 1.00 EGP **When** the customer tops up 50.00 EGP **Then** the fee is 1.00 EGP, because 1.5% (0.75 EGP) is below the minimum. **Scenario 3 (Tiered fee): Given** an internet bill **When** the amount is 200.00 EGP or less the fee is 2.00 EGP,  and when it is above 200.00 EGP the fee is 4.00 EGP **Then** the system applies the matching fee. **Scenario 4 (Promotion): Given** a promotion is configured for one biller with a start and end date **When** a payment for that biller is made inside the promotion period **Then** the fee is 0.00 EGP, and other billers or dates outside the period use the normal fee. |

**User Story \#18**

| User Story ID | US \#18 |
| :---- | :---- |
| **User Story Name**  | Agent Payment and Commission |
| **Priority** | Should |
| **Actors** |  Payment System / Agent |
| **Description** | **As** an agent **I want to** pay a bill on behalf of a customer and earn a commission **So that** customers who use cash can still pay their bills and I am rewarded for each completed payment.  |
| **Acceptance Criteria** | **Scenario 1 (Commission credited): Given** an authenticated agent pays a bill with a 2.50 EGP fee and the customer's wallet funds the bill amount and fee. For cash customers, the agent first completes the cash top-up in US \#5.  **When** the biller confirms and the payment becomes "Completed" **Then** a commission of 1.00 EGP (40% of the fee) is credited to the agent's wallet through a new ledger entry, and the agent's wallet receives only this commission and is never debited for the bill.  **Scenario 2 (No commission without completion): Given** an agent payment **When** it is not "Completed" (it is "Rejected", "Failed" or still "Unknown") **Then** no commission is credited. **Scenario 3 (Not an agent): Given** an authenticated customer who is not an agent **When** they try to use the agent payment endpoint **Then** the system rejects the request with HTTP "403 Forbidden"**.** |

**User Story \#19**

| User Story ID | US \#19 |
| :---- | :---- |
| **User Story Name**  | Payment Limits |
| **Priority** | Must |
| **Actors** |  Payment System / Customer |
| **Description** | **As** a customer **I want** a payment above the allowed limits to be rejected with a clear reason **So that** I understand why it was refused and my balance is not touched.  |
| **Acceptance Criteria** | **Scenario 1 (Single-payment limit): Given** a customer submits a payment below 5.00 EGP or above 10,000.00 EGP **When** the payment is checked **Then** the payment moves from "Initiated" to "Rejected" with a message stating the minimum or maximum, and no funds are held. **Scenario 2 (Daily limit exceeded): Given** a basic customer (limit 5,000.00 EGP) who already paid 4,800.00 EGP today **When** the customer submits a 300.00 EGP payment **Then** the payment is "Rejected" with the message "Daily limit of 5,000.00 EGP exceeded" and no funds are held. **Scenario 3 (Verified limit): Given** a verified customer (limit 30,000.00 EGP) who already paid 29,900.00 EGP today **When** the customer submits a 200.00 EGP payment **Then** the payment is "Rejected" with the message "Daily limit of 30,000.00 EGP exceeded". |

**User Story \#20**

| User Story ID | US \#20 |
| :---- | :---- |
| **User Story Name**  | Velocity Rule Account Block |
| **Priority** | Should |
| **Actors** |  Payment System / Customer |
| **Description** | **As** PayLink **I want** an account that makes more than 5 payments in 60 seconds to be blocked for 10 minutes **So that** fraudulent or automated activity cannot drain a wallet quickly. Only distinct new payment attempts count toward the velocity limit. Inquiries and repeated requests with the same idempotency key do not count..  |
| **Acceptance Criteria** | **Scenario 1 (Within the limit): Given** a customer makes 5 payments within 60 seconds **When** the 5th payment is submitted **Then** all 5 are processed normally and the account is not blocked. **Scenario 2 (Velocity exceeded): Given** a customer has made 5 payments in the last 60 seconds **When** the customer submits a 6th payment **Then** the payment is Rejected, a velocity block is applied for 10 minutes, and the system returns HTTP 403 Forbidden with 'Account is temporarily blocked'  **Scenario 3 (Automatic unblock): Given** a velocity block was applied  **When** 10 minutes have passed **Then** the velocity block is removed and the customer can pay again, provided no other restriction applies. Expiry removes only the velocity restriction; it does not enable a disabled account or remove a manual block. . **Scenario 4 (Duplicate Request):**  **Given** a payment was already counted  **When** the same request is repeated with the same idempotency key  **Then** it does not count again toward the velocity limit.  **Scenario 5 (Existing payments) ):**  **Given** a payment already in SentToBiller or Unknown  **When** the account becomes blocked  **Then** callbacks, re-queries and reconciliation still resolve it normally.  |

**User Story \#21**

| User Story ID | US \#21 |
| :---- | :---- |
| **User Story Name**  | Search Payments by Reference |
| **Priority** | Must |
| **Actors** |  Support Employee |
| **Description** | **As a** support employee **I want to** search for a payment by its reference and see its full history **So that** I can investigate customer complaints and see exactly what happened to the money.  |
| **Acceptance Criteria** | **Scenario 1 (Payment found): Given** I am logged in as a support employee and the payment reference exists **When** I search by the reference **Then** the system shows the payment details and its full history: every state change with time and reason, the related ledger entries, and the notifications sent. **Scenario 2 (Reference not found): Given** no payment exists with the entered reference **When** I search **Then** the system returns HTTP "404 Not Found" with the message "Payment not found**". Scenario 3 (Not a support user): Given** I am logged in as a customer **When** I try to use the support search **Then** the system rejects the request with HTTP "403 Forbidden"**.** |

**User Story \#22**

| User Story ID | US \#22 |
| :---- | :---- |
| **User Story Name**  | Block and Unblock Account |
| **Priority** | Should |
| **Actors** |  Support Employee / Customer |
| **Description** | **As a** support employee **I want to** block and unblock an account with a reason **So that I** can stop suspicious activity quickly and restore access when it is safe.  |
| **Acceptance Criteria** | **Scenario 1 (Block an account): Given** I am logged in as a support employee and an account is ACTIVE **When** I block it and enter a reason **Then** the account status becomes BLOCKED. While the block is effective, the customer cannot log in or access protected customer operations, including payments and inquiries, even using an existing valid JWT. (as in US \#1), and an audit record is written with who, when and why**. Scenario 2 (Unblock an account): Given** an account is BLOCKED **When** I unblock it and enter a reason **Then** the status becomes ACTIVE, the customer can log in and pay again, and an audit record is written. **Scenario 3 (Invalid request): Given** the account is already in the requested state, the reason is missing, or the account does not exist **When** I submit the request **Then** the system rejects it with HTTP "400 Bad Request" (or "404 Not Found" for an unknown account) and the status does not change. |

**User Story \#23**

| User Story ID | US \#23 |
| :---- | :---- |
| **User Story Name**  | Payment Completion and Failure Notifications |
| **Priority** | Must |
| **Actors** | Customer |
| **Description** | **As** a customer who pays a bill **I like** to receive an SMS and a push message when my payment completes or fails **so** that I know the result of my payment |
| **Acceptance Criteria** | **Given** I paid a bill **When** the system finished running **Then** I receive an SMS and a push message that tells the payment state (completed/failed). **Shared condition:** Notification delivery uses mock providers for this prototype.  **Scenario 1 (Completed Payment) Given** I paid a bill and the payment is in the Completed state  **When** the system finishes the payment  **Then** the system sends the customer an SMS and a push message to confirm Completion of the payment including, the payment state “Completed”, the amount, and the biller. **Scenario 2 (Failed Payment) Given** I paid a bill and the payment Failed after rejected from the biller **When** the system transitions the payment to Failed **Then** the system sends the customer an SMS and a push message to confirm Completion of the payment including, the payment state “Failed” with the clear failure reason. |

**User Story \#24**

| User Story ID | US \#24 |
| :---- | :---- |
| **User Story Name**  | Retrying Failed Notification  |
| **Priority** | Should |
| **Actors** | Customer/ Notification System |
| **Description** | **As a** customer **I want** the system to retry sending a notification that failed **So that** I still receive my payment result even if the SMS broke down or has a problem |
| **Acceptance Criteria** | **Given** a payment is Completed or Failed and the SMS push message failed to be sent **When** the system retries sending it **Then** the system retries 3 times, marks the notification as Sent if any of them succeeds, and marks it as Undelivered if all of them fail, without changing the payment state.   **Scenario 1 (Retry succeeds) Given** a payment is Completed or Failed and its SMS notification failed to be sent **When** the system retries 3 times to send it **Then** one of the retries succeeded and the notification was delivered and marked as Sent.   **Scenario 2 (3 Retries Failed) Given** a notification failed to be sent **When** the provider still fails after 3 retries **Then** the system marks the notification as Undelivered, and the payment state does not change.  |

**User Story \#25**

| User Story ID | US \#25 |
| :---- | :---- |
| **User Story Name**  | Edit fee and limit values without redeploying  |
| **Priority** | Should |
| **Actors** | Admin |
| **Description** | **As** an admin **I like** to edit fee and limit values from the system, such as the service fees, the daily payment limits and the minimum and maximum single payment **so that** I can change the business rules immediately without redeploying the application.  |
| **Acceptance Criteria** | **Scenario 1 (Admin updates a fee value) Given** I am logged in as an admin and I open the fees and limits settings **When** I change the daily limit of basic accounts and save the new value **Then** the system saves the value, applies it to new payments immediately without a restart or any redeployment needed, and records the change in the audit log.  **Scenario 2 (Invalid value) Given** I am editing a limit value **When** I enter a negative value (-\$100) which is invalid (invalid values as: negative, empty, or a minimum payment greater than the maximum payment) and try to save it  **Then** the system rejects the change, keeps the old value, and shows an error message with the reason (ex: You entered invalid value).  |

**User Story \#26**

| User Story ID | US \#26 |
| :---- | :---- |
| **User Story Name**  | Audit log or money movements and admin actions |
| **Priority** | Must |
| **Actors** | Admin/ Customer/ System |
| **Description** | **As an** admin  **I like** every money movement and every admin action to be written to an audit log with who did it, when, and why **so that** I can trace any payment or change later and prove that the system is correct with customers' money and to trace any problem’s reason. |
| **Acceptance Criteria** | **Scenario 1 (Money movement occurs) Given** a money movement happens (hold, charge, release, refund, fee) **When** the system creates the entry **Then** the system writes an audit record with the actor, affected account, the date and time, the action, the amount, the payment reference, and the reason.  **Scenario 2 (Logging admin actions) Given** I logged in as an admin **When** I add, edit or disable a biller or service, or change a fee or limit value **Then** the system writes an audit record with the admin, affected resources, the time, the old and new value, reason or details about the change. **Scenario 3 (stored audit record is reviewed) Given** I am logged in as an admin  **When** I search the audit log by payment reference, actor, action, affected account/part, reason **Then** the system shows the matching records in time order.  |

**User Story \#27**

| User Story ID | US \#27 |
| :---- | :---- |
| **User Story Name**  | Reconciliation report from settlement file  |
| **Priority** | Should |
| **Actors** | Employee/ Biller/ System |
| **Description** | **As a** support employee **I like** the system to compare PayLink's payments with each biller's daily settlement file and produce a reconciliation report listing the differences **so that** I can find and review any payment that PayLink and the biller recorded differently.  |
| **Acceptance Criteria** | **Scenario 1 (Report with no differences) Given** a biller's settlement file for the day is available **When** the daily reconciliation runs **Then** the system compares every payment in the file with PayLink's records and produces a report that shows all payments matched and no problem shown up. **Scenario 2 (Report difference is found ) Given** the settlement file lists a payment that PayLink has as Failed, or PayLink has a Completed payment that is missing  **When** the reconciliation runs **Then** the system flags the difference in the report with the payment reference, the amounts, the PayLink state, and the biller status, so support can review it.  **Scenario 3 (Unknown payment resolved by the file) Given** a payment is in the Unknown state **When** the settlement file confirms the biller received it, or shows no payment for it **Then** the system moves the payment to Completed or Failed according to the life cycle, and includes it in the report.   **Scenario 4 (Missing file) Given** the settlement file is missing, empty, or produced in a wrong format **When** the reconciliation runs **Then** the system does not produce a false report, logs the error, and shows support that the reconciliation for that biller did not run.  |

**User Story \#28**

| User Story ID | US \#28 |
| :---- | :---- |
| **User Story Name**  | Request and approve refund of a completed payment  |
| **Priority** | Could |
| **Actors** | Employee/ Customer |
| **Description** | **As a** customer **I like** to request a refund for a payment that was completed, and have a support employee review and approve it **so that** I can get my money back to my wallet when the payment was a mistake or the service was not delivered.  |
| **Acceptance Criteria** | **Scenario 1 (Customer requests a refund ) Given** I am logged in as a customer and I have a payment in the Completed state **When** I request a refund and enter the reason **Then** the system creates a refund request with the status Pending, notifies support, and shows me that the request is under review.  **Scenario 2 (Support approves the refund) Given** I am logged in as a support employee and a refund request is Pending **When** I approve the refund request **Then** the system returns the approved amount to the customer's wallet through a new ledger entry, marks the request as Approved, sends the customer an SMS and a push notification, and writes the action to the audit log.  **Scenario 3 (Support rejects the refund) Given** I am logged in as a support employee and a refund request is Pending **When** I reject the request and enter the reason **Then** the system marks the request as Rejected, the wallet balance does not change, and the customer is notified with the reason.   **Scenario 4 (Payment not valid) Given** a payment is not in the Completed state, or it was already refunded **When** the customer tries to request a refund **Then** the system rejects the request and shows a clear reason.  |

**User Story \#29**

| User Story ID | US \#29 |
| :---- | :---- |
| **User Story Name**  | View totals dashboard  |
| **Priority** | Could |
| **Actors** | Admin |
| **Description** | **As an** admin **I like** to view the daily totals of payments, fees earned, commissions paid, and failures per biller **so that** I can monitor the business and notice quickly if a biller has a problem.  |
| **Acceptance Criteria** | **Scenario 1 (Admin views today's totals) Given** I am logged in as an admin **When** I open the daily totals page **Then** the system shows for today the number and total amount of payments, the total fees earned, the total commissions paid, and the number of failed payments for each biller.  **Scenario 2 (Admin selects different day) Given** I am on the daily totals page **When** I choose a different date **Then** the system shows the totals for that date, and the numbers match the ledger entries of that day..  |

5) **List of ambiguous questions:**

| \# | Question | Source | Decision |
| :---: | :---: | :---: | :---: |
| 1 | What is the exact wallet top-up flow? Brief says "simulated card or agent cash" but gives no step-by-step. | §2.2, FR-4 | Card: a mock payment gateway confirms success or failure. Cash: an authenticated agent confirms receiving cash from the customer. On success, credit the customer’s wallet exactly once and record the top-up, balanced ledger journal and audit event together. Do not debit the agent’s wallet. Failure leaves the balance unchanged. |
| 2 | How does a customer upgrade from basic to verified? Admin action, document upload, or automatic? | FR-2 | Uploading a valid simple/mock ID automatically upgrades the customer from BASIC to VERIFIED. The configured daily limit increases from 5,000 to 30,000 EGP, and the upgrade is audited. No manual approval or real KYC integration is required. |
| 3 | Should the audit log be a single central table or one per module? | FR-25 | Use one central audit\_events table for all modules. Record every money movement and administrative action with the actor, time, action and reason. Money posting and its audit record must succeed or fail together. |
| 4 | What are the time limits and detailed flow for refunding a Completed payment? | FR-27 | Defer completed-payment refunds as an optional future feature, so no refund window is defined now. The current release only releases held funds after confirmed payment failure, following Failed → Refunded. A Completed payment remains final. US28 stays as a future requirement. |
| 5 | What is the exact CSV format for NetCo batch files (fields, delimiter, encoding)? | §2.4 | Defer NetCo batch payments. Implement the three required billers—ElectroCo, AquaCo and TopUpNet. A NetCo submission/result-file contract will be defined only if that optional integration is selected later. |
| 6 | How do agents (shops) authenticate differently from customers? | §2.1 | Agents use the same email/password login and JWT mechanism as customers. Role-based permissions distinguish agent operations from customer operations. Agent and staff accounts are pre-provisioned for the prototype; public registration creates customer accounts only. |
| 7 | What authentication/authorization mechanism to use (JWT, session-based, OAuth2)? | §3.4 | Use Spring Security with JWT access tokens, BCrypt password hashes and role-based authorization. Token expiry is configurable, initially 15 minutes, with no refresh-token workflow initially. Check current account restrictions on protected requests so an existing valid token cannot bypass a block or disabled account. |
| 8 | What push-notification infrastructure (FCM, APNs, mock)? | FR-22 | Use mock SMS and push providers for the prototype, clearly identifying delivery as simulated. Store delivery results and retry failed notifications up to three times after the initial attempt, stopping on success. After exhausted retries, mark them UNDELIVERED; payment state remains unchanged. |
| 9 | What is the exact format of the settlement file for reconciliation? | §2.2 step 9 | Use UTF-8, comma-separated CSV with the header payment\_reference,biller\_reference,bill\_amount,currency,status,settlement\_date. Amounts use two decimal places, currency is EGP, status is SUCCESS or FAILED, and dates use YYYY-MM-DD. Supply one complete, final file per biller/day. Compare bill amounts excluding fees. Only a valid file covering the payment may establish its absence as failure; missing or invalid files must not trigger refunds. |
| 10 | Is the promotion configuration done via API, config file, or database? | §2.6 | An Admin manages promotions through an API backed by the database, using biller-scoped PROMOTION rows in fee\_rules. An enabled promotion overrides the normal service fee with zero during its configured period—start included, end excluded. Changes apply to new payments without redeployment. |
| 11 | What happens to the agent commission when a payment is refunded? | FR-17, FR-27 | Commission is credited only when a payment completes. A failed payment earns no commission, so releasing its hold requires no commission reversal. Treatment of commission after a completed-payment refund remains deferred with that optional feature. |
| 12 | Should the velocity-rule block affect only payments or also inquiries? | §2.6 | Only distinct new payment attempts count toward velocity, including agent-assisted attempts for the customer; inquiries and idempotent replays do not. Reject the sixth attempt within 60 seconds and block for 10 minutes. While blocked, deny login and protected customer operations, including inquiries, even with an existing JWT. Background callbacks, retries, reconciliation and financial resolution continue. Velocity expiry must not remove a manual restriction. |

