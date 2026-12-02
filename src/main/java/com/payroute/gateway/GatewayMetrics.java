package com.payroute.gateway;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-gateway call metrics for Prometheus:
 * <ul>
 *   <li>{@code payroute_gateway_call_seconds{gateway,outcome}}: count and latency histogram of every call;</li>
 *   <li>{@code payroute_gateway_circuit_state{gateway}}: 0 closed, 1 half-open, 2 open, 3 forced open;</li>
 *   <li>{@code payroute_gateway_routable{gateway}}: 1 if routing may use the gateway.</li>
 * </ul>
 */
@Component
public class GatewayMetrics {

    private final MeterRegistry registry;
    private final Map<String, Timer> timers = new ConcurrentHashMap<>();

    public GatewayMetrics(MeterRegistry registry, GatewayHealth health, GatewayDirectory directory) {
        this.registry = registry;
        health.onCall(this::record);
        for (String gw : directory.names()) {
            Gauge.builder("payroute.gateway.circuit.state", health, h -> code(h.state(gw)))
                    .tag("gateway", gw).description("0 closed, 1 half-open, 2 open, 3 forced open").register(registry);
            Gauge.builder("payroute.gateway.routable", health, h -> h.isRoutable(gw) ? 1 : 0)
                    .tag("gateway", gw).register(registry);
        }
    }

    private void record(String gateway, GatewayOutcome outcome, Duration elapsed) {
        String name = switch (outcome) {
            case GatewayOutcome.Succeeded s -> "succeeded";
            case GatewayOutcome.Declined d -> d.retryable() ? "declined_retryable" : "declined";
            case GatewayOutcome.TimedOut t -> "timed_out";
            case GatewayOutcome.Errored e -> "errored";
        };
        timers.computeIfAbsent(gateway + "|" + name, k -> Timer.builder("payroute.gateway.call")
                        .tags("gateway", gateway, "outcome", name)
                        .publishPercentileHistogram()
                        .maximumExpectedValue(Duration.ofSeconds(15))
                        .register(registry))
                .record(elapsed);
    }

    static double code(String state) {
        return switch (state) {
            case "CLOSED" -> 0;
            case "HALF_OPEN" -> 1;
            case "OPEN" -> 2;
            case "FORCED_OPEN" -> 3;
            default -> -1;
        };
    }
}
