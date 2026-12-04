"use client";

import { useEffect, useMemo, useState } from "react";
import { api, ApiError, AuditEntry, InvestigationResult, Proposal } from "@/lib/api";

// The one accuracy figure allowed anywhere is the live eval's, with its denominator.
// Set NEXT_PUBLIC_AGENT_EVAL (e.g. "41/48 on scripted incidents, claude-opus-5-5") after running LiveModelEvalTest.
const EVAL = process.env.NEXT_PUBLIC_AGENT_EVAL;

interface CallLine { name: string; input: string; result: string; error: boolean }

function pairCalls(audit: AuditEntry[]): CallLine[] {
  const out: CallLine[] = [];
  for (const e of audit) {
    if (e.kind === "TOOL_CALL") {
      const space = e.content.indexOf(" ");
      out.push({ name: e.content.slice(0, space), input: e.content.slice(space + 1), result: "", error: false });
    } else if (e.kind === "TOOL_RESULT") {
      const open = out.find((c) => !c.result);
      if (open) {
        open.error = e.content.startsWith("ERROR ");
        const body = e.content.replace(/^ERROR /, "").slice(open.name.length + 1);
        open.result = body.length > 160 ? `${body.slice(0, 160)}…` : body;
      }
    }
  }
  return out;
}

function ProposalCard({ p, onChange }: { p: Proposal; onChange: (p: Proposal) => void }) {
  const [operator, setOperator] = useState("");
  const [rejecting, setRejecting] = useState(false);
  const [reason, setReason] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => setOperator(localStorage.getItem("payroute.operator") ?? ""), []);
  const remember = (v: string) => { setOperator(v); localStorage.setItem("payroute.operator", v); };

  const act = async (fn: () => Promise<Proposal>) => {
    setBusy(true); setError(null);
    try { onChange(await fn()); } catch (e) { setError(e instanceof ApiError ? e.message : String(e)); } finally { setBusy(false); }
  };

  const decided = p.status !== "PROPOSED";
  return (
    <div className="rounded-lg border border-line bg-surface-1 p-4">
      <div className="flex items-center justify-between">
        <div className="font-mono text-sm">{p.action} <span className="text-ink-muted">→</span> {p.target}</div>
        <span className="text-xs text-ink-muted">#{p.id} · {p.status.toLowerCase().replace("_", " ")}</span>
      </div>
      <p className="mt-2 text-sm text-ink">{p.rationale}</p>
      {decided ? (
        <div className="mt-3 rounded-md bg-surface-2 p-3 text-sm">
          <div>{p.status === "REJECTED" ? "✕ Rejected" : p.status === "EXECUTED" ? "✓ Approved and executed" : p.status === "EXECUTION_FAILED" ? "! Approved, execution failed" : p.status} by {p.decided_by}</div>
          {p.result && <div className="mt-1 text-ink-muted">Result: {p.result}</div>}
          {p.decision_reason && <div className="mt-1 text-ink-muted">Reason: {p.decision_reason}</div>}
        </div>
      ) : (
        <div className="mt-3 space-y-2">
          <input className="w-full rounded-md border border-line bg-surface-1 px-2 py-1 text-sm" placeholder="Your name (recorded with the decision)"
            value={operator} onChange={(e) => remember(e.target.value)} />
          {rejecting && (
            <textarea className="w-full rounded-md border border-line bg-surface-1 px-2 py-1 text-sm" rows={2} placeholder="Why reject? (required)"
              value={reason} onChange={(e) => setReason(e.target.value)} />
          )}
          <div className="flex gap-2">
            {!rejecting ? (
              <>
                <button disabled={busy || !operator} onClick={() => act(() => api.approve(p.id, operator))}
                  className="rounded-md bg-accent px-3 py-1 text-sm text-white disabled:opacity-40">Approve</button>
                <button disabled={busy} onClick={() => setRejecting(true)} className="rounded-md border border-line px-3 py-1 text-sm">Reject</button>
              </>
            ) : (
              <>
                <button disabled={busy || !operator || !reason.trim()} onClick={() => act(() => api.reject(p.id, operator, reason))}
                  className="rounded-md border border-line px-3 py-1 text-sm disabled:opacity-40">Confirm rejection</button>
                <button onClick={() => setRejecting(false)} className="px-3 py-1 text-sm text-ink-muted">Cancel</button>
              </>
            )}
          </div>
          <p className="text-xs text-ink-muted">Approving runs the existing operator code path on the server; nothing is applied in this page.</p>
        </div>
      )}
      {error && <p className="mt-2 text-sm" style={{ color: "var(--status-critical-text)" }}>✕ {error}</p>}
    </div>
  );
}

export default function Incidents() {
  const [question, setQuestion] = useState("");
  const [asked, setAsked] = useState<string | null>(null);
  const [result, setResult] = useState<InvestigationResult | null>(null);
  const [proposals, setProposals] = useState<Proposal[]>([]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const investigate = async () => {
    setBusy(true); setError(null); setAsked(question); setResult(null);
    try {
      const r = await api.investigate(question);
      setResult(r); setProposals(r.proposals);
    } catch (e) {
      setError(e instanceof ApiError ? e.message : String(e));
    } finally { setBusy(false); }
  };

  const calls = useMemo(() => (result ? pairCalls(result.audit) : []), [result]);
  const h = result?.investigation.hypothesis;

  return (
    <div className="grid gap-6 lg:grid-cols-[1fr_300px]">
      <div className="space-y-5">
        <h1 className="text-xl font-semibold">Incidents</h1>
        <div className="rounded-lg border border-line bg-surface-1 p-4">
          <label htmlFor="q" className="text-sm font-medium">Ask the incident agent</label>
          <textarea id="q" rows={3} className="mt-2 w-full rounded-md border border-line bg-surface-1 px-3 py-2 text-sm"
            placeholder="e.g. Success rate dropped in the last 15 minutes. What is going on?" value={question} onChange={(e) => setQuestion(e.target.value)} />
          <div className="mt-2 flex items-center gap-3">
            <button disabled={busy || !question.trim()} onClick={investigate} className="rounded-md bg-accent px-4 py-1.5 text-sm text-white disabled:opacity-40">
              {busy ? "Investigating…" : "Investigate"}
            </button>
            <span className="text-xs text-ink-muted">The agent&apos;s tools are read-only. It can propose; only a person can approve.</span>
          </div>
        </div>

        {error && <p className="text-sm" style={{ color: "var(--status-critical-text)" }}>✕ {error}</p>}

        {asked && (
          <div className="rounded-lg border border-line bg-surface-1 p-4">
            <div className="text-xs text-ink-muted">Question{result ? ` · trace ${result.trace_id} · ${result.model}` : ""}</div>
            <p className="mt-1 text-sm">{asked}</p>
          </div>
        )}

        {result && (
          <>
            <section className="rounded-lg border border-line bg-surface-1">
              <h2 className="border-b border-line px-4 py-2 text-sm font-medium">Tool calls ({calls.length})</h2>
              <ol className="divide-y divide-line text-sm">
                {calls.map((c, i) => (
                  <li key={i} className="px-4 py-2">
                    <div className="font-mono text-xs">{c.error ? "✕ " : ""}{c.name} <span className="text-ink-muted">{c.input}</span></div>
                    <div className="mt-0.5 truncate font-mono text-xs text-ink-muted">{c.result}</div>
                  </li>
                ))}
              </ol>
            </section>

            <section className="rounded-lg border border-line bg-surface-1 p-4">
              <h2 className="text-sm font-medium">Hypothesis</h2>
              {h ? (
                <>
                  <div className="mt-2 flex flex-wrap items-baseline gap-3">
                    <span className="font-mono text-sm">{h.root_cause}</span>
                    {h.gateway && <span className="text-sm">on {h.gateway}{h.bank ? ` for ${h.bank}` : ""}</span>}
                    <span className="tabular text-xs text-ink-muted">confidence {(h.confidence * 100).toFixed(0)}% (the model&apos;s own estimate)</span>
                  </div>
                  <p className="mt-2 text-sm">{h.summary}</p>
                  <ul className="mt-2 list-disc space-y-1 pl-5 text-sm text-ink-muted">{h.evidence.map((e, i) => <li key={i}>{e}</li>)}</ul>
                </>
              ) : (
                <p className="mt-2 text-sm text-ink-muted">No hypothesis: {result.investigation.stopped_because}.</p>
              )}
            </section>

            {proposals.length > 0 && (
              <section className="space-y-3">
                <h2 className="text-sm font-medium">Proposed actions</h2>
                {proposals.map((p) => <ProposalCard key={p.id} p={p} onChange={(np) => setProposals((ps) => ps.map((x) => (x.id === np.id ? np : x)))} />)}
              </section>
            )}

            <button className="text-sm text-accent hover:underline"
              onClick={() => { setQuestion(`Follow-up on trace ${result.trace_id}${h ? ` (you concluded ${h.root_cause}${h.gateway ? ` on ${h.gateway}` : ""})` : ""}: `); window.scrollTo({ top: 0 }); }}>
              Ask a follow-up
            </button>
          </>
        )}
      </div>

      <aside className="space-y-4 text-sm">
        <div className="rounded-lg border border-line bg-surface-1 p-4">
          <h3 className="font-medium">What the agent cannot do</h3>
          <ul className="mt-2 list-disc space-y-1 pl-5 text-ink-muted">
            <li>Change a payment&apos;s state</li>
            <li>Write or alter a ledger entry</li>
            <li>Refund, settle or move money</li>
            <li>Change routing without your approval</li>
          </ul>
          <p className="mt-2 text-xs text-ink-muted">Enforced by the types its tools can reach and by read-only database transactions, not by its instructions.</p>
        </div>
        <div className="rounded-lg border border-line bg-surface-1 p-4">
          <h3 className="font-medium">Root-cause accuracy</h3>
          <p className="mt-2 text-ink-muted">{EVAL ?? "Not yet measured. Run LiveModelEvalTest (48 scripted incidents) and set NEXT_PUBLIC_AGENT_EVAL to its printed score."}</p>
        </div>
        <div className="rounded-lg border border-line bg-surface-1 p-4">
          <h3 className="font-medium">Audit trail</h3>
          <p className="mt-2 text-ink-muted">The question, every tool call and result, the hypothesis, each proposal and your decision are written to agent_audit under one trace id, in order. GET /v1/agent/investigations/&lt;trace&gt;/audit returns it.</p>
        </div>
      </aside>
    </div>
  );
}
