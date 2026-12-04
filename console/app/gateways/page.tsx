"use client";

import { useState } from "react";
import { CircuitBadge } from "@/components/StatusBadge";
import { LineChart, Marker, Series } from "@/components/LineChart";
import { api, GATEWAY_COLORS, pct, time, TrafficResponse } from "@/lib/api";
import { usePolling } from "@/lib/usePolling";

const WINDOWS = ["15m", "60m", "6h", "24h"];

function toSeries(traffic: TrafficResponse, field: "share" | "success_rate"): Series[] {
  const names = [...new Set(traffic.points.map((p) => p.gateway))].sort();
  return names.map((g) => ({
    key: g,
    label: g,
    color: GATEWAY_COLORS[g] ?? "var(--series-4)",
    points: traffic.points.filter((p) => p.gateway === g).map((p) => ({ t: Date.parse(p.bucket), v: p[field] })),
  }));
}

function toMarkers(traffic: TrafficResponse): Marker[] {
  const tone = (to: string): Marker["tone"] =>
    to === "OPEN" ? "critical" : to === "HALF_OPEN" ? "warning" : to === "FORCED_OPEN" ? "serious" : "good";
  const word: Record<string, string> = { OPEN: "opened", HALF_OPEN: "half-open", CLOSED: "closed", FORCED_OPEN: "paused" };
  return traffic.circuit_events.map((e) => ({ t: Date.parse(e.at), tone: tone(e.to), label: `${e.gateway} ${word[e.to] ?? e.to}` }));
}

export default function GatewayHealth() {
  const [window, setWindow] = useState("60m");
  const { data: gw, error } = usePolling(() => api.gateways(window), 5000, [window]);
  const { data: traffic } = usePolling(() => api.traffic(window), 5000, [window]);

  return (
    <div className="space-y-6">
      <div className="flex items-center justify-between">
        <h1 className="text-xl font-semibold">Gateway health</h1>
        <div role="group" aria-label="Time window" className="flex rounded-md border border-line bg-surface-1 text-sm">
          {WINDOWS.map((w) => (
            <button key={w} onClick={() => setWindow(w)} aria-pressed={w === window}
              className={`px-3 py-1 ${w === window ? "bg-surface-2 font-medium text-ink" : "text-ink-muted"}`}>{w}</button>
          ))}
        </div>
      </div>
      {error && <p className="text-sm" style={{ color: "var(--status-critical-text)" }}>✕ {error}</p>}

      <div className="overflow-hidden rounded-lg border border-line bg-surface-1">
        <table className="tabular w-full text-sm">
          <thead className="bg-surface-2 text-left text-xs text-ink-muted">
            <tr>
              <th className="px-4 py-2 font-normal">Gateway</th><th className="font-normal">Circuit</th>
              <th className="text-right font-normal">Success rate</th><th className="text-right font-normal">Traffic share</th>
              <th className="text-right font-normal">p99 latency</th><th className="text-right font-normal">Attempts</th>
              <th className="px-4 text-right font-normal">Fee</th>
            </tr>
          </thead>
          <tbody>
            {gw?.gateways.map((g) => (
              <tr key={g.name} className="border-t border-line">
                <td className="px-4 py-2">
                  <span className="flex items-center gap-2"><span aria-hidden className="inline-block h-2.5 w-2.5 rounded-full" style={{ background: GATEWAY_COLORS[g.name] }} />{g.name}</span>
                </td>
                <td><CircuitBadge state={g.circuit_state} /></td>
                <td className="text-right">{pct(g.success_rate)}</td>
                <td className="text-right">{pct(g.traffic_share)}</td>
                <td className="text-right">{g.p99_latency_ms == null ? "—" : `${g.p99_latency_ms.toLocaleString()} ms`}</td>
                <td className="text-right">{g.attempts.toLocaleString()}</td>
                <td className="px-4 text-right">{(g.fee_bps / 100).toFixed(2)}%</td>
              </tr>
            ))}
          </tbody>
        </table>
        <p className="border-t border-line px-4 py-2 text-xs text-ink-muted">
          Over the last {window}{gw ? ` (since ${time(gw.since)})` : ""}. A timed-out call is not a failure: the payment stays PENDING until the gateway is asked.
        </p>
      </div>

      {traffic && (
        <div className="grid gap-4 lg:grid-cols-2">
          <LineChart title="Success rate by gateway" series={toSeries(traffic, "success_rate")} markers={toMarkers(traffic)} format={(v) => `${Math.round(v * 100)}%`} />
          <LineChart title="Traffic share by gateway" series={toSeries(traffic, "share")} markers={toMarkers(traffic)} format={(v) => `${Math.round(v * 100)}%`} />
        </div>
      )}
    </div>
  );
}
