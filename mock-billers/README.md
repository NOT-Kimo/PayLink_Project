# Mock Billers

These standalone servers simulate the providers in [the biller contracts](../docs/context/billers.md).

| Biller    | Service            | Protocol               | Status             |
|-----------|--------------------|------------------------|--------------------|
| ElectroCo | Electricity bills  | REST / JSON            | [v1](#electroco-v1) |
| AquaCo    | Water bills        | SOAP-style XML / HTTP  | [v1](#aquaco-v1)   |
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

## AquaCo v1

Run from the PayLink repository root:

```sh
docker build -t paylink-aquaco:v1 mock-billers/aquaco
docker run -d --name aquaco -p 127.0.0.1:8082:8080 paylink-aquaco:v1
```

The build runs the contract tests. The container serves `http://localhost:8082`
and checks its own `/health` route. To make it reachable as `http://aquaco:8080`
from the running PayLink containers, add `--network paylink_project_default`
before the image name in `docker run`. The mock needs no database.

### Request and response examples

Send SOAP 1.1 XML with `Content-Type: text/xml`. Every operation is a child of
the SOAP body:

```xml
<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/">
  <soap:Body>
    <Payment>
      <CustomerNumber>2000000001</CustomerNumber>
      <PayLinkRef>PL-001</PayLinkRef>
      <AmountEGP>350.00</AmountEGP>
    </Payment>
  </soap:Body>
</soap:Envelope>
```

| Request | Body inside `soap:Body` | Response (`200`) |
|---|---|---|
| `GET /health` | — | `{"status":"UP"}` |
| `POST /soap` | `<Inquiry><CustomerNumber>2000000001</CustomerNumber></Inquiry>` | `<InquiryResponse><AmountEGP>350.00</AmountEGP><BillRef>AQ-INV-2000000001</BillRef></InquiryResponse>` |
| `POST /soap` | The `Payment` example above | `<PaymentResponse><Result>CONFIRMED</Result><Receipt>AQ-PL-001</Receipt></PaymentResponse>` |
| `POST /soap` | `<Status><PayLinkRef>PL-001</PayLinkRef></Status>` | `<StatusResponse><Result>CONFIRMED</Result><Receipt>AQ-PL-001</Receipt></StatusResponse>` |

Every reply is a SOAP 1.1 envelope around the element shown.

Normal fixture: `2000000001` is quoted `350.00` and pays that amount exactly.
Refusal fixture: `2000000009` is always refused. Any amount above the quoted
bill, for example `350.01`, is also refused with `<Result>REFUSED</Result><Code>OVER_BILL</Code>`.

Every payment reply waits 2.5 seconds; inquiries and status lookups answer at
once. The result is recorded before the delay, so a caller that times out can
look it up by the original PayLink reference. Repeating a payment with the same
customer and amount returns the same receipt. Reusing the reference with
different details returns `409`. An unknown reference returns `404`. Invalid
XML, an unknown operation, a customer number that is not ten digits, a missing
reference or a nonpositive amount return `400`. References may use letters,
digits, dots, dashes and underscores.

| Environment variable | Default | Controls |
|---|---|---|
| `AQUACO_BILL_AMOUNT_EGP` | `350.00` | Amount quoted for any ten-digit customer number |
| `AQUACO_REFUSAL_CUSTOMER_NUMBER` | `2000000009` | Customer whose payments are always refused |
| `AQUACO_PAYMENT_DELAY` | `2500ms` | How long every payment reply waits |
