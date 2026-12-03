package com.payroute.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The agent's tool layer. Its only collaborators are {@link IncidentData} (queries returning
 * records) and {@link ProposalSink} (records a proposal, executes nothing). It holds no
 * repository, no state machine, no ledger service and no gateway health handle, so no tool call,
 * however phrased, can change a payment, write a ledger entry or move traffic. That is enforced by
 * the types this class can reach, not by the prompt.
 */
public final class IncidentTools {

    public static final String SUBMIT_HYPOTHESIS = "submit_hypothesis";
    private static final Pattern PAYMENT_ID = Pattern.compile("pay_[A-Za-z0-9]{1,36}");

    private final IncidentData data;
    private final ProposalSink proposals;
    private final ObjectMapper json;

    public IncidentTools(IncidentData data, ProposalSink proposals, ObjectMapper json) {
        this.data = data;
        this.proposals = proposals;
        this.json = json;
    }

    public List<AgentModel.ToolSpec> specs() {
        var gateways = data.gateways();
        return List.of(
                new AgentModel.ToolSpec("get_gateway_metrics",
                        "Attempt outcomes for one gateway over a recent window: success, timeout, decline and error "
                                + "rates, p99 latency, circuit state, the most common outcome codes, and success "
                                + "rate per bank. Rates are null when there were no attempts.",
                        Map.of("gateway", Map.of("type", "string", "enum", gateways),
                                "window", Map.of("type", "string", "description",
                                        "Like 15m or 2h; at most 24h. Default 15m.")),
                        List.of("gateway")),
                new AgentModel.ToolSpec("get_failed_payments",
                        "Recent payments that are FAILED, PENDING (outcome unknown, being resolved) or MANUAL_REVIEW, "
                                + "newest first, with the last attempt's outcome code. At most 50 rows.",
                        Map.of("gateway", Map.of("type", "string"),
                                "bank", Map.of("type", "string"),
                                "status", Map.of("type", "string", "enum", List.of("FAILED", "PENDING", "MANUAL_REVIEW")),
                                "since_minutes", Map.of("type", "integer", "description", "Default 30."),
                                "limit", Map.of("type", "integer", "description", "Default 20, at most 50.")),
                        List.of()),
                new AgentModel.ToolSpec("get_payment_timeline",
                        "Every attempt and state transition of one payment, in order.",
                        Map.of("payment_id", Map.of("type", "string")), List.of("payment_id")),
                new AgentModel.ToolSpec("check_circuit_breaker_status",
                        "Circuit-breaker state of every gateway and its transitions in the last hour.",
                        Map.of(), List.of()),
                new AgentModel.ToolSpec("get_ledger_entries",
                        "Ledger entries of one payment (read-only; the agent can never write the ledger).",
                        Map.of("payment_id", Map.of("type", "string")), List.of("payment_id")),
                new AgentModel.ToolSpec("propose_action",
                        "Record a proposed remediation for a human operator to approve or reject. This executes "
                                + "nothing. PAUSE_GATEWAY and RESUME_GATEWAY take a gateway as target; POLL_PAYMENT "
                                + "and MARK_FOR_REVIEW take a payment id.",
                        Map.of("action", Map.of("type", "string", "enum",
                                        Arrays.stream(ProposalAction.values()).map(Enum::name).toList()),
                                "target", Map.of("type", "string"),
                                "rationale", Map.of("type", "string")),
                        List.of("action", "target", "rationale")),
                new AgentModel.ToolSpec(SUBMIT_HYPOTHESIS,
                        "Finish the investigation with your conclusion. Call exactly once, last.",
                        Map.of("root_cause", Map.of("type", "string", "enum",
                                        Arrays.stream(RootCause.values()).map(Enum::name).toList()),
                                "confidence", Map.of("type", "number", "description", "0 to 1"),
                                "gateway", Map.of("type", "string", "description", "The gateway at fault, if any."),
                                "bank", Map.of("type", "string", "description", "The bank affected, if bank-specific."),
                                "summary", Map.of("type", "string"),
                                "evidence", Map.of("type", "array", "items", Map.of("type", "string"))),
                        List.of("root_cause", "confidence", "summary", "evidence")));
    }

    /** Runs one tool call. Never throws: bad input or an unknown tool becomes an error result. */
    public AgentModel.ToolResult call(String traceId, AgentModel.ToolCall call) {
        try {
            Object result = switch (call.name()) {
                case "get_gateway_metrics" -> data.gatewayMetrics(gateway(call.input(), "gateway"),
                        str(call.input(), "window").orElse("15m"));
                case "get_failed_payments" -> data.failedPayments(new AgentViews.FailedPaymentFilter(
                        str(call.input(), "gateway").orElse(null), str(call.input(), "bank").orElse(null),
                        str(call.input(), "status").map(IncidentTools::failedStatus).orElse(null),
                        integer(call.input(), "since_minutes", 30, 1, 1440),
                        integer(call.input(), "limit", 20, 1, 50)));
                case "get_payment_timeline" -> data.paymentTimeline(paymentId(call.input()))
                        .map(t -> (Object) t.timeline()).orElse(Map.of("error", "no such payment"));
                case "check_circuit_breaker_status" -> data.circuitBreakers();
                case "get_ledger_entries" -> data.ledgerEntries(paymentId(call.input()));
                case "propose_action" -> propose(traceId, call.input());
                default -> throw new IllegalArgumentException("unknown tool '" + call.name()
                        + "'; the available tools are read-only queries, propose_action and submit_hypothesis");
            };
            return new AgentModel.ToolResult(call.id(), json.writeValueAsString(result), false);
        } catch (IllegalArgumentException e) {
            return new AgentModel.ToolResult(call.id(), e.getMessage(), true);
        } catch (JsonProcessingException e) {
            return new AgentModel.ToolResult(call.id(), "result could not be serialised", true);
        }
    }

    private Map<String, Object> propose(String traceId, Map<String, Object> input) {
        var action = ProposalAction.valueOf(required(input, "action").toUpperCase(java.util.Locale.ROOT));
        String target = required(input, "target");
        if (action.targetsGateway()) {
            target = gateway(input, "target");
        } else if (!PAYMENT_ID.matcher(target).matches()) {
            throw new IllegalArgumentException(action + " needs a payment id as target");
        }
        String rationale = required(input, "rationale");
        long id = proposals.propose(traceId, action, target, rationale.length() > 4000
                ? rationale.substring(0, 4000) : rationale);
        var out = new LinkedHashMap<String, Object>();
        out.put("proposal_id", id);
        out.put("status", "PROPOSED");
        out.put("note", "Recorded for a human operator. Nothing has been executed.");
        return out;
    }

    /** Parses submit_hypothesis input; throws IllegalArgumentException when it is malformed. */
    public static Hypothesis hypothesis(Map<String, Object> input) {
        var cause = RootCause.valueOf(required(input, "root_cause").toUpperCase(java.util.Locale.ROOT));
        Object c = input.get("confidence");
        if (!(c instanceof Number n) || n.doubleValue() < 0 || n.doubleValue() > 1) {
            throw new IllegalArgumentException("confidence must be a number between 0 and 1");
        }
        Object ev = input.get("evidence");
        List<String> evidence = ev instanceof List<?> l ? l.stream().map(String::valueOf).toList() : List.of();
        return new Hypothesis(cause, n.doubleValue(), str(input, "gateway").orElse(null),
                str(input, "bank").orElse(null), required(input, "summary"), evidence);
    }

    private String gateway(Map<String, Object> input, String key) {
        String g = required(input, key);
        if (!data.gateways().contains(g)) {
            throw new IllegalArgumentException("unknown gateway '" + g + "'; known: " + data.gateways());
        }
        return g;
    }

    private static String paymentId(Map<String, Object> input) {
        String id = required(input, "payment_id");
        if (!PAYMENT_ID.matcher(id).matches()) {
            throw new IllegalArgumentException("payment_id must look like pay_...");
        }
        return id;
    }

    private static String failedStatus(String s) {
        var up = s.toUpperCase(java.util.Locale.ROOT);
        if (!List.of("FAILED", "PENDING", "MANUAL_REVIEW").contains(up)) {
            throw new IllegalArgumentException("status must be FAILED, PENDING or MANUAL_REVIEW");
        }
        return up;
    }

    private static String required(Map<String, Object> input, String key) {
        return str(input, key).orElseThrow(() -> new IllegalArgumentException(key + " is required"));
    }

    private static Optional<String> str(Map<String, Object> input, String key) {
        Object v = input == null ? null : input.get(key);
        return v == null || v.toString().isBlank() ? Optional.empty() : Optional.of(v.toString());
    }

    private static int integer(Map<String, Object> input, String key, int dflt, int min, int max) {
        Object v = input == null ? null : input.get(key);
        if (v == null) {
            return dflt;
        }
        if (!(v instanceof Number n)) {
            throw new IllegalArgumentException(key + " must be an integer");
        }
        return Math.max(min, Math.min(max, n.intValue()));
    }
}
