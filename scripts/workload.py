#!/usr/bin/env python3
"""Z6 workload measurement driver (Mariam Azzam).

Drives an open-loop ElectroCo payment workload against a running PayLink
stack whose synthetic customers were prepared by
``com.paylink.load.PrepareWallets`` (see docs/phase-2/evidence.md, K5 load
fixture section). Customers are funded with 2,000.00 EGP each; one payment
totals 352.50 EGP (350.00 fixture bill + 2.50 fee), so at most 4 payments per
customer are issued by default — inside the wallet balance, the VERIFIED
30,000.00 EGP daily limit, and the 5-attempts-per-60s velocity cap
(customers are used round-robin, so each customer is also spaced out in
time).

For every scheduled payment the driver creates a fresh bill inquiry, pays
its quote with a distinct Idempotency-Key, and records the admission
latency/status. After the run it polls every admitted reference until it
reaches a terminal state (or the outcome timeout expires) and reports the
outcome distribution honestly — including how far the achieved admission
rate fell short of the requested rate, if it did.

Tokens and the load password are held in memory only and never printed.
Give the manifest/results paths on a disposable local stack; do not point
this at any shared/host deployment.

Example (full plan run):

    python scripts/workload.py \
        --manifest k5-load-manifest-1500.json \
        --rate 100 --duration 60 \
        --output z6-workload-results.json

The password is read from the PAYLINK_LOAD_PASSWORD environment variable,
the same one PrepareWallets used.
"""

import argparse
import json
import math
import os
import statistics
import sys
import threading
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone

TERMINAL = {"Completed", "Refunded", "Rejected"}


def call(base_url, method, path, body=None, token=None, idempotency_key=None):
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(base_url + path, data=data, method=method)
    request.add_header("Content-Type", "application/json")
    if token:
        request.add_header("Authorization", f"Bearer {token}")
    if idempotency_key:
        request.add_header("Idempotency-Key", idempotency_key)
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            return response.status, json.loads(response.read() or b"{}")
    except urllib.error.HTTPError as error:
        raw = error.read()
        try:
            return error.code, json.loads(raw or b"{}")
        except json.JSONDecodeError:
            return error.code, {"raw": raw.decode(errors="replace")}
    except (urllib.error.URLError, TimeoutError, OSError) as error:
        return 0, {"error": type(error).__name__}


def percentile(sorted_values, percent):
    if not sorted_values:
        return None
    rank = max(0, math.ceil(percent / 100 * len(sorted_values)) - 1)
    return sorted_values[rank]


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--base-url", default="http://localhost:8080")
    parser.add_argument("--manifest", required=True)
    parser.add_argument("--password-env", default="PAYLINK_LOAD_PASSWORD")
    parser.add_argument("--rate", type=float, default=100.0, help="payments/second")
    parser.add_argument("--duration", type=int, default=60, help="run length in seconds")
    parser.add_argument("--total", type=int, default=None, help="override planned payments")
    parser.add_argument("--payments-per-customer", type=int, default=4)
    parser.add_argument("--concurrency", type=int, default=50)
    parser.add_argument("--outcome-timeout", type=int, default=600,
                        help="max seconds to poll admitted payments to a terminal state")
    parser.add_argument("--output", required=True)
    args = parser.parse_args()

    password = os.environ.get("PAYLINK_LOAD_PASSWORD")
    if not password:
        print(f"Error: {args.password_env} must be set", file=sys.stderr)
        return 1

    with open(args.manifest, encoding="utf-8") as handle:
        manifest = json.load(handle)
    customers = manifest["customers"]
    run_id = manifest.get("runId", "workload")

    planned = args.total if args.total else int(round(args.rate * args.duration))
    needed = math.ceil(planned / args.payments_per_customer)
    if len(customers) < needed:
        print(f"Error: manifest has {len(customers)} customers but {needed} are needed "
              f"for {planned} payments", file=sys.stderr)
        return 1
    customers = customers[:needed]
    print(f"Planned payments: {planned} over ~{args.duration}s at {args.rate}/s "
          f"using {needed} customers ({args.payments_per_customer} each max)")

    base_url = args.base_url.rstrip("/")

    tokens = [None] * needed
    login_errors = []
    lock = threading.Lock()

    def login(index):
        status, body = call(base_url, "POST", "/api/v1/auth/login",
                            {"email": customers[index]["email"], "password": password})
        token = body.get("accessToken") if status == 200 else None
        with lock:
            if token:
                tokens[index] = token
            else:
                login_errors.append((index, status))

    with ThreadPoolExecutor(max_workers=args.concurrency) as pool:
        list(pool.map(login, range(needed)))
    if login_errors:
        print(f"Error: {len(login_errors)} logins failed (first status "
              f"{login_errors[0][1]}); aborting before the run", file=sys.stderr)
        return 1
    print(f"Logged in {needed} customers")

    results = []

    def pay(index):
        scheduled_offset = index / args.rate
        wait = scheduled_offset - (time.monotonic() - started_at)
        if wait > 0:
            time.sleep(wait)
        customer_index = index % needed
        token = tokens[customer_index]
        t0 = time.monotonic()
        status, body = call(base_url, "POST", "/api/v1/bill-inquiries", {
            "billerCode": "ELECTROCO",
            "serviceCode": "ELECTRICITY",
            "inputs": {"meter_number": "1000000001"},
        }, token=token)
        if status != 200:
            record(index, customer_index, scheduled_offset, t0, status, None, None, "inquiry")
            return
        quote_id = body.get("quoteId")
        if not quote_id:
            record(index, customer_index, scheduled_offset, t0, status, None, None, "inquiry")
            return
        status, body = call(base_url, "POST", "/api/v1/payments",
                            {"quoteId": quote_id}, token=token,
                            idempotency_key=f"z6-workload-{run_id}-{index}")
        admitted = status in (200, 201, 202)
        record(index, customer_index, scheduled_offset, t0, status,
               body.get("reference") if admitted else None,
               body.get("reference") if admitted else None, None if admitted else "pay")

    def record(index, customer_index, scheduled_offset, t0, status, reference, _unused, stage):
        done = time.monotonic()
        with lock:
            results.append({
                "index": index,
                "customerIndex": customer_index,
                "scheduledOffsetSec": round(scheduled_offset, 3),
                "admissionOffsetSec": round(done - started_at, 3),
                "latencyMs": round((done - t0) * 1000, 1),
                "httpStatus": status,
                "stage": stage,
                "reference": reference,
            })

    started_at = time.monotonic()
    started_wall = datetime.now(timezone.utc).isoformat()
    with ThreadPoolExecutor(max_workers=args.concurrency) as pool:
        list(pool.map(pay, range(planned)))
    run_elapsed = time.monotonic() - started_at

    admitted = [r for r in results if r["reference"]]
    errors = [r for r in results if not r["reference"]]
    per_second = [0] * int(math.ceil(run_elapsed)) if planned else []
    for record_item in admitted:
        bucket = int(record_item["admissionOffsetSec"])
        while bucket >= len(per_second):
            per_second.append(0)
        per_second[bucket] += 1
    window = per_second[:args.duration]
    latencies = sorted(r["latencyMs"] for r in admitted)
    stats = {
        "planned": planned,
        "admitted": len(admitted),
        "errors": len(errors),
        "runElapsedSec": round(run_elapsed, 1),
        "achievedAcceptedPerSecInWindow": round(len(admitted) / args.duration, 2) if args.duration else 0,
        "perSecondAccepted": window,
        "peakPerSecondAccepted": max(window) if window else 0,
        "latencyMs": {
            "min": round(latencies[0], 1) if latencies else None,
            "p50": round(percentile(latencies, 50), 1) if latencies else None,
            "p95": round(percentile(latencies, 95), 1) if latencies else None,
            "max": round(latencies[-1], 1) if latencies else None,
        },
    }
    print(f"Run done in {stats['runElapsedSec']}s: admitted={len(admitted)} "
          f"errors={len(errors)} p95={stats['latencyMs']['p95']}ms")

    outcomes = {}
    pending = {r["reference"]: tokens[r["customerIndex"]] for r in admitted}
    outcome_started = time.monotonic()
    while pending and time.monotonic() - outcome_started < args.outcome_timeout:
        refs = list(pending.keys())

        def poll(reference):
            status, body = call(base_url, "GET", f"/api/v1/payments/{reference}",
                                token=pending[reference])
            return reference, (body.get("status") if status == 200 else f"HTTP{status}")

        with ThreadPoolExecutor(max_workers=args.concurrency) as pool:
            for reference, status in pool.map(poll, refs):
                if status in TERMINAL:
                    outcomes[status] = outcomes.get(status, 0) + 1
                    del pending[reference]
                elif status.startswith("HTTP"):
                    outcomes[status] = outcomes.get(status, 0) + 1
                    del pending[reference]
        if pending:
            print(f"Outcomes so far: {outcomes}; still pending: {len(pending)}")
            time.sleep(10)
    for reference in pending:
        outcomes["pending"] = outcomes.get("pending", 0) + 1

    summary = {
        "runId": run_id,
        "baseUrl": base_url,
        "startedAtUtc": started_wall,
        "gitSha": os.environ.get("Z6_WORKLOAD_SHA", "unset"),
        "rateRequested": args.rate,
        "durationSec": args.duration,
        "customersUsed": needed,
        "paymentsPerCustomerMax": args.payments_per_customer,
        "mix": {"billerCode": "ELECTROCO", "serviceCode": "ELECTRICITY"},
        "run": stats,
        "errorsByStageAndStatus": dict(sorted(
            {(f"{r['stage']}:{r['httpStatus']}"): sum(
                1 for e in errors if e["stage"] == r["stage"] and e["httpStatus"] == r["httpStatus"])
             for r in errors}.items())),
        "outcomes": outcomes,
        "outcomeElapsedSec": round(time.monotonic() - outcome_started, 1),
        "targetMet": (
            len(admitted) == planned
            and all(count >= args.rate * 0.95 for count in window[:args.duration])
            and not pending
        ),
    }
    with open(args.output, "w", encoding="utf-8") as handle:
        json.dump(summary, handle, indent=2)
        handle.write("\n")
    print(f"Outcomes: {outcomes} (outcome phase {summary['outcomeElapsedSec']}s)")
    print(f"Target (rate sustained, all admitted, all terminal) met: {summary['targetMet']}")
    print(f"Wrote {args.output}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
