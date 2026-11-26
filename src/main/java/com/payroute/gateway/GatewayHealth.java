package com.payroute.gateway;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * One Resilience4j circuit breaker per gateway, opened by failure rate and slow-call rate,
 * closed again by half-open probes.
 *
 * <p>Hard declines (insufficient funds and the like) count as successes: the gateway worked,
 * the customer's issuer said no. Retryable declines, errors and timeouts count as failures.
 */
@Component
public class GatewayHealth {

    private final CircuitBreakerRegistry registry;

    public GatewayHealth(GatewayProperties properties) {
        var b = properties.breaker();
        var config = CircuitBreakerConfig.custom()
                .failureRateThreshold(b.failureRateThreshold())
                .slowCallRateThreshold(b.slowCallRateThreshold())
                .slowCallDurationThreshold(b.slowCallDuration())
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(b.slidingWindowSize())
                .minimumNumberOfCalls(b.minimumCalls())
                .waitDurationInOpenState(b.waitInOpen())
                .permittedNumberOfCallsInHalfOpenState(b.halfOpenCalls())
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .build();
        this.registry = CircuitBreakerRegistry.of(config);
        properties.registry().keySet().forEach(name -> registry.circuitBreaker(name).getEventPublisher()
                .onStateTransition(e -> remember(new CircuitEvent(name,
                        e.getStateTransition().getFromState().name(), e.getStateTransition().getToState().name(),
                        e.getCreationTime().toInstant()))));
    }

    /** A breaker state change, kept in memory so the console can mark when a circuit opened. */
    public record CircuitEvent(String gateway, String from, String to, java.time.Instant at) {
    }

    private static final int MAX_EVENTS = 500;
    private final java.util.Deque<CircuitEvent> events = new java.util.concurrent.ConcurrentLinkedDeque<>();

    private void remember(CircuitEvent event) {
        events.addLast(event);
        while (events.size() > MAX_EVENTS) {
            events.pollFirst();
        }
    }

    public java.util.List<CircuitEvent> eventsSince(java.time.Instant since) {
        return events.stream().filter(e -> !e.at().isBefore(since)).toList();
    }

    public CircuitBreaker breaker(String gateway) {
        return registry.circuitBreaker(gateway);
    }

    /** Whether routing may consider this gateway. HALF_OPEN is routable: that is how probes happen. */
    public boolean isRoutable(String gateway) {
        return switch (breaker(gateway).getState()) {
            case CLOSED, HALF_OPEN, DISABLED, METRICS_ONLY -> true;
            case OPEN, FORCED_OPEN -> false;
        };
    }

    public String state(String gateway) {
        return breaker(gateway).getState().name();
    }

    /** Acquires a call permission; false if the breaker rejects the call. */
    boolean tryAcquire(String gateway) {
        return breaker(gateway).tryAcquirePermission();
    }

    /** Observes every completed gateway call (metrics). Listeners must not throw or block. */
    public interface CallListener {
        void called(String gateway, GatewayOutcome outcome, Duration elapsed);
    }

    private final java.util.List<CallListener> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();

    public void onCall(CallListener listener) {
        listeners.add(listener);
    }

    void record(String gateway, GatewayOutcome outcome, Duration elapsed) {
        for (var l : listeners) {
            try {
                l.called(gateway, outcome, elapsed);
            } catch (RuntimeException ignored) {
                // A metrics failure must never affect a payment.
            }
        }
        var breaker = breaker(gateway);
        long nanos = elapsed.toNanos();
        switch (outcome) {
            case GatewayOutcome.Succeeded s -> breaker.onSuccess(nanos, TimeUnit.NANOSECONDS);
            case GatewayOutcome.Declined d when !d.retryable() -> breaker.onSuccess(nanos, TimeUnit.NANOSECONDS);
            case GatewayOutcome.Declined d -> breaker.onError(nanos, TimeUnit.NANOSECONDS, new GatewayFailure(d.code()));
            case GatewayOutcome.TimedOut t -> breaker.onError(nanos, TimeUnit.NANOSECONDS, new GatewayFailure("timeout"));
            case GatewayOutcome.Errored e -> breaker.onError(nanos, TimeUnit.NANOSECONDS, new GatewayFailure(e.reason()));
        }
    }

    /** Operator or approved-agent action: take a gateway out of routing until resumed. */
    public void forceOpen(String gateway) {
        breaker(gateway).transitionToForcedOpenState();
    }

    public void resume(String gateway) {
        breaker(gateway).transitionToClosedState();
    }

    /** Back to CLOSED with empty metrics. */
    public void reset(String gateway) {
        breaker(gateway).reset();
    }

    static final class GatewayFailure extends RuntimeException {
        GatewayFailure(String reason) {
            super(reason, null, false, false);
        }
    }
}
