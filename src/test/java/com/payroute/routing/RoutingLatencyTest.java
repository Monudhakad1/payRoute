package com.payroute.routing;

import com.payroute.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Instant;
import java.util.Arrays;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Phase 6a: the decision path, with real Redis, stays inside its latency budget at p99. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RoutingLatencyTest extends AbstractIntegrationTest {

    private static final long BUDGET_MS = 20;

    @Autowired
    RoutingEngine engine;

    @Autowired
    StatsStore stats;

    @Test
    void decisionLatencyUnderBudgetAtP99() {
        for (String gw : new String[] {"gw_a", "gw_b", "gw_c"}) {
            for (int i = 0; i < 50; i++) {
                stats.record(Segment.leaf(gw, "ICICI", "upi", "LOW"), i % 10 != 0, Instant.now());
            }
        }
        var request = new RoutingRequest("ICICI", "upi", "LOW", Set.of());
        for (int i = 0; i < 200; i++) {
            engine.choose(request); // warm up JIT and connections
        }
        long[] nanos = new long[2000];
        for (int i = 0; i < nanos.length; i++) {
            long start = System.nanoTime();
            var decision = engine.choose(request).orElseThrow();
            nanos[i] = System.nanoTime() - start;
            assertThat(decision.fellBackToStatic()).isFalse();
        }
        Arrays.sort(nanos);
        long p99Ms = nanos[(int) (nanos.length * 0.99) - 1] / 1_000_000;
        assertThat(p99Ms).as("p99 decision latency in ms over %d decisions", nanos.length).isLessThan(BUDGET_MS);
    }
}
