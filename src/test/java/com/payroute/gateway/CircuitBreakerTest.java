package com.payroute.gateway;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Phase 7: breaker behaviour, with the real Resilience4j state machine. */
class CircuitBreakerTest {

    private final GatewayHealth health = new GatewayHealth(new GatewayProperties(
            Map.of("gw_x", GatewayAdapterTest.config("http://127.0.0.1:1", Duration.ofSeconds(1))),
            GatewayAdapterTest.breaker()));

    @Test
    void repeatedFailuresOpenCircuit() {
        for (int i = 0; i < 10; i++) {
            assertThat(health.tryAcquire("gw_x")).isTrue();
            health.record("gw_x", new GatewayOutcome.Errored("http_503", false), Duration.ofMillis(5));
        }
        assertThat(health.state("gw_x")).isEqualTo("OPEN");
        assertThat(health.isRoutable("gw_x")).isFalse();
        assertThat(health.tryAcquire("gw_x")).isFalse();
    }

    @Test
    void hardDeclinesDoNotOpenCircuit() {
        for (int i = 0; i < 20; i++) {
            health.tryAcquire("gw_x");
            health.record("gw_x", new GatewayOutcome.Declined("insufficient_funds", false), Duration.ofMillis(5));
        }
        assertThat(health.state("gw_x")).isEqualTo("CLOSED");
    }

    @Test
    void halfOpenProbeRestoresGatewayAfterRecovery() throws Exception {
        repeatedFailuresOpenCircuit();
        Thread.sleep(250); // wait-in-open is 100ms in this config; transition is automatic

        assertThat(health.state("gw_x")).isEqualTo("HALF_OPEN");
        assertThat(health.isRoutable("gw_x")).isTrue();
        for (int i = 0; i < 3; i++) {
            assertThat(health.tryAcquire("gw_x")).isTrue();
            health.record("gw_x", new GatewayOutcome.Succeeded("t" + i), Duration.ofMillis(5));
        }
        assertThat(health.state("gw_x")).isEqualTo("CLOSED");
        assertThat(health.eventsSince(java.time.Instant.EPOCH)).extracting(GatewayHealth.CircuitEvent::to)
                .containsSubsequence("OPEN", "HALF_OPEN", "CLOSED");
    }
}
