"use client";

import Link from "next/link";
import { useState } from "react";
import { PaymentStatusBadge } from "@/components/StatusBadge";
import { api, formatMoney, GATEWAY_COLORS, time } from "@/lib/api";
import { usePolling } from "@/lib/usePolling";

const STATUSES = ["", "SUCCESS", "FAILED", "PENDING", "MANUAL_REVIEW", "PROCESSING", "CREATED", "REFUNDED"];
const SIZE = 25;

export default function Payments() {
  const [status, setStatus] = useState("");
  const [bank, setBank] = useState("");
  const [gateway, setGateway] = useState("");
  const [page, setPage] = useState(0);
  const { data, error } = usePolling(() => api.payments({ status, bank, gateway, page, size: SIZE }), 5000, [status, bank, gateway, page]);
  const pages = data ? Math.max(1, Math.ceil(data.total / SIZE)) : 1;

  const select = "rounded-md border border-line bg-surface-1 px-2 py-1 text-sm";
  return (
    <div className="space-y-4">
      <h1 className="text-xl font-semibold">Payments</h1>
      <div className="flex flex-wrap items-center gap-3">
        <select aria-label="Status" className={select} value={status} onChange={(e) => { setStatus(e.target.value); setPage(0); }}>
          {STATUSES.map((s) => <option key={s} value={s}>{s ? s.replace("_", " ").toLowerCase() : "all statuses"}</option>)}
        </select>
        <select aria-label="Gateway" className={select} value={gateway} onChange={(e) => { setGateway(e.target.value); setPage(0); }}>
          {["", "gw_a", "gw_b", "gw_c"].map((g) => <option key={g} value={g}>{g || "all gateways"}</option>)}
        </select>
        <input aria-label="Bank" placeholder="Bank (e.g. HDFC)" className={select} value={bank}
          onChange={(e) => { setBank(e.target.value.toUpperCase()); setPage(0); }} />
        {data && (
          <span className="ml-auto text-xs text-ink-muted">
            {Object.entries(data.status_counts).map(([k, v]) => `${k.toLowerCase()} ${v}`).join(" · ")}
          </span>
        )}
      </div>
      {error && <p className="text-sm" style={{ color: "var(--status-critical-text)" }}>✕ {error}</p>}

      <div className="overflow-hidden rounded-lg border border-line bg-surface-1">
        <table className="tabular w-full text-sm">
          <thead className="bg-surface-2 text-left text-xs text-ink-muted">
            <tr>
              <th className="px-4 py-2 font-normal">Payment</th><th className="font-normal">Status</th>
              <th className="text-right font-normal">Amount</th><th className="pl-6 font-normal">Gateway</th>
              <th className="font-normal">Bank</th><th className="text-right font-normal">Attempts</th>
              <th className="px-4 text-right font-normal">Updated</th>
            </tr>
          </thead>
          <tbody>
            {data?.items.map((p) => (
              <tr key={p.public_id} className="border-t border-line hover:bg-surface-2">
                <td className="px-4 py-2 font-mono text-xs"><Link className="text-accent hover:underline" href={`/payments/${p.public_id}`}>{p.public_id}</Link></td>
                <td><PaymentStatusBadge status={p.status} /></td>
                <td className="text-right">{formatMoney(p.amount_minor, p.currency)}</td>
                <td className="pl-6">
                  {p.last_gateway ? <span className="flex items-center gap-2"><span aria-hidden className="inline-block h-2 w-2 rounded-full" style={{ background: GATEWAY_COLORS[p.last_gateway] }} />{p.last_gateway}</span> : "—"}
                </td>
                <td>{p.bank ?? "—"}</td>
                <td className="text-right">{p.attempt_count}</td>
                <td className="px-4 text-right text-ink-muted">{time(p.updated_at)}</td>
              </tr>
            ))}
            {data && data.items.length === 0 && <tr><td colSpan={7} className="px-4 py-6 text-center text-ink-muted">No payments match.</td></tr>}
          </tbody>
        </table>
      </div>
      <div className="flex items-center justify-end gap-3 text-sm">
        <button className="rounded-md border border-line px-3 py-1 disabled:opacity-40" disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</button>
        <span className="text-ink-muted">Page {page + 1} of {pages}{data ? ` · ${data.total.toLocaleString()} payments` : ""}</span>
        <button className="rounded-md border border-line px-3 py-1 disabled:opacity-40" disabled={page + 1 >= pages} onClick={() => setPage(page + 1)}>Next</button>
      </div>
    </div>
  );
}
