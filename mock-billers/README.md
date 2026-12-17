# Mock Billers

These standalone servers simulate the providers in [the biller contracts](../docs/context/billers.md).

| Biller    | Service            | Protocol               | Status             |
|-----------|--------------------|------------------------|--------------------|
| ElectroCo | Electricity bills  | REST / JSON            | [v2](#electroco-v2) (v1 retained) |
| AquaCo    | Water bills        | SOAP-style XML / HTTP  | [v1](#aquaco-v1)   |
| TopUpNet  | Mobile top-up      | REST / JSON (async)    | [v1](#topupnet-v1) |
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
| `ELECTROCO_SIGNING_SECRET` | `paylink-local-electroco-secret` | Local HMAC key for the v2 signature |

## ElectroCo v2

The v2 wire is the one PayLink's ElectroCo adapter uses. Amounts are integer
piasters (`350.00` EGP is `35000`), field names changed, and every request must
carry an `X-ElectroCo-Signature` header. The v1 routes above stay available as
the saved baseline.

Sign every request with HMAC-SHA256 using `ELECTROCO_SIGNING_SECRET`. The signed
bytes are UTF-8 `METHOD` + newline + the raw request path + newline + the raw
request body (empty for `GET`). Send lowercase hex in `X-ElectroCo-Signature`.
The mock checks the signature before reading the body or touching payments:
a missing, malformed or mismatched signature returns `401` and has no effect.

| Request | JSON body | Response (`200`) |
|---|---|---|
| `POST /v2/inquiries` | `{"meterId":"1000000001"}` | `{"amountPiasters":35000,"invoiceRef":"EL-INV-1000000001"}` |
| `POST /v2/payments` | `{"requestRef":"PL-001","meterId":"1000000001","amountPiasters":35000}` | `{"status":"CONFIRMED","receiptRef":"EL-PL-001"}` |
| `GET /v2/payments/PL-001` | — | `{"status":"CONFIRMED","receiptRef":"EL-PL-001"}` |

`amountPiasters` must be a positive JSON integer; decimals such as `35000.5`
and strings such as `"35000"` return `400`. The `1000000001` / `1000000012`
fixtures, replay rules, `409` conflicts and `404` unknown references behave as
in v1.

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

## TopUpNet v1

Run from the PayLink repository root:

```sh
docker build -t paylink-topupnet:v1 mock-billers/topupnet
docker run -d --name topupnet -p 127.0.0.1:8083:8080 paylink-topupnet:v1
```

The build runs the contract tests. The container serves `http://localhost:8083`
and checks its own `/health` route. To make it reachable as `http://topupnet:8080`
from the running PayLink containers, add `--network paylink_project_default`
before the image name in `docker run`. The mock needs no database.

TopUpNet is asynchronous: the create call only accepts the request, and the
final result arrives later as a JSON callback to the `callbackUrl` supplied in
that request. The callback URL must be absolute and use `http` or `https`. The
real provider calls back minutes later; the mock waits three seconds by default
so tests stay fast.

### Request and response examples

Send JSON with `Content-Type: application/json`. Send the top-up principal in
EGP without the PayLink fee.

| Request | JSON body | Response (`202`) |
|---|---|---|
| `GET /health` | — | `{"status":"UP"}` |
| `POST /v1/topups` | `{"phoneNumber":"01000000001","reference":"PL-001","amountEgp":"50.00","callbackUrl":"http://localhost:9000/callbacks"}` | `{"status":"ACCEPTED","providerRef":"TU-PL-001"}` |
| `GET /v1/topups/PL-001` | — | `{"reference":"PL-001","providerRef":"TU-PL-001","status":"PENDING"}` |

After the configured delay the mock posts one of these to the callback URL:

```json
{"reference":"PL-001","providerRef":"TU-PL-001","status":"SUCCESS"}
{"reference":"PL-001","providerRef":"TU-PL-001","status":"FAILED","reason":"PROVIDER_DECLINED"}
```

The status lookup returns `PENDING` until the callback has been produced, then
`SUCCESS` or `FAILED` (with `reason`).

Normal fixture: `01000000001` receives one `SUCCESS` callback. Failure fixture:
`01000000009` receives one `FAILED` callback with `PROVIDER_DECLINED`.
Double-callback fixture: `01000000012` receives the same `SUCCESS` callback
**twice**, so PayLink can prove the duplicate is ignored and logged (HC6).

The mock keeps one result per PayLink reference in memory until it restarts.
Repeating a top-up with the same phone, amount and callback URL returns the
same `providerRef` and schedules no second callback. Reusing the reference with
different details returns `409`. An unknown reference returns `404`. Invalid
requests — a phone that is not eleven digits starting with `01`, a malformed
reference, a nonpositive amount, a missing callback URL or a non-http(s) URL —
return `400`.

| Environment variable | Default | Controls |
|---|---|---|
| `TOPUPNET_CALLBACK_DELAY` | `3s` | How long the mock waits before calling back |
| `TOPUPNET_FAILURE_PHONE_NUMBER` | `01000000009` | Phone whose callback is `FAILED` |
| `TOPUPNET_DOUBLE_CALLBACK_PHONE_NUMBER` | `01000000012` | Phone that receives two `SUCCESS` callbacks |
