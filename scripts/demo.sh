#!/usr/bin/env bash
# PayLink demo CLI (Z6, Mariam Azzam).
#
# Usage:
#   ./scripts/demo.sh success   # register -> login -> top up -> inquire -> pay -> poll
#   ./scripts/demo.sh refund    # same start, then AquaCo refusal -> Refunded
#
# The stack must already be running:
#   docker compose up --build --wait
# and login must be enabled on the app (PAYLINK_LOGIN_JWT_SIGNING_KEY set in
# .env, at least 32 random bytes, Base64). See README.md.
#
# Each run creates one fresh synthetic customer (unique email/phone), tops up
# 500.00 EGP with the demo card token, and never prints tokens or passwords.
#
# Current limitation (honest): the inquiry/payment/status endpoints are not
# on main yet (they exist only on ElSayed's feat/payment-lifecycle branch,
# inquiry via a fixture biller, with no GET /payments/{reference} and no
# outcome publisher). The payment half below is therefore guarded by
# PAYLINK_DEMO_PAYMENT_ENABLED=true and exits 3 (blocked) until that branch
# merges; the register/login/top-up/wallet half is fully exercised today.

set -euo pipefail

MODE="${1:-success}"
if [ "$MODE" != "success" ] && [ "$MODE" != "refund" ]; then
  echo "Usage: $0 success|refund" >&2
  exit 2
fi

BASE_URL="${PAYLINK_DEMO_BASE_URL:-http://localhost:${SERVER_PORT:-8080}}"
PAYMENT_ENABLED="${PAYLINK_DEMO_PAYMENT_ENABLED:-false}"

suffix="$(date +%s)"
email="demo${suffix}@example.test"
phone="010$(printf %s "$suffix" | tail -c 8)"
password="DemoPass123!"
display_name="Demo Customer ${suffix}"

body_file="$(mktemp)"
trap 'rm -f "$body_file"' EXIT

# --- helpers ---------------------------------------------------------------

# http METHOD path [curl args...] ; body lands in $body_file, status on stdout.
http() {
  local method="$1" path="$2"
  shift 2
  curl -sS -o "$body_file" -w '%{http_code}' \
    -X "$method" "${BASE_URL}${path}" "$@"
}

# Extract the first string value of "field":"value" from $body_file.
json_field() {
  sed -n "s/.*\"$1\":\"\([^\"]*\)\".*/\1/p" "$body_file" | head -n 1
}

expect_status() {
  local actual="$1" expected="$2" what="$3"
  if [ "$actual" != "$expected" ]; then
    echo "FAIL: ${what} expected HTTP ${expected}, got ${actual}: $(cat "$body_file")" >&2
    exit 1
  fi
}

# --- preflight -------------------------------------------------------------

code="$(http GET /actuator/health)"
expect_status "$code" "200" "health check"
echo "Stack healthy at ${BASE_URL}"

# --- register + login ------------------------------------------------------

code="$(http POST /api/v1/auth/register \
  -H 'Content-Type: application/json' \
  -d "{\"displayName\":\"${display_name}\",\"email\":\"${email}\",\"phone\":\"${phone}\",\"password\":\"${password}\"}")"
expect_status "$code" "201" "register"
echo "Registered synthetic customer ${email}"

code="$(http POST /api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d "{\"email\":\"${email}\",\"password\":\"${password}\"}")"
expect_status "$code" "200" "login"
token="$(json_field accessToken)"
if [ -z "$token" ]; then
  echo "FAIL: login response contained no accessToken" >&2
  exit 1
fi
auth_header="Authorization: Bearer ${token}"
echo "Logged in (token captured, not printed)"

# --- top up 500.00 EGP -----------------------------------------------------

code="$(http POST /api/v1/wallet/topups/card \
  -H 'Content-Type: application/json' \
  -H "${auth_header}" \
  -H "Idempotency-Key: demo-topup-${suffix}" \
  -d '{"amount":"500.00","paymentToken":"demo-approved"}')"
case "$code" in
  200 | 201) ;;
  *)
    echo "FAIL: card top-up expected HTTP 200/201, got ${code}: $(cat "$body_file")" >&2
    exit 1
    ;;
esac
echo "Card top-up 500.00 EGP accepted"

code="$(http GET /api/v1/wallet -H "${auth_header}")"
expect_status "$code" "200" "wallet read"
available="$(json_field available)"
held="$(json_field held)"
echo "Wallet after top-up: available=${available} held=${held}"
if [ "$available" != "500.00" ] || [ "$held" != "0.00" ]; then
  echo "FAIL: expected available=500.00 held=0.00 after top-up" >&2
  exit 1
fi

# --- payment half (guarded until the payments flow merges) -----------------

if [ "$PAYMENT_ENABLED" != "true" ]; then
  cat <<'BLOCKED'
BLOCKED (expected for now): inquiry/payment steps are not on main yet.
  Missing on main: POST /api/v1/bill-inquiries, POST /api/v1/payments,
  GET /api/v1/payments/{reference}, and a PaymentOutcome publisher.
  They exist only on feat/payment-lifecycle (fixture inquiry, admission
  only, no status endpoint/publisher yet). Re-run with
  PAYLINK_DEMO_PAYMENT_ENABLED=true after that branch merges and is verified.
Demo partially exercised: register/login/top-up/wallet above passed.
BLOCKED
  exit 3
fi

if [ "$MODE" = "success" ]; then
  inquiry_body='{"billerCode":"ELECTROCO","serviceCode":"ELECTRICITY","inputs":{"meter_number":"1000000001"}}'
  terminal_status="COMPLETED"
else
  inquiry_body='{"billerCode":"AQUACO","serviceCode":"WATER","inputs":{"customer_number":"2000000009"}}'
  terminal_status="REFUNDED"
fi

code="$(http POST /api/v1/bill-inquiries \
  -H 'Content-Type: application/json' \
  -H "${auth_header}" \
  -d "$inquiry_body")"
expect_status "$code" "200" "bill inquiry"
quote_id="$(json_field quoteId)"
bill_amount="$(json_field billAmount)"
fee="$(json_field fee)"
total="$(json_field total)"
echo "Quote ${quote_id}: bill=${bill_amount} fee=${fee} total=${total}"

code="$(http POST /api/v1/payments \
  -H 'Content-Type: application/json' \
  -H "${auth_header}" \
  -H "Idempotency-Key: demo-pay-${MODE}-${suffix}" \
  -d "{\"quoteId\":\"${quote_id}\"}")"
case "$code" in
  200 | 201 | 202) ;;
  *)
    echo "FAIL: payment admission expected 2xx, got ${code}: $(cat "$body_file")" >&2
    exit 1
    ;;
esac
reference="$(json_field reference)"
echo "Payment admitted, reference=${reference}"

attempt=0
while [ "$attempt" -lt 15 ]; do
  code="$(http GET "/api/v1/payments/${reference}" -H "${auth_header}")"
  expect_status "$code" "200" "payment status poll"
  status="$(json_field status)"
  echo "Payment status: ${status}"
  if [ "$status" = "$terminal_status" ]; then
    break
  fi
  case "$status" in
    COMPLETED | FAILED | REFUNDED | REJECTED)
      echo "FAIL: payment ended at ${status}, expected ${terminal_status}" >&2
      exit 1
      ;;
  esac
  attempt=$((attempt + 1))
  sleep 2
done
if [ "$status" != "$terminal_status" ]; then
  echo "FAIL: payment did not reach ${terminal_status} in time (last: ${status})" >&2
  exit 1
fi

code="$(http GET /api/v1/wallet -H "${auth_header}")"
expect_status "$code" "200" "final wallet read"
available="$(json_field available)"
held="$(json_field held)"
echo "Wallet at end: available=${available} held=${held}"
if [ "$held" != "0.00" ]; then
  echo "FAIL: expected held=0.00 at the end" >&2
  exit 1
fi
if [ "$MODE" = "success" ] && [ "$available" != "147.50" ]; then
  echo "FAIL: expected available=147.50 after 350.00 + 2.50 fee capture" >&2
  exit 1
fi
if [ "$MODE" = "refund" ] && [ "$available" != "500.00" ]; then
  echo "FAIL: expected available=500.00 restored after refund release" >&2
  exit 1
fi

echo "Demo ${MODE} completed: payment ${reference} is ${terminal_status}."
