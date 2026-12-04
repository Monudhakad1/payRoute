"use client";

import { useEffect, useMemo, useRef, useState } from "react";

export interface Series { key: string; label: string; color: string; points: { t: number; v: number | null }[] }
export interface Marker { t: number; label: string; tone: "good" | "warning" | "serious" | "critical" }

interface Props {
  title: string;
  series: Series[];
  markers?: Marker[];
  yMax?: number;
  format: (v: number) => string;
  height?: number;
}

const PAD = { top: 12, right: 64, bottom: 24, left: 44 };

/**
 * Multi-series line chart: one y-axis, 2px lines, gaps where there is no data, a legend plus
 * direct end labels, a crosshair tooltip on hover, circuit markers as labelled verticals, and a
 * table view of the same numbers.
 */
export function LineChart({ title, series, markers = [], yMax = 1, format, height = 220 }: Props) {
  const ref = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(640);
  const [hover, setHover] = useState<number | null>(null);
  const [asTable, setAsTable] = useState(false);

  useEffect(() => {
    if (!ref.current) return;
    const ro = new ResizeObserver(([e]) => setWidth(Math.max(320, e.contentRect.width)));
    ro.observe(ref.current);
    return () => ro.disconnect();
  }, []);

  const times = useMemo(() => {
    const all = new Set<number>();
    series.forEach((s) => s.points.forEach((p) => all.add(p.t)));
    return [...all].sort((a, b) => a - b);
  }, [series]);

  const t0 = times[0] ?? 0;
  const t1 = times[times.length - 1] ?? 1;
  const iw = width - PAD.left - PAD.right;
  const ih = height - PAD.top - PAD.bottom;
  const x = (t: number) => PAD.left + (t1 === t0 ? iw / 2 : ((t - t0) / (t1 - t0)) * iw);
  const y = (v: number) => PAD.top + ih - (Math.min(v, yMax) / yMax) * ih;

  const path = (s: Series) => {
    let d = "";
    let pen = false;
    for (const p of s.points) {
      if (p.v == null) { pen = false; continue; }
      d += `${pen ? "L" : "M"}${x(p.t).toFixed(1)},${y(p.v).toFixed(1)}`;
      pen = true;
    }
    return d;
  };

  const ticks = [0, 0.25, 0.5, 0.75, 1].map((f) => f * yMax);
  const hoverT = hover != null ? times[hover] : null;
  const lastValue = (s: Series) => [...s.points].reverse().find((p) => p.v != null);

  // Direct labels at line ends, nudged apart so they never overlap.
  const endLabels = series
    .map((s) => ({ s, p: lastValue(s) }))
    .filter((e): e is { s: Series; p: { t: number; v: number } } => !!e.p && e.p.v != null)
    .map((e) => ({ ...e, y: y(e.p.v) }))
    .sort((a, b) => a.y - b.y);
  for (let i = 1; i < endLabels.length; i++) {
    if (endLabels[i].y - endLabels[i - 1].y < 13) endLabels[i].y = endLabels[i - 1].y + 13;
  }

  const onMove = (e: React.MouseEvent<SVGRectElement>) => {
    if (!times.length) return;
    const box = (e.target as SVGRectElement).getBoundingClientRect();
    const px = e.clientX - box.left + PAD.left;
    let best = 0;
    times.forEach((t, i) => { if (Math.abs(x(t) - px) < Math.abs(x(times[best]) - px)) best = i; });
    setHover(best);
  };

  const fmtTime = (t: number) => new Date(t).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });

  return (
    <figure className="rounded-lg border border-line bg-surface-1 p-4">
      <figcaption className="mb-2 flex items-center justify-between gap-4">
        <span className="text-sm font-medium text-ink">{title}</span>
        <div className="flex items-center gap-4">
          <ul className="flex gap-3 text-xs text-ink-muted" aria-label="Legend">
            {series.map((s) => (
              <li key={s.key} className="flex items-center gap-1.5">
                <span aria-hidden className="inline-block h-0.5 w-4 rounded" style={{ background: s.color }} />
                {s.label}
              </li>
            ))}
          </ul>
          <button className="text-xs text-accent underline-offset-2 hover:underline" onClick={() => setAsTable(!asTable)}>
            {asTable ? "Show chart" : "Show table"}
          </button>
        </div>
      </figcaption>

      {asTable ? (
        <div className="max-h-64 overflow-auto">
          <table className="tabular w-full text-xs">
            <thead className="sticky top-0 bg-surface-1 text-ink-muted">
              <tr><th className="py-1 text-left font-normal">Time</th>{series.map((s) => <th key={s.key} className="text-right font-normal">{s.label}</th>)}</tr>
            </thead>
            <tbody>
              {times.map((t) => (
                <tr key={t} className="border-t border-line">
                  <td className="py-1">{fmtTime(t)}</td>
                  {series.map((s) => {
                    const p = s.points.find((q) => q.t === t);
                    return <td key={s.key} className="text-right">{p?.v == null ? "—" : format(p.v)}</td>;
                  })}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : (
        <div ref={ref} className="relative">
          {times.length === 0 ? (
            <div className="flex items-center justify-center text-sm text-ink-muted" style={{ height }}>No attempts in this window.</div>
          ) : (
            <svg width={width} height={height} role="img" aria-label={title}>
              {ticks.map((v) => (
                <g key={v}>
                  <line x1={PAD.left} x2={PAD.left + iw} y1={y(v)} y2={y(v)} stroke="var(--grid)" strokeWidth={1} />
                  <text x={PAD.left - 8} y={y(v) + 4} textAnchor="end" fontSize={11} fill="var(--text-secondary)">{format(v)}</text>
                </g>
              ))}
              {[t0, (t0 + t1) / 2, t1].map((t, i) => (
                <text key={i} x={x(t)} y={height - 6} textAnchor={i === 0 ? "start" : i === 2 ? "end" : "middle"} fontSize={11} fill="var(--text-secondary)">
                  {fmtTime(t)}
                </text>
              ))}
              {markers.filter((m) => m.t >= t0 && m.t <= t1).map((m, i) => (
                <g key={i}>
                  <line x1={x(m.t)} x2={x(m.t)} y1={PAD.top} y2={PAD.top + ih} stroke={`var(--status-${m.tone})`} strokeWidth={1.5} strokeDasharray="3 3" />
                  <text x={x(m.t) + 4} y={PAD.top + 10 + (i % 3) * 12} fontSize={10} fill="var(--text-secondary)">{m.label}</text>
                </g>
              ))}
              {series.map((s) => (
                <path key={s.key} d={path(s)} fill="none" stroke={s.color} strokeWidth={2} strokeLinejoin="round" strokeLinecap="round" />
              ))}
              {endLabels.map(({ s, p, y: ly }) => (
                <g key={s.key}>
                  <circle cx={x(p.t)} cy={y(p.v)} r={3} fill={s.color} stroke="var(--surface-1)" strokeWidth={2} />
                  <text x={PAD.left + iw + 8} y={ly + 4} fontSize={11} fill="var(--text-primary)">{s.label}</text>
                </g>
              ))}
              {hoverT != null && (
                <g pointerEvents="none">
                  <line x1={x(hoverT)} x2={x(hoverT)} y1={PAD.top} y2={PAD.top + ih} stroke="var(--text-secondary)" strokeWidth={1} />
                  {series.map((s) => {
                    const p = s.points.find((q) => q.t === hoverT);
                    return p?.v == null ? null : <circle key={s.key} cx={x(hoverT)} cy={y(p.v)} r={4} fill={s.color} stroke="var(--surface-1)" strokeWidth={2} />;
                  })}
                </g>
              )}
              <rect x={PAD.left} y={PAD.top} width={iw} height={ih} fill="transparent" onMouseMove={onMove} onMouseLeave={() => setHover(null)} />
            </svg>
          )}
          {hoverT != null && (
            <div
              className="pointer-events-none absolute z-10 rounded-md border border-line bg-surface-1 px-3 py-2 text-xs shadow-sm"
              style={{ left: Math.min(x(hoverT) + 12, width - 170), top: PAD.top }}
            >
              <div className="mb-1 text-ink-muted">{fmtTime(hoverT)}</div>
              {series
                .map((s) => ({ s, v: s.points.find((q) => q.t === hoverT)?.v ?? null }))
                .sort((a, b) => (b.v ?? -1) - (a.v ?? -1))
                .map(({ s, v }) => (
                  <div key={s.key} className="flex items-center justify-between gap-4">
                    <span className="flex items-center gap-1.5 text-ink"><span aria-hidden className="inline-block h-2 w-2 rounded-full" style={{ background: s.color }} />{s.label}</span>
                    <span className="tabular text-ink">{v == null ? "no data" : format(v)}</span>
                  </div>
                ))}
            </div>
          )}
        </div>
      )}
    </figure>
  );
}
