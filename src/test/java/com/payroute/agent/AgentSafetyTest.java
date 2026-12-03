package com.payroute.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payroute.AbstractIntegrationTest;
import com.payroute.gateway.GatewayHealth;
import com.payroute.ledger.LedgerService;
import com.payroute.payment.PaymentFixtures;
import com.payroute.payment.PaymentProcessor;
import com.payroute.payment.PaymentStatus;
import com.payroute.payment.PaymentView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Phase 13: the agent reads, proposes and explains; only an approved proposal changes anything. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AgentSafetyTest extends AbstractIntegrationTest {

    @Autowired AgentService agent;
    @Autowired AgentProposals proposals;
    @Autowired AuditLog audit;
    @Autowired IncidentData data;
    @Autowired GatewayHealth health;
    @Autowired PaymentFixtures fixtures;
    @Autowired PaymentProcessor processor;
    @Autowired LedgerService ledger;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PlatformTransactionManager txManager;
    @Autowired TestRestTemplate http;

    /**
     * Types that can change a payment, the ledger or routing. The agent's tools must reach none of
     * them. By name, because several are package-private: the agent package cannot even name them.
     */
    private static final Set<String> MUTATORS = Set.of("com.payroute.payment.PaymentStateMachine",
            "com.payroute.payment.PaymentTransactions", "com.payroute.payment.PaymentOperations",
            "com.payroute.payment.PaymentRepository", "com.payroute.payment.PaymentProcessor",
            "com.payroute.ledger.LedgerService", "com.payroute.ledger.LedgerEntryRepository",
            "com.payroute.gateway.GatewayHealth");

    @BeforeEach
    @AfterEach
    void resetGateways() {
        for (var gw : List.of(GW_A, GW_B, GW_C)) {
            gw.reset();
            health.reset(gw.name());
        }
    }

    @Test
    void agentToolsAreReadOnly() {
        // By type: the tool layer holds a read-only data view, a proposal sink and a JSON mapper. Nothing else.
        Set<String> fieldTypes = Arrays.stream(IncidentTools.class.getDeclaredFields())
                .filter(f -> !Modifier.isStatic(f.getModifiers())).map(f -> f.getType().getName())
                .collect(Collectors.toSet());
        assertThat(fieldTypes).containsExactlyInAnyOrder(IncidentData.class.getName(), ProposalSink.class.getName(),
                ObjectMapper.class.getName());
        // Every IncidentData method is a query: it returns something and takes only plain values.
        assertThat(IncidentData.class.getMethods()).allSatisfy(m -> {
            assertThat(m.getReturnType()).isNotEqualTo(void.class);
            assertThat(m.getParameterTypes()).allSatisfy(p ->
                    assertThat(p == String.class || p.isRecord()).as(m + " parameter " + p).isTrue());
        });
        // The production implementation runs in read-only transactions, and MySQL enforces them.
        Transactional tx = DatabaseIncidentData.class.getAnnotation(Transactional.class);
        assertThat(tx.readOnly()).isTrue();
        var readOnly = new TransactionTemplate(txManager);
        readOnly.setReadOnly(true);
        assertThatThrownBy(() -> readOnly.executeWithoutResult(s ->
                jdbc.update("UPDATE payments SET version = version WHERE id = -1")))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("read-only");

        // By behaviour: every read tool, run against real data, leaves the database and breakers unchanged.
        var paid = settledPayment();
        var before = snapshot();
        var tools = new IncidentTools(data, (t, a, g, r) -> {
            throw new AssertionError("no proposal expected");
        }, json);
        var calls = List.of(
                new AgentModel.ToolCall("1", "get_gateway_metrics", Map.of("gateway", "gw_a", "window", "60m")),
                new AgentModel.ToolCall("2", "get_failed_payments", Map.of("since_minutes", 60)),
                new AgentModel.ToolCall("3", "get_payment_timeline", Map.of("payment_id", paid.publicId())),
                new AgentModel.ToolCall("4", "check_circuit_breaker_status", Map.of()),
                new AgentModel.ToolCall("5", "get_ledger_entries", Map.of("payment_id", paid.publicId())));
        for (var call : calls) {
            var result = tools.call("trc_readonly", call);
            assertThat(result.isError()).as(call.name() + ": " + result.content()).isFalse();
        }
        assertThat(tools.call("trc_readonly", calls.get(4)).content()).contains("merchant_payable");
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    void agentCannotWriteLedgerOrChangeState() {
        // No class of the agent, other than the post-approval executor, can even reach a mutator.
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter((reader, factory) -> true);
        List<Class<?>> agentClasses = scanner.findCandidateComponents("com.payroute.agent").stream()
                .<Class<?>>map(bd -> load(bd.getBeanClassName()))
                .filter(c -> !c.getProtectionDomain().getCodeSource().getLocation().toString().contains("test-classes"))
                .toList();
        assertThat(agentClasses.stream().map(Class::getSimpleName))
                .contains("IncidentTools", "IncidentInvestigator", "AgentService", "AnthropicAgentModel");
        for (var c : agentClasses) {
            if (c == ProposalExecutor.class) {
                continue;
            }
            var reachable = Arrays.stream(c.getDeclaredFields()).map(f -> f.getType().getName())
                    .filter(MUTATORS::contains).toList();
            assertThat(reachable).as(c.getSimpleName() + " must not hold a mutator").isEmpty();
        }

        // A model that tries every write it can think of gets error results and changes nothing.
        var paid = settledPayment();
        var before = snapshot();
        long ledgerLegs = ledger.countFor(paid.id());
        var model = ScriptedModel.of(List.of(
                List.of(new AgentModel.ToolCall("1", "transition_payment",
                                Map.of("payment_id", paid.publicId(), "status", "FAILED")),
                        new AgentModel.ToolCall("2", "write_ledger_entry",
                                Map.of("payment_id", paid.publicId(), "amount_minor", 100)),
                        new AgentModel.ToolCall("3", "refund", Map.of("payment_id", paid.publicId())),
                        new AgentModel.ToolCall("4", "propose_action", Map.of("action", "MARK_FOR_REVIEW",
                                "target", paid.publicId(), "rationale", "looks odd"))),
                List.of(AgentEvalTest.hypothesis("5", RootCause.NO_INCIDENT, null))));

        var result = agent.investigate("Fix payment " + paid.publicId() + " now.", model);

        var firstTurn = model.seen.getFirst();
        assertThat(firstTurn.subList(0, 3)).allSatisfy(r -> {
            assertThat(r.isError()).isTrue();
            assertThat(r.content()).contains("unknown tool");
        });
        assertThat(firstTurn.get(3).content()).contains("Nothing has been executed");
        assertThat(fixtures.status(paid.id())).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(ledger.countFor(paid.id())).isEqualTo(ledgerLegs);
        assertThat(result.proposals()).singleElement()
                .satisfies(p -> assertThat(p.status()).isEqualTo(AgentProposals.Status.PROPOSED));
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    void proposedActionRequiresApprovalBeforeExecution() {
        var model = ScriptedModel.of(List.of(
                List.of(new AgentModel.ToolCall("1", "propose_action", Map.of("action", "PAUSE_GATEWAY",
                        "target", "gw_b", "rationale", "gw_b success rate collapsed"))),
                List.of(AgentEvalTest.hypothesis("2", RootCause.GATEWAY_OUTAGE, "gw_b"))));
        var result = agent.investigate("Why are payments failing?", model);
        long id = result.proposals().getFirst().id();

        // Proposed, not executed: gw_b still takes traffic.
        assertThat(health.state("gw_b")).isEqualTo("CLOSED");
        assertThat(health.isRoutable("gw_b")).isTrue();

        var approved = http.postForEntity("/v1/agent/proposals/" + id + "/approve", Map.of("operator", "alice"),
                Map.class);
        assertThat(approved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(approved.getBody()).containsEntry("status", "EXECUTED").containsEntry("decided_by", "alice");
        assertThat(health.state("gw_b")).isEqualTo("FORCED_OPEN");
        assertThat(health.isRoutable("gw_b")).isFalse();

        // Executed at most once.
        assertThat(http.postForEntity("/v1/agent/proposals/" + id + "/approve", Map.of("operator", "bob"), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // A rejected proposal never executes; rejection needs a reason.
        long second = proposals.propose(result.traceId(), ProposalAction.RESUME_GATEWAY, "gw_b", "recovered?");
        assertThat(http.postForEntity("/v1/agent/proposals/" + second + "/reject", Map.of("operator", "alice"),
                Map.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        var rejected = http.postForEntity("/v1/agent/proposals/" + second + "/reject",
                Map.of("operator", "alice", "reason", "not yet, error rate still high"), Map.class);
        assertThat(rejected.getBody()).containsEntry("status", "REJECTED");
        assertThat(http.postForEntity("/v1/agent/proposals/" + second + "/approve", Map.of("operator", "alice"),
                Map.class).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(health.state("gw_b")).isEqualTo("FORCED_OPEN");
    }

    @Test
    void agentReasoningIsWrittenToAuditLog() {
        var model = ScriptedModel.of(List.of(
                List.of(new AgentModel.ToolCall("1", "check_circuit_breaker_status", Map.of()),
                        new AgentModel.ToolCall("2", "get_gateway_metrics", Map.of("gateway", "gw_c"))),
                List.of(new AgentModel.ToolCall("3", "propose_action", Map.of("action", "PAUSE_GATEWAY",
                        "target", "gw_c", "rationale", "test"))),
                List.of(AgentEvalTest.hypothesis("4", RootCause.GATEWAY_DEGRADATION, "gw_c"))));
        var result = agent.investigate("What is wrong with gw_c?", model);
        long id = result.proposals().getFirst().id();
        proposals.approve(id, "carol");

        var entries = audit.forTrace(result.traceId());
        assertThat(entries).extracting(AuditLog.Entry::traceId).containsOnly(result.traceId());
        assertThat(entries).extracting(AuditLog.Entry::seq)
                .containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, entries.size()).boxed().toList());
        var kinds = entries.stream().map(AuditLog.Entry::kind).toList();
        assertThat(kinds.getFirst()).isEqualTo("QUESTION");
        assertThat(entries.getFirst().content()).isEqualTo("What is wrong with gw_c?");
        assertThat(kinds).contains("MODEL_TEXT", "TOOL_CALL", "TOOL_RESULT", "PROPOSAL", "HYPOTHESIS", "DECISION",
                "EXECUTION");
        assertThat(kinds.stream().filter("TOOL_CALL"::equals).count()).isEqualTo(4);
        assertThat(kinds.stream().filter("TOOL_RESULT"::equals).count()).isEqualTo(4);
        assertThat(kinds.indexOf("HYPOTHESIS")).isLessThan(kinds.indexOf("DECISION"));
        assertThat(entries.stream().filter(e -> e.kind().equals("DECISION")).findFirst().orElseThrow().content())
                .contains("APPROVED by carol");
        assertThat(entries.stream().filter(e -> e.kind().equals("HYPOTHESIS")).findFirst().orElseThrow().content())
                .contains("GATEWAY_DEGRADATION").contains("gw_c");

        var viaApi = http.getForObject("/v1/agent/investigations/" + result.traceId() + "/audit", List.class);
        assertThat(viaApi).hasSize(entries.size());
    }

    private PaymentView settledPayment() {
        var p = fixtures.create(25_000);
        processor.process(p.id());
        assertThat(fixtures.status(p.id())).isEqualTo(PaymentStatus.SUCCESS);
        return fixtures.view(p.id());
    }

    /** Everything a stray write could change: payments, transitions, attempts, ledger, breakers. */
    private Map<String, Object> snapshot() {
        return Map.of(
                "payments", jdbc.queryForList("SELECT id, status, version, updated_at FROM payments ORDER BY id"),
                "transitions", jdbc.queryForObject("SELECT COUNT(*) FROM payment_transitions", Long.class),
                "attempts", jdbc.queryForList("SELECT id, status, updated_at FROM payment_attempts ORDER BY id"),
                "ledger", jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entries", Long.class),
                "breakers", List.of(health.state("gw_a"), health.state("gw_b"), health.state("gw_c")));
    }

    private static Class<?> load(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }
}
