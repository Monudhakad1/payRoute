export function StatTile({ label, value, note, alert }: { label: string; value: string; note?: string; alert?: "good" | "critical" | "warning" }) {
  const icon = alert === "critical" ? "✕" : alert === "warning" ? "!" : alert === "good" ? "✓" : null;
  const color = alert ? `var(--status-${alert})` : undefined;
  return (
    <div className="rounded-lg border border-line bg-surface-1 p-4">
      <div className="text-xs text-ink-muted">{label}</div>
      <div className="mt-1 flex items-baseline gap-2">
        <span className="tabular text-2xl font-semibold text-ink">{value}</span>
        {icon && <span aria-hidden style={{ color }} className="text-sm">{icon}</span>}
      </div>
      {note && <div className="mt-1 text-xs text-ink-muted">{note}</div>}
    </div>
  );
}
