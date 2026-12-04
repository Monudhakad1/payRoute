"use client";

import Link from "next/link";
import { StatTile } from "@/components/StatTile";
import { api, formatMoney, pct } from "@/lib/api";
import { usePolling } from "@/lib/usePolling";

export default function Overview() {
  const { data: s, error } = usePolling(api.summary, 5000);
  return (
    <div className="space-y-6">
      <h1 className="text-xl font-semibold">Overview</h1>
      {error && <p className="text-sm" style={{ color: "var(--status-critical-text)" }}>✕ Cannot reach PayRoute: {error}</p>}
      {s && (
        <>
          <section className="grid grid-cols-2 gap-4 md:grid-cols-4">
            <StatTile label="Success rate, last hour" value={pct(s.success_rate_last_hour)} />
            <StatTile label="Payments today" value={s.payments_today.toLocaleString()} note={formatMoney(s.volume_today_minor)} />
            <StatTile label="Unresolved PENDING" value={String(s.unresolved_pending)} note="Outcome unknown; being asked of the gateway" alert={s.unresolved_pending > 0 ? "warning" : undefined} />
            <StatTile label="Manual review" value={String(s.manual_review)} alert={s.manual_review > 0 ? "warning" : undefined} />
          </section>
          <section className="grid grid-cols-2 gap-4 md:grid-cols-4">
            <StatTile label="Ledger imbalance" value={formatMoney(s.ledger_imbalance)} note="Must be zero" alert={s.ledger_imbalance === 0 ? "good" : "critical"} />
            <StatTile label="Duplicate charges detected" value={String(s.duplicate_charges)} alert={s.duplicate_charges > 0 ? "critical" : undefined} />
            <StatTile label="Webhook dead letters" value={String(s.webhook_dead_letters)} alert={s.webhook_dead_letters > 0 ? "warning" : undefined} />
            <StatTile label="Routing" value={s.routing_algorithm} note={`Exploration ${pct(s.exploration_share)} (bounded at 15%)`} />
          </section>
          <p className="text-sm text-ink-muted">
            See <Link className="text-accent hover:underline" href="/gateways">gateway health</Link> for routing over time, or{" "}
            <Link className="text-accent hover:underline" href="/incidents">ask the incident agent</Link>.
          </p>
        </>
      )}
    </div>
  );
}
