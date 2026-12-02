#!/usr/bin/env bash
# Chaos run against a running stack (docker compose --profile app up -d --build).
#
#   phase 1  baseline       all gateways healthy
#   phase 2  degraded       gw_b success rate 0.2
#   phase 3  timeouts       gw_b hangs on every call (timeout rate 1.0)
#   phase 4  recovered      gw_b back to success rate 0.95
#
# Steady load runs throughout. After each phase it records what routing did and what the money
# invariants say. Numbers printed here come from this run on synthetic traffic, nothing else.
#
# Env: API (http://localhost:8080), GW_B_ADMIN (http://localhost:9002), RPS (10), PHASE_SECONDS (120).
set -euo pipefail

API=${API:-http://localhost:8080}
GW_B_ADMIN=${GW_B_ADMIN:-http://localhost:9002}
RPS=${RPS:-10}
PHASE_SECONDS=${PHASE_SECONDS:-120}
PY=$(command -v python3 || command -v python)
OUT=$(mktemp -d)
BANKS=(HDFC ICICI SBI AXIS)
METHODS=(card upi upi netbanking)

configure_gw_b() {
  curl -fsS -m 5 -X PUT "$GW_B_ADMIN/admin/config" -H 'Content-Type: application/json' -d "$1" >/dev/null
}

INTERVAL=$("$PY" -c "print(1/$RPS)")

load() {
  local i=0
  while true; do
    i=$((i + 1))
    local key="chaos-$$-$i"
    local amount=$(( (RANDOM % 5000 + 1) * 100 ))
    curl -s -m 5 -o /dev/null -X POST "$API/v1/payments" \
      -H 'Content-Type: application/json' -H "Idempotency-Key: $key" \
      -d "{\"amount_minor\":$amount,\"currency\":\"INR\",\"order_id\":\"ord_$key\",\"payment_method\":\"${METHODS[$((RANDOM % 4))]}\",\"bank\":\"${BANKS[$((RANDOM % 4))]}\"}" &
    sleep "$INTERVAL"
  done
}

snapshot() {
  curl -fsS -m 10 "$API/ops/gateways?window=1m" >"$OUT/$1.gateways.json"
  curl -fsS -m 10 "$API/ops/summary" >"$OUT/$1.summary.json"
}

run_phase() {
  local name=$1 config=$2
  echo "== $(date -u +%H:%M:%S) phase $name: gw_b <- $config (${PHASE_SECONDS}s)"
  configure_gw_b "$config"
  sleep "$PHASE_SECONDS"
  snapshot "$name"
}

curl -fsS -m 5 "$API/actuator/health" >/dev/null || { echo "PayRoute is not reachable at $API"; exit 1; }
configure_gw_b '{"success_rate":0.95,"timeout_rate":0,"error_rate":0,"latency_ms":120}'

load &
LOAD_PID=$!
trap 'kill $LOAD_PID 2>/dev/null || true; configure_gw_b "{\"success_rate\":0.95,\"timeout_rate\":0}" || true' EXIT

run_phase 1-baseline  '{"success_rate":0.95,"timeout_rate":0}'
run_phase 2-degraded  '{"success_rate":0.2,"timeout_rate":0}'
run_phase 3-timeouts  '{"success_rate":0.95,"timeout_rate":1.0,"hang_ms":12000}'
run_phase 4-recovered '{"success_rate":0.95,"timeout_rate":0}'

kill $LOAD_PID 2>/dev/null || true
echo "Waiting 30s for in-flight payments and the resolver..."
sleep 30
snapshot final

"$PY" - "$OUT" "$RPS" "$PHASE_SECONDS" <<'PYEOF'
import json, os, sys
out, rps, secs = sys.argv[1], sys.argv[2], sys.argv[3]
def load(name, kind):
    with open(os.path.join(out, f"{name}.{kind}.json")) as f:
        return json.load(f)
def pct(v):
    return "  n/a" if v is None else f"{100 * v:5.1f}%"
print()
print(f"Chaos report: synthetic load at ~{rps} payments/s, {secs}s per phase, gateway figures over the last 1 minute of each phase.")
print(f"{'phase':<14}{'gw_b state':<13}{'gw_b share':>11}{'gw_b ok':>9}{'gw_a share':>11}{'gw_c share':>11}")
for phase in ["1-baseline", "2-degraded", "3-timeouts", "4-recovered"]:
    g = {r["name"]: r for r in load(phase, "gateways")["gateways"]}
    b = g.get("gw_b", {})
    print(f"{phase:<14}{b.get('circuit_state', '?'):<13}{pct(b.get('traffic_share')):>11}{pct(b.get('success_rate')):>9}"
          f"{pct(g.get('gw_a', {}).get('traffic_share')):>11}{pct(g.get('gw_c', {}).get('traffic_share')):>11}")
s = load("final", "summary")
print()
print("Invariants after the run:")
print(f"  ledger imbalance (paise)   {s['ledger_imbalance']}   (must be 0)")
print(f"  duplicate charges          {s['duplicate_charges']}   (detected and flagged, never double-recorded)")
print(f"  unresolved PENDING         {s['unresolved_pending']}   (timeouts still being resolved against the gateway)")
print(f"  manual review              {s['manual_review']}")
print(f"  webhook dead letters       {s['webhook_dead_letters']}")
print(f"  payments today             {s['payments_today']}")
PYEOF
echo "Raw snapshots: $OUT"
