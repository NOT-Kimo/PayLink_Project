## 3. Requirements

### 3.1 Modules (minimum 6)

Each module has its own package or service, its own tests and a clear public interface.

| Module | Responsibility |
|---|---|
| Accounts and Wallet | Customers, agents, verification levels, wallets, ledger entries, holds, top-ups, refunds |
| Biller Catalog | Billers, services, required input fields (meter number, phone number), min and max amounts, active or disabled |
| Payment Processing | Payment life cycle, idempotency, orchestration of the steps in section 2.2 |
| Biller Integration | One adapter per biller that hides its protocol; timeout, retry and callback handling |
| Fees and Commissions | Fee calculation (fixed, percentage, tiered, promotion) and agent commission |
| Notifications | SMS, email and push messages with retry; message templates |
| Fraud Checks (extra) | Daily limit, velocity and blocked-account checks as a chain of rules |
| Reconciliation (extra) | Nightly comparison with settlement files and a difference report |

### 3.2 Functional requirements (minimum 25 user stories)

Turn the list below into at least 25 user stories with acceptance criteria in Phase 1. You may add more; you may not remove the ones marked Must.

| ID | Requirement | Priority |
|---|---|---|
| FR-1 | A customer can register and has a basic verification level | Must |
| FR-2 | A customer can be upgraded to verified, which raises limits | Should |
| FR-3 | A customer can view wallet balance (available and held) and transaction history | Must |
| FR-4 | A customer can top up the wallet (simulated card or agent cash) | Must |
| FR-5 | Every balance change creates a ledger entry; balances are computed from the ledger | Must |
| FR-6 | An admin can add, edit and disable billers and services | Must |
| FR-7 | A customer can see the list of billers and the input fields each requires | Must |
| FR-8 | A customer can run a bill inquiry and see the amount, fee and total before paying | Must |
| FR-9 | A customer can pay a bill from the wallet | Must |
| FR-10 | A repeated request with the same idempotency key returns the original result | Must |
| FR-11 | A payment follows the life cycle in section 2.5 and no other transitions | Must |
| FR-12 | Funds are held before the biller is called and released if the payment fails | Must |
| FR-13 | A payment that times out becomes Unknown and is re-queried by the retry rules | Must |
| FR-14 | The system accepts asynchronous callbacks from TopUpNet and ignores duplicates | Must |
| FR-15 | The system supports at least 3 billers with different formats (ElectroCo, AquaCo, TopUpNet); NetCo batch is optional | Must |
| FR-16 | Fees follow the rules in section 2.6, including the promotion period | Must |
| FR-17 | An agent can pay on behalf of a customer and earns commission | Should |
| FR-18 | Payments above the single-payment limit or the daily limit are rejected with a clear reason | Must |
| FR-19 | More than 5 payments in 60 seconds blocks the account for 10 minutes | Should |
| FR-20 | A support employee can search a payment by reference and see its full history | Must |
| FR-21 | A support employee can block and unblock an account | Should |
| FR-22 | A customer receives an SMS and a push message on completion and on failure | Must |
| FR-23 | Failed notifications are retried 3 times then marked undelivered | Should |
| FR-24 | An admin can edit fee and limit values without redeploying | Should |
| FR-25 | Every money movement and admin action is written to an audit log | Must |
| FR-26 | The system produces a daily reconciliation report from a settlement file | Should |
| FR-27 | A customer can request a refund of a completed payment; support approves it | Could |
| FR-28 | An admin can view daily totals: payments, fees earned, commissions paid, failures per biller | Could |

### 3.3 Non-functional requirements

Choose and measure at least 6 in Phase 1. The following are the expected ones; your tests or reports must show the number.

| Quality | Target |
|---|---|
| Correctness | Zero double charges and zero negative balances in the concurrency and duplicate tests |
| Performance | 100 payments per second sustained for 1 minute against the mock billers |
| Resilience | A biller outage does not stop payments to other billers |
| Modifiability | Adding a biller touches only the Biller Integration module and configuration |
| Auditability | 100% of money movements have an audit record with who, when and why |
| Testability | At least 70% line coverage on domain logic, measured in CI |

### 3.4 Technical requirements

- **Language and framework:** your choice (Java Spring Boot, .NET, Node NestJS or Python FastAPI), declared in Phase 1 and fixed afterwards.
- **Database:** a relational database with at least 10 tables, schema migrations stored in the repository.
- **API:** at least 20 REST endpoints documented with OpenAPI, plus one asynchronous flow (a queue, or events inside the application first, then through a broker in Phase 2).
- **Design patterns:** at least 5 different patterns applied for a real reason. Suggested: Adapter and Factory (billers), Strategy (fees), State (payment), Chain of Responsibility (fraud checks), Observer (notifications), Command (retries).
- **Architecture:** design a layered or hexagonal modular monolith in Phase 1 and build it first in Phase 2; then evolve at least Notifications and Reconciliation to an event-driven or service-based style, with an architecture decision record explaining the choice and the alternatives.
- **Docker:** a Dockerfile for each runnable component and one docker compose file that starts the application, the database and the mock billers.
- **CI/CD:** a GitHub Actions workflow that builds, lints, tests, reports coverage, builds images and deploys the stack locally.
- **Tests:** unit tests, integration tests for the API and database, and one automated test for each hard case in section 2.7.
- **UI:** a simple web page or a command-line client is enough. Marks are for the backend.
