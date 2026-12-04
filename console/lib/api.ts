// Typed client for the PayRoute API. Every call goes to the console's own origin (/api/payroute),
// which Next rewrites to the backend. JSON from PayRoute is snake_case; these types mirror it.

export type CircuitState = "CLOSED" | "HALF_OPEN" | "OPEN" | "FORCED_OPEN" | string;

export interface GatewayRow {
  name: string;
  circuit_state: CircuitState;
  success_rate: number | null;
  traffic_share: number;
  p99_latency_ms: number | null;
  fee_bps: number;
  attempts: number;
}
export interface GatewaysResponse { since: string; gateways: GatewayRow[] }

export interface TrafficPoint { bucket: string; gateway: string; attempts: number; share: number; success_rate: number | null }
export interface CircuitMarker { gateway: string; from: string; to: string; at: string }
export interface TrafficResponse { since: string; bucket_seconds: number; points: TrafficPoint[]; circuit_events: CircuitMarker[] }

export interface PaymentRow {
  public_id: string; amount_minor: number; currency: string; status: string; attempt_count: number;
  last_gateway: string | null; bank: string | null; created_at: string; updated_at: string;
}
export interface Page<T> { items: T[]; page: number; size: number; total: number; status_counts: Record<string, number> }

export interface PaymentView {
  id: number; public_id: string; amount_minor: number; currency: string; status: string; gateway: string | null;
  order_id: string; payment_method: string; bank: string; created_at: string; updated_at: string;
}
export interface Attempt {
  attempt_no: number; gateway: string; reference: string; status: string; outcome_code: string | null;
  gateway_txn_id: string | null; latency_ms: number | null; created_at: string; updated_at: string;
}
export interface Transition { seq: number; from: string | null; to: string; reason: string; detail: string | null; occurred_at: string }
export interface Timeline {
  payment: PaymentView; idempotency_key: string; poll_count: number; next_poll_at: string | null;
  attempts: Attempt[]; transitions: Transition[];
}
export interface LedgerEntry { id: number; payment_id: number; entry_type: string; account: string; debit_minor: number; credit_minor: number; created_at: string }
export interface WebhookDelivery { [key: string]: unknown }
export interface PaymentDetail { timeline: Timeline; ledger_entries: LedgerEntry[]; webhooks: WebhookDelivery[] }

export interface Summary {
  success_rate_last_hour: number | null; payments_today: number; volume_today_minor: number;
  unresolved_pending: number; manual_review: number; duplicate_charges: number; ledger_imbalance: number;
  webhook_dead_letters: number; routing_algorithm: string; exploration_share: number; generated_at: string;
}

export interface Hypothesis { root_cause: string; confidence: number; gateway: string | null; bank: string | null; summary: string; evidence: string[] }
export interface ToolCall { id: string; name: string; input: Record<string, unknown> }
export interface Proposal {
  id: number; trace_id: string; action: string; target: string; rationale: string;
  status: "PROPOSED" | "APPROVED" | "EXECUTED" | "EXECUTION_FAILED" | "REJECTED";
  decided_by: string | null; decision_reason: string | null; result: string | null; created_at: string; decided_at: string | null;
}
export interface AuditEntry { trace_id: string; seq: number; kind: string; content: string; at: string }
export interface InvestigationResult {
  trace_id: string; model: string;
  investigation: { trace_id: string; hypothesis: Hypothesis | null; calls: ToolCall[]; stopped_because: string };
  proposals: Proposal[]; audit: AuditEntry[];
}

export class ApiError extends Error {
  constructor(public status: number, message: string) { super(message); }
}

const BASE = "/api/payroute";

async function request<T>(path: string, init?: RequestInit & { timeoutMs?: number }): Promise<T> {
  // Explicit timeout on every call; an investigation runs a thinking model and gets longer.
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), init?.timeoutMs ?? 10_000);
  try {
    const res = await fetch(`${BASE}${path}`, {
      ...init,
      signal: controller.signal,
      headers: { "Content-Type": "application/json", ...(init?.headers ?? {}) },
      cache: "no-store",
    });
    const text = await res.text();
    const body = text ? JSON.parse(text) : null;
    if (!res.ok) {
      throw new ApiError(res.status, body?.message ?? body?.error ?? `HTTP ${res.status}`);
    }
    return body as T;
  } catch (e) {
    if (e instanceof DOMException && e.name === "AbortError") throw new ApiError(0, "request timed out");
    throw e;
  } finally {
    clearTimeout(timer);
  }
}

export const api = {
  summary: () => request<Summary>("/ops/summary"),
  gateways: (window: string) => request<GatewaysResponse>(`/ops/gateways?window=${window}`),
  traffic: (window: string) => request<TrafficResponse>(`/ops/gateways/traffic?window=${window}`),
  payments: (q: { status?: string; bank?: string; gateway?: string; page: number; size: number }) => {
    const p = new URLSearchParams();
    if (q.status) p.set("status", q.status);
    if (q.bank) p.set("bank", q.bank);
    if (q.gateway) p.set("gateway", q.gateway);
    p.set("page", String(q.page));
    p.set("size", String(q.size));
    return request<Page<PaymentRow>>(`/ops/payments?${p}`);
  },
  payment: (id: string) => request<PaymentDetail>(`/ops/payments/${encodeURIComponent(id)}`),
  investigate: (question: string) =>
    request<InvestigationResult>("/v1/agent/investigations", { method: "POST", body: JSON.stringify({ question }), timeoutMs: 300_000 }),
  proposals: () => request<Proposal[]>("/v1/agent/proposals?limit=20"),
  approve: (id: number, operator: string) =>
    request<Proposal>(`/v1/agent/proposals/${id}/approve`, { method: "POST", body: JSON.stringify({ operator }) }),
  reject: (id: number, operator: string, reason: string) =>
    request<Proposal>(`/v1/agent/proposals/${id}/reject`, { method: "POST", body: JSON.stringify({ operator, reason }) }),
};

// Money is integer paise end to end; formatting never goes through floating-point division of the amount.
export function formatMoney(minor: number, currency = "INR"): string {
  const sign = minor < 0 ? "-" : "";
  const abs = Math.abs(minor);
  const major = Math.trunc(abs / 100);
  const paise = String(abs % 100).padStart(2, "0");
  const symbol = currency === "INR" ? "₹" : `${currency} `;
  return `${sign}${symbol}${major.toLocaleString("en-IN")}.${paise}`;
}

export const pct = (v: number | null | undefined, digits = 1) => (v == null ? "—" : `${(v * 100).toFixed(digits)}%`);

export const GATEWAY_COLORS: Record<string, string> = {
  gw_a: "var(--series-1)",
  gw_b: "var(--series-2)",
  gw_c: "var(--series-3)",
};

export function time(iso: string | null | undefined): string {
  if (!iso) return "—";
  return new Date(iso).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", second: "2-digit" });
}
