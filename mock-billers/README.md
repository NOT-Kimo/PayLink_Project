# Mock Billers

These standalone servers simulate the providers in [the biller contracts](../docs/context/billers.md).

| Biller    | Service            | Protocol               | Status             |
|-----------|--------------------|------------------------|--------------------|
| ElectroCo | Electricity bills  | REST / JSON            | [v1](#electroco-v1) |
| AquaCo    | Water bills        | SOAP-style XML / HTTP  | Planned            |
| TopUpNet  | Mobile top-up      | REST / JSON (async)    | Planned            |
| NetCo     | Internet bills     | Daily batch CSV        | Future / Optional  |

## ElectroCo v1

Run from the PayLink repository root:

```sh
docker build -t paylink-electroco:v1 mock-billers/electroco
docker run -d --name electroco -p 127.0.0.1:8081:8080 paylink-electroco:v1
```

The build runs the contract tests. The container serves `http://localhost:8081`
and checks its own `/health` route. To make it reachable as `http://electroco:8080`
from the running PayLink containers, add `--network paylink_project_default`
before the image name in `docker run`. The mock needs no database.

### Request and response examples

Send JSON with `Content-Type: application/json`. The catalog field `meter_number`
is called `meterNumber` on the ElectroCo wire. Send the bill principal in EGP
without the PayLink fee.

| Request | JSON body | Response (`200`) |
|---|---|---|
| `GET /health` | — | `{"status":"UP"}` |
| `POST /v1/inquiries` | `{"meterNumber":"1000000001"}` | `{"amountEgp":"350.00","invoiceRef":"EL-INV-1000000001"}` |
| `POST /v1/payments` | `{"reference":"PL-001","meterNumber":"1000000001","amountEgp":"350.00"}` | `{"status":"CONFIRMED","providerRef":"EL-PL-001"}` |
| `GET /v1/payments/PL-001` | — | `{"status":"CONFIRMED","providerRef":"EL-PL-001"}` |

Normal fixture: `1000000001` confirms immediately. Slow fixture: `1000000012`
quotes the same amount but delays the **payment reply** by 12 seconds. If the
caller times out, query the original PayLink reference: the result is recorded
before the delay. Looking up a reference never submits a payment.

The mock keeps one result per reference in memory until it restarts. Repeating
a payment with the same meter and amount returns the same receipt. Reusing the
reference with a different meter or amount returns `409`. An unknown reference
returns `404`. Invalid requests (for example, a meter other than ten digits, a
missing reference on payment or a nonpositive amount) return `400`.

| Environment variable | Default | Controls |
|---|---|---|
| `ELECTROCO_BILL_AMOUNT_EGP` | `350.00` | Amount quoted for a ten-digit meter |
| `ELECTROCO_SLOW_METER_NUMBER` | `1000000012` | Meter whose payment reply is delayed |
| `ELECTROCO_SLOW_PAYMENT_DELAY` | `12s` | How long that reply waits |
