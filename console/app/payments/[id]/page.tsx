"use client";

import Link from "next/link";
import { use } from "react";
import { PaymentStatusBadge } from "@/components/StatusBadge";
import { api, formatMoney, time } from "@/lib/api";
import { usePolling } from "@/lib/usePolling";

export default function PaymentDetailPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = use(params);
  const { data, error } = usePolling(() => api.payment(id), 5000, [id]);
  if (error) return <p className="text-sm" style={{ color: "var(--status-critical-text)" }}>✕ {error}</p>;
  if (!data) return <p className="text-sm text-ink-muted">Loading…</p>;
  const { timeline: t, ledger_entries: ledger, webhooks } = data;
  const p = t.payment;
  const debits = ledger.reduce((a, e) => a + e.debit_minor, 0);
  const credits = ledger.reduce((a, e) => a + e.credit_minor, 0);

  const card = "rounded-lg border border-line bg-surface-1";
  return (
    <div className="space-y-6">
      <Link href="/payments" className="text-sm text-accent hover:underline">← Payments</Link>
      <div className="flex flex-wrap items-baseline gap-4">
        <h1 className="font-mono text-lg font-semibold">{p.public_id}</h1>
        <PaymentStatusBadge status={p.status} />
        <span className="tabular text-lg">{formatMoney(p.amount_minor, p.currency)}</span>
      </div>
      <dl className={`${card} grid grid-cols-2 gap-x-6 gap-y-2 p-4 text-sm md:grid-cols-4`}>
        {[["Order", p.order_id], ["Method", p.payment_method], ["Bank", p.bank], ["Gateway", p.gateway ?? "—"],
          ["Idempotency key", t.idempotency_key], ["Created", time(p.created_at)], ["Status polls", String(t.poll_count)],
          ["Next poll", time(t.next_poll_at)]].map(([k, v]) => (
          <div key={k}><dt className="text-xs text-ink-muted">{k}</dt><dd className="truncate font-mono text-xs">{v}</dd></div>
        ))}
      </dl>

      <section className={card}>
        <h2 className="border-b border-line px-4 py-2 text-sm font-medium">State transitions</h2>
        <ol className="divide-y divide-line text-sm">
          {t.transitions.map((tr) => (
            <li key={tr.seq} className="flex gap-4 px-4 py-2">
              <span className="tabular w-20 text-ink-muted">{time(tr.occurred_at)}</span>
              <span className="w-56 font-mono text-xs">{tr.from ?? "∅"} → {tr.to}</span>
              <span className="text-ink-muted">{tr.reason.toLowerCase().replaceAll("_", " ")}{tr.detail ? ` · ${tr.detail}` : ""}</span>
            </li>
          ))}
        </ol>
      </section>

      <section className={card}>
        <h2 className="border-b border-line px-4 py-2 text-sm font-medium">Gateway attempts</h2>
        <table className="tabular w-full text-sm">
          <thead className="text-left text-xs text-ink-muted"><tr><th className="px-4 py-1 font-normal">#</th><th className="font-normal">Gateway</th><th className="font-normal">Status</th><th className="font-normal">Outcome</th><th className="text-right font-normal">Latency</th><th className="px-4 font-normal">Reference</th></tr></thead>
          <tbody>
            {t.attempts.map((a) => (
              <tr key={a.attempt_no} className="border-t border-line">
                <td className="px-4 py-1.5">{a.attempt_no}</td><td>{a.gateway}</td><td className="text-xs">{a.status}</td>
                <td className="text-xs">{a.outcome_code ?? (a.gateway_txn_id ? `txn ${a.gateway_txn_id.slice(0, 18)}…` : "—")}</td>
                <td className="text-right">{a.latency_ms == null ? "—" : `${a.latency_ms} ms`}</td>
                <td className="px-4 font-mono text-xs text-ink-muted">{a.reference}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </section>

      <section className={card}>
        <h2 className="flex justify-between border-b border-line px-4 py-2 text-sm font-medium">
          <span>Ledger entries</span>
          {ledger.length > 0 && <span className={debits === credits ? "" : "font-semibold"}>{debits === credits ? "✓ balanced" : "✕ unbalanced"}</span>}
        </h2>
        {ledger.length === 0 ? <p className="px-4 py-3 text-sm text-ink-muted">No entries: the payment has not settled.</p> : (
          <table className="tabular w-full text-sm">
            <thead className="text-left text-xs text-ink-muted"><tr><th className="px-4 py-1 font-normal">Type</th><th className="font-normal">Account</th><th className="text-right font-normal">Debit</th><th className="px-4 text-right font-normal">Credit</th></tr></thead>
            <tbody>
              {ledger.map((e) => (
                <tr key={e.id} className="border-t border-line">
                  <td className="px-4 py-1.5 text-xs">{e.entry_type}</td><td className="font-mono text-xs">{e.account}</td>
                  <td className="text-right">{e.debit_minor ? formatMoney(e.debit_minor) : ""}</td>
                  <td className="px-4 text-right">{e.credit_minor ? formatMoney(e.credit_minor) : ""}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </section>

      <section className={card}>
        <h2 className="border-b border-line px-4 py-2 text-sm font-medium">Merchant webhooks</h2>
        {webhooks.length === 0 ? <p className="px-4 py-3 text-sm text-ink-muted">None.</p> : (
          <ul className="divide-y divide-line text-xs">
            {webhooks.map((w, i) => (
              <li key={i} className="px-4 py-2 font-mono">{["event_type", "status", "attempts", "last_status_code", "last_error"].map((k) => w[k] != null ? `${k}=${String(w[k])}` : null).filter(Boolean).join("  ")}</li>
            ))}
          </ul>
        )}
      </section>
    </div>
  );
}
