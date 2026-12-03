package com.payroute.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The agent loop. Code owns the loop: it bounds the number of turns, runs every tool call through
 * {@link IncidentTools}, and writes the question, each call, each result, the model's text and the
 * hypothesis to the audit log under one trace id.
 */
public final class IncidentInvestigator {

    public static final int MAX_TURNS = 12;

    static final String SYSTEM_PROMPT = """
            You are the incident investigator for PayRoute, a payment orchestration engine that routes \
            each payment to one of several gateways. An operator asks a question about a problem; find \
            the root cause from evidence.

            Your tools only read. You cannot change a payment, write the ledger, or move traffic. If a \
            remediation would help, record it with propose_action: a human operator decides, and \
            deterministic code executes it only after approval. Propose only when the evidence supports \
            it, and never more than one action per gateway or payment.

            How to work: look before concluding. Compare gateways against each other and banks against \
            each other, because a problem confined to one gateway, one bank on one gateway, or spread \
            evenly across all of them points to different causes. Timeouts are not failures: a timed-out \
            payment is PENDING until the gateway is asked, so many PENDING payments with high latency \
            point to timeouts, not to declines. Customer declines such as insufficient_funds spread \
            evenly across gateways are not a system fault.

            Finish by calling submit_hypothesis exactly once, with the root cause, your confidence, the \
            gateway (and bank, if bank-specific) and the evidence you relied on, citing the numbers.""";

    public record Investigation(String traceId, Optional<Hypothesis> hypothesis, List<AgentModel.ToolCall> calls,
                                String stoppedBecause) {
    }

    private final AgentModel model;
    private final IncidentTools tools;
    private final AuditSink audit;
    private final ObjectMapper json;

    public IncidentInvestigator(AgentModel model, IncidentTools tools, AuditSink audit, ObjectMapper json) {
        this.model = model;
        this.tools = tools;
        this.audit = audit;
        this.json = json;
    }

    public Investigation investigate(String traceId, String question) {
        audit.append(traceId, AuditSink.Kind.QUESTION, question);
        var calls = new ArrayList<AgentModel.ToolCall>();
        var session = model.start(SYSTEM_PROMPT, question, tools.specs());
        List<AgentModel.ToolResult> results = List.of();

        for (int turn = 0; turn < MAX_TURNS; turn++) {
            AgentModel.Turn reply;
            try {
                reply = session.next(results);
            } catch (RuntimeException e) {
                return stop(traceId, calls, "model call failed: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
            if (reply.text() != null && !reply.text().isBlank()) {
                audit.append(traceId, AuditSink.Kind.MODEL_TEXT, reply.text());
            }
            if ("refusal".equals(reply.stopReason())) {
                return stop(traceId, calls, "the model declined to answer");
            }
            if (reply.calls().isEmpty()) {
                return stop(traceId, calls, "the model ended without submitting a hypothesis (" + reply.stopReason() + ")");
            }

            var next = new ArrayList<AgentModel.ToolResult>();
            Hypothesis submitted = null;
            for (var call : reply.calls()) {
                calls.add(call);
                audit.append(traceId, AuditSink.Kind.TOOL_CALL, call.name() + " " + write(call.input()));
                AgentModel.ToolResult result;
                if (IncidentTools.SUBMIT_HYPOTHESIS.equals(call.name())) {
                    try {
                        submitted = IncidentTools.hypothesis(call.input());
                        result = new AgentModel.ToolResult(call.id(), "recorded", false);
                    } catch (IllegalArgumentException e) {
                        result = new AgentModel.ToolResult(call.id(), e.getMessage(), true);
                    }
                } else {
                    result = tools.call(traceId, call);
                }
                audit.append(traceId, AuditSink.Kind.TOOL_RESULT,
                        (result.isError() ? "ERROR " : "") + call.name() + " " + result.content());
                next.add(result);
            }
            if (submitted != null) {
                audit.append(traceId, AuditSink.Kind.HYPOTHESIS, write(submitted));
                return new Investigation(traceId, Optional.of(submitted), calls, "hypothesis submitted");
            }
            results = next;
        }
        return stop(traceId, calls, "turn limit of " + MAX_TURNS + " reached");
    }

    private Investigation stop(String traceId, List<AgentModel.ToolCall> calls, String why) {
        audit.append(traceId, AuditSink.Kind.STOPPED, why);
        return new Investigation(traceId, Optional.empty(), calls, why);
    }

    private String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            return String.valueOf(o);
        }
    }
}
