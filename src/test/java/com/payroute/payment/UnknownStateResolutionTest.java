package com.payroute.payment;

import com.jayway.jsonpath.JsonPath;
import com.payroute.support.StubGateway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 7: circuit-aware routing, failover from definite failures only, and resolution of the
 * unknown state. Every scenario checks the one thing that matters: exactly one settlement.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class UnknownStateResolutionTest extends AbstractFlowTest {

    @Autowired
    TestRestTemplate http;

    @Autowired
    PaymentTransactions tx;

    @Autowired
    com.payroute.gateway.GatewayAdapter adapter;

    @Test
    void timeoutDoesNotTriggerFailover() {
        allGateways(ref -> StubGateway.chargeThenHang(ref, 2000)); // read timeout is 800ms in tests
        var p = fixtures.create(10000);
        processor.process(p.id());

        assertThat(fixtures.status(p.id())).isEqualTo(PaymentStatus.PENDING);
        var t = timeline(p);
        assertThat(t.attempts()).singleElement().satisfies(a -> assertThat(a.status()).isEqualTo("TIMED_OUT"));
        assertThat(totalCharges()).isEqualTo(1); // no second gateway was asked
        assertThat(ledgerLegs(p.id())).isZero();
    }

    @Test
    void ambiguousServerErrorIsPendingNotFailover() {
        allGateways(ref -> StubGateway.raw(503, "", StubGateway.Recorded.NOTHING));
        var p = fixtures.create(10000);
        processor.process(p.id());
        assertThat(fixtures.status(p.id())).isEqualTo(PaymentStatus.PENDING);
        assertThat(totalCharges()).isEqualTo(1);
    }

    @Test
    void pendingPaymentIsPolledUntilResolved() {
        allGateways(ref -> StubGateway.chargeThenHang(ref, 2000));
        var p = fixtures.create(10000);
        processor.process(p.id());
        String gateway = fixtures.view(p.id()).gateway();

        var statusCalls = new AtomicInteger();
        stub(gateway).statusOverride(ref -> statusCalls.incrementAndGet() <= 2 ? 503 : null);

        await(() -> {
            resolver.runOnce();
            return fixtures.status(p.id()) != PaymentStatus.PENDING;
        });

        assertThat(fixtures.status(p.id())).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(statusCalls.get()).isGreaterThanOrEqualTo(3);
        var t = timeline(p);
        assertThat(t.pollCount()).isEqualTo(2);
        assertThat(t.transitions()).extracting(PaymentTimeline.Transition::reason).contains("RESOLVED_SUCCEEDED");
        assertThat(ledgerLegs(p.id())).isEqualTo(2);
    }

    @Test
    void lateGatewaySuccessResolvesPendingToSuccess() {
        allGateways(ref -> StubGateway.chargeThenHang(ref, 2000));
        var p = fixtures.create(10000);
        processor.process(p.id());
        var attempt = timeline(p).attempts().getFirst();
        String txn = stub(attempt.gateway()).txnIdFor(attempt.reference());

        assertThat(callback(attempt.gateway(), attempt.reference(), txn)).isEqualTo("SETTLED");
        assertThat(fixtures.status(p.id())).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(timeline(p).transitions().getLast().reason()).isEqualTo("LATE_GATEWAY_CONFIRMATION");
        assertThat(ledgerLegs(p.id())).isEqualTo(2);

        // The gateway retries its callback: nothing changes.
        assertThat(callback(attempt.gateway(), attempt.reference(), txn)).isEqualTo("ALREADY_RECORDED");
        resolver.runOnce();
        assertThat(ledgerLegs(p.id())).isEqualTo(2);
    }

    @Test
    void lateGatewaySuccessAfterFailoverProducesOneLedgerEntry() {
        // First attempt: the gateway says "declined, try elsewhere" but actually charged.
        allGateways(ref -> ref.endsWith("_a1") ? StubGateway.lieDeclined(ref) : StubGateway.succeed(ref));
        var p = fixtures.create(10000);
        processor.process(p.id());

        var t = timeline(p);
        assertThat(fixtures.status(p.id())).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(t.attempts()).hasSize(2);
        var lied = t.attempts().getFirst();
        assertThat(lied.status()).isEqualTo("DECLINED");
        assertThat(t.attempts().get(1).gateway()).isNotEqualTo(lied.gateway());
        assertThat(ledgerLegs(p.id())).isEqualTo(2);

        // Later the first gateway reveals its charge.
        String txn = stub(lied.gateway()).txnIdFor(lied.reference());
        assertThat(callback(lied.gateway(), lied.reference(), txn)).isEqualTo("DUPLICATE_CHARGE");

        assertThat(ledgerLegs(p.id())).isEqualTo(2); // still exactly one settlement
        assertThat(timeline(p).attempts().getFirst().status()).isEqualTo("DUPLICATE_CHARGE");
        assertThat(fixtures.status(p.id())).isEqualTo(PaymentStatus.SUCCESS);
    }

    @Test
    void lateSuccessOnFailedPaymentSettlesOnceAndFlagsTheRest() {
        allGateways(StubGateway::lieDeclined); // every gateway lies
        var p = fixtures.create(10000);
        processor.process(p.id());
        assertThat(fixtures.status(p.id())).isEqualTo(PaymentStatus.FAILED);
        var attempts = timeline(p).attempts();
        assertThat(attempts).hasSize(3);

        var second = attempts.get(1);
        assertThat(callback(second.gateway(), second.reference(), stub(second.gateway()).txnIdFor(second.reference())))
                .isEqualTo("SETTLED");
        var third = attempts.get(2);
        assertThat(callback(third.gateway(), third.reference(), stub(third.gateway()).txnIdFor(third.reference())))
                .isEqualTo("DUPLICATE_CHARGE");

        assertThat(fixtures.status(p.id())).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(timeline(p).transitions()).extracting(PaymentTimeline.Transition::to)
                .containsSubsequence("FAILED", "SUCCESS");
        assertThat(ledgerLegs(p.id())).isEqualTo(2);
        assertThat(ledger.imbalance()).isZero();
    }

    @Test
    void pollBudgetExhaustedMovesPaymentToManualReview() {
        allGateways(ref -> StubGateway.chargeThenHang(ref, 2000));
        var p = fixtures.create(10000);
        processor.process(p.id());
        stub(fixtures.view(p.id()).gateway()).statusOverride(ref -> 503);

        await(() -> {
            resolver.runOnce();
            return fixtures.status(p.id()) != PaymentStatus.PENDING;
        });

        assertThat(fixtures.status(p.id())).isEqualTo(PaymentStatus.MANUAL_REVIEW);
        var t = timeline(p);
        assertThat(t.pollCount()).isEqualTo(8);
        assertThat(t.nextPollAt()).isNull();
        assertThat(ledgerLegs(p.id())).isZero();
    }

    @Test
    void openCircuitExcludesGatewayFromRouting() {
        health.forceOpen("gw_a");
        try {
            for (int i = 0; i < 15; i++) {
                var p = fixtures.create(1000);
                processor.process(p.id());
                assertThat(timeline(p).attempts()).allSatisfy(a -> assertThat(a.gateway()).isNotEqualTo("gw_a"));
            }
            assertThat(GW_A.chargeCount()).isZero();
        } finally {
            health.resume("gw_a");
        }
    }

    @Test
    void slowButNotTimedOutCompletesCorrectly() {
        allGateways(ref -> StubGateway.chargeThenHang(ref, 650)); // just under the 800ms read timeout
        var p = fixtures.create(1000);
        processor.process(p.id());
        assertThat(fixtures.status(p.id())).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(ledgerLegs(p.id())).isEqualTo(2);
    }

    @Test
    void crashBetweenGatewayCallAndDatabaseWriteIsRecovered() {
        var p = fixtures.create(3000);
        tx.startProcessing(p.id());
        var ticket = tx.openAttempt(p.id(), "gw_b");
        adapter.charge("gw_b", ticket.chargeRequest()); // the gateway charges...
        // ...and the process dies before recording anything. Recovery finds it stuck.
        tx.recoverStuckProcessing(p.id(), Instant.now().plus(Duration.ofSeconds(1)));
        assertThat(fixtures.status(p.id())).isEqualTo(PaymentStatus.PENDING);

        await(() -> {
            resolver.runOnce();
            return fixtures.status(p.id()) != PaymentStatus.PENDING;
        });
        assertThat(fixtures.status(p.id())).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(ledgerLegs(p.id())).isEqualTo(2);
    }

    private String callback(String gateway, String reference, String txnId) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Gateway-Secret", "dev-callback-secret");
        String body = "{\"reference\":\"" + reference + "\",\"status\":\"SUCCEEDED\",\"gateway_txn_id\":\"" + txnId + "\"}";
        var response = http.postForEntity("/v1/gateway-callbacks/" + gateway, new HttpEntity<>(body, headers),
                String.class);
        assertThat(response.getStatusCode().is2xxSuccessful()).as(response.toString()).isTrue();
        return JsonPath.read(response.getBody(), "$.result");
    }

    static void await(BooleanSupplier done) {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (!done.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("condition not reached within 15s");
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }
}
