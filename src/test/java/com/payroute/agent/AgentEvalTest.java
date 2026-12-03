package com.payroute.agent;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 13 eval, deterministic part: proves the harness replays 48 incidents through the real
 * loop and tools and scores them correctly. It does not measure a model; the only accuracy figure
 * is the one {@link LiveModelEvalTest} prints for Claude.
 */
class AgentEvalTest {

    private final List<ScriptedIncidents.Incident> incidents = ScriptedIncidents.all();

    @Test
    void agentRootCauseAccuracyOnScriptedIncidents() {
        assertThat(incidents).hasSize(48);
        assertThat(incidents.stream().collect(Collectors.groupingBy(ScriptedIncidents.Incident::expected,
                Collectors.counting()))).allSatisfy((cause, n) -> assertThat(n).isEqualTo(8L));
        assertThat(incidents.stream().map(ScriptedIncidents.Incident::id).distinct()).hasSize(48);
        assertThat(ScriptedIncidents.all()).isEqualTo(incidents); // reproducible

        // An investigator that looks at the evidence through the real tools, then answers with the
        // ground truth: every incident must be scored correct, and every tool call must succeed.
        var oracle = EvalHarness.run("oracle", this::oracle, incidents);
        assertThat(oracle.total()).isEqualTo(48);
        assertThat(oracle.correct()).isEqualTo(48);
        assertThat(oracle.outcomes()).allSatisfy(o -> assertThat(o.toolCalls()).isGreaterThanOrEqualTo(6));

        // A model that always says "no incident" gets exactly the 8 no-incident cases.
        var constant = EvalHarness.run("constant", i -> answering(RootCause.NO_INCIDENT, null), incidents);
        assertThat(constant.correct()).isEqualTo(8);
        assertThat(constant.total()).isEqualTo(48);

        // The right cause on the wrong gateway is wrong.
        var wrongGateway = EvalHarness.run("wrong-gateway",
                i -> answering(i.expected(), i.expectedGateway() == null ? null : "gw_none"), incidents);
        assertThat(wrongGateway.correct()).isEqualTo(16); // only the two causes with no gateway at fault

        System.out.println("Eval harness check passed on " + oracle.total() + " scripted incidents. "
                + "Model accuracy comes only from LiveModelEvalTest.");
    }

    @Test
    void evidenceInTheToolsDistinguishesTheCauses() {
        // Sanity of the fixtures: the target gateway really is the outlier the cause describes.
        for (var i : incidents) {
            var m = i.data().metrics();
            switch (i.expected()) {
                case GATEWAY_OUTAGE -> assertThat(m.get(i.expectedGateway()).successRate()).isLessThan(0.15);
                case GATEWAY_TIMEOUTS -> assertThat(m.get(i.expectedGateway()).timeoutRate()).isGreaterThan(0.2);
                case GATEWAY_DEGRADATION -> assertThat(m.get(i.expectedGateway()).successRate()).isBetween(0.5, 0.8);
                case BANK_SPECIFIC_FAILURE -> assertThat(m.get(i.expectedGateway()).successRateByBank()
                        .get(i.expectedBank())).isLessThan(0.25);
                case CUSTOMER_DECLINES -> assertThat(m.values()).allSatisfy(g ->
                        assertThat(g.topOutcomeCodes().keySet().iterator().next()).isEqualTo("insufficient_funds"));
                case NO_INCIDENT -> assertThat(m.values()).allSatisfy(g -> assertThat(g.successRate()).isGreaterThan(0.9));
            }
        }
    }

    private AgentModel oracle(ScriptedIncidents.Incident incident) {
        return ScriptedModel.of(List.of(
                List.of(ScriptedModel.call("1", "check_circuit_breaker_status", Map.of())),
                List.of(ScriptedModel.call("2", "get_gateway_metrics", Map.of("gateway", "gw_a", "window", "15m")),
                        ScriptedModel.call("3", "get_gateway_metrics", Map.of("gateway", "gw_b")),
                        ScriptedModel.call("4", "get_gateway_metrics", Map.of("gateway", "gw_c"))),
                List.of(ScriptedModel.call("5", "get_failed_payments", Map.of("limit", 10))),
                List.of(hypothesis("6", incident.expected(), incident.expectedGateway()))));
    }

    private static AgentModel answering(RootCause cause, String gateway) {
        return ScriptedModel.of(List.of(List.of(hypothesis("1", cause, gateway))));
    }

    static AgentModel.ToolCall hypothesis(String id, RootCause cause, String gateway) {
        var input = new java.util.HashMap<String, Object>();
        input.put("root_cause", cause.name());
        input.put("confidence", 0.8);
        input.put("summary", "scripted");
        input.put("evidence", new ArrayList<>(Arrays.asList("scripted")));
        if (gateway != null) {
            input.put("gateway", gateway);
        }
        return ScriptedModel.call(id, IncidentTools.SUBMIT_HYPOTHESIS, input);
    }
}
