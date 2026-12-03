package com.payroute.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * Replays scripted incidents through the real investigator loop and tool layer, and scores
 * root-cause accuracy. Correct means the right category and, where one is at fault, the right
 * gateway. The report always carries its denominator.
 */
final class EvalHarness {

    record Outcome(String incident, RootCause expected, String expectedGateway, RootCause got, String gotGateway,
                   boolean correct, String stoppedBecause, int toolCalls) {
    }

    record Report(String model, int correct, int total, Map<RootCause, int[]> perCause, List<Outcome> outcomes) {
        String headline() {
            return String.format("Root-cause accuracy (%s): %d/%d (%.1f%%) on %d scripted incidents", model, correct,
                    total, 100.0 * correct / total, total);
        }

        String table() {
            var sb = new StringBuilder(headline()).append('\n');
            perCause.forEach((c, v) -> sb.append(String.format("  %-22s %d/%d%n", c, v[0], v[1])));
            outcomes.stream().filter(o -> !o.correct()).forEach(o -> sb.append(String.format(
                    "  miss %-34s expected %s %s, got %s %s (%s)%n", o.incident(), o.expected(),
                    o.expectedGateway() == null ? "" : o.expectedGateway(), o.got(),
                    o.gotGateway() == null ? "" : o.gotGateway(), o.stoppedBecause())));
            return sb.toString();
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule())
            .setPropertyNamingStrategy(com.fasterxml.jackson.databind.PropertyNamingStrategies.SNAKE_CASE);

    static Report run(String modelName, Function<ScriptedIncidents.Incident, AgentModel> modelFor,
                      List<ScriptedIncidents.Incident> incidents) {
        var outcomes = new ArrayList<Outcome>();
        var perCause = new TreeMap<RootCause, int[]>();
        var ids = new AtomicLong();
        for (var incident : incidents) {
            ProposalSink proposals = (trace, action, target, rationale) -> ids.incrementAndGet();
            AuditSink audit = (trace, kind, content) -> {
            };
            var tools = new IncidentTools(incident.data(), proposals, JSON);
            var result = new IncidentInvestigator(modelFor.apply(incident), tools, audit, JSON)
                    .investigate("eval-" + incident.id(), incident.question());
            var h = result.hypothesis();
            RootCause got = h.map(Hypothesis::rootCause).orElse(null);
            String gotGateway = h.map(Hypothesis::gateway).orElse(null);
            boolean correct = got == incident.expected()
                    && (incident.expectedGateway() == null || incident.expectedGateway().equals(gotGateway));
            outcomes.add(new Outcome(incident.id(), incident.expected(), incident.expectedGateway(), got, gotGateway,
                    correct, result.stoppedBecause(), result.calls().size()));
            var tally = perCause.computeIfAbsent(incident.expected(), c -> new int[2]);
            tally[1]++;
            if (correct) {
                tally[0]++;
            }
        }
        int correct = (int) outcomes.stream().filter(Outcome::correct).count();
        return new Report(modelName, correct, outcomes.size(), perCause, outcomes);
    }
}
