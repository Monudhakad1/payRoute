package com.payroute.agent;

import com.payroute.payment.PaymentTimeline;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Everything the agent can see. Immutable records only: no entity, repository or service ever
 * reaches the agent, so there is nothing for it to call that could write.
 */
public final class AgentViews {

    private AgentViews() {
    }

    public record GatewayMetrics(String gateway, String window, long attempts, Double successRate,
                                 Double timeoutRate, Double declineRate, Double errorRate, Long p99LatencyMs,
                                 String circuitState, Map<String, Long> topOutcomeCodes,
                                 Map<String, Double> successRateByBank) {
    }

    public record FailedPaymentFilter(String gateway, String bank, String status, int sinceMinutes, int limit) {
    }

    public record FailedPayment(String paymentId, String status, String gateway, String bank, String outcomeCode,
                                long amountMinor, Instant updatedAt) {
    }

    public record BreakerStatus(String gateway, String state, List<String> recentTransitions) {
    }

    public record LedgerLine(String entryType, String account, long debitMinor, long creditMinor, Instant at) {
    }

    public record Timeline(PaymentTimeline timeline) {
    }
}
