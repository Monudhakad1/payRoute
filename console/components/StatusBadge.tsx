// State is never colour alone: every badge carries an icon and a label.
const CIRCUIT: Record<string, { label: string; icon: string; tone: string }> = {
  CLOSED: { label: "Closed", icon: "●", tone: "good" },
  HALF_OPEN: { label: "Half-open", icon: "◐", tone: "warning" },
  OPEN: { label: "Open", icon: "○", tone: "critical" },
  FORCED_OPEN: { label: "Paused", icon: "⏸", tone: "serious" },
};

const PAYMENT: Record<string, { icon: string; tone: string }> = {
  SUCCESS: { icon: "✓", tone: "good" },
  FAILED: { icon: "✕", tone: "critical" },
  PENDING: { icon: "…", tone: "warning" },
  MANUAL_REVIEW: { icon: "!", tone: "serious" },
  PROCESSING: { icon: "→", tone: "neutral" },
  CREATED: { icon: "+", tone: "neutral" },
  REFUNDED: { icon: "↺", tone: "neutral" },
};

const TONE: Record<string, string> = {
  good: "var(--status-good)",
  warning: "var(--status-warning)",
  serious: "var(--status-serious)",
  critical: "var(--status-critical)",
  neutral: "var(--text-secondary)",
};

function Badge({ icon, label, tone }: { icon: string; label: string; tone: string }) {
  return (
    <span className="inline-flex items-center gap-1.5 rounded-full border border-line px-2 py-0.5 text-xs font-medium text-ink">
      <span aria-hidden style={{ color: TONE[tone] }}>{icon}</span>
      {label}
    </span>
  );
}

export function CircuitBadge({ state }: { state: string }) {
  const s = CIRCUIT[state] ?? { label: state, icon: "?", tone: "neutral" };
  return <Badge {...s} />;
}

export function PaymentStatusBadge({ status }: { status: string }) {
  const s = PAYMENT[status] ?? { icon: "·", tone: "neutral" };
  return <Badge icon={s.icon} tone={s.tone} label={status.replace("_", " ").toLowerCase()} />;
}
