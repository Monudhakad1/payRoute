package com.payroute.agent;

import com.payroute.payment.PaymentStatus;
import com.payroute.payment.PaymentTimeline;
import com.payroute.payment.PaymentView;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** A frozen snapshot of the system during one scripted incident. */
record InMemoryIncidentData(Map<String, AgentViews.GatewayMetrics> metrics,
                            List<AgentViews.FailedPayment> failed,
                            List<AgentViews.BreakerStatus> breakers) implements IncidentData {

    @Override
    public List<String> gateways() {
        return List.copyOf(new java.util.TreeSet<>(metrics.keySet()));
    }

    @Override
    public AgentViews.GatewayMetrics gatewayMetrics(String gateway, String window) {
        DatabaseIncidentData.parseWindow(window);
        var m = metrics.get(gateway);
        return new AgentViews.GatewayMetrics(m.gateway(), window, m.attempts(), m.successRate(), m.timeoutRate(),
                m.declineRate(), m.errorRate(), m.p99LatencyMs(), m.circuitState(), m.topOutcomeCodes(),
                m.successRateByBank());
    }

    @Override
    public List<AgentViews.FailedPayment> failedPayments(AgentViews.FailedPaymentFilter f) {
        return failed.stream()
                .filter(p -> f.gateway() == null || f.gateway().equals(p.gateway()))
                .filter(p -> f.bank() == null || f.bank().equalsIgnoreCase(p.bank()))
                .filter(p -> f.status() == null || f.status().equals(p.status()))
                .limit(f.limit()).toList();
    }

    @Override
    public Optional<AgentViews.Timeline> paymentTimeline(String paymentId) {
        return failed.stream().filter(p -> p.paymentId().equals(paymentId)).findFirst().map(p -> {
            Instant created = p.updatedAt().minusSeconds(12);
            var view = new PaymentView(1, p.paymentId(), p.amountMinor(), "INR", PaymentStatus.valueOf(p.status()),
                    p.gateway(), "ord_" + p.paymentId(), "card", p.bank(), created, p.updatedAt());
            var attempt = new PaymentTimeline.Attempt(1, p.gateway(), p.paymentId() + "_1",
                    p.status().equals("PENDING") ? "TIMED_OUT" : "DECLINED", p.outcomeCode(), null,
                    p.status().equals("PENDING") ? 10_000 : 300, created.plusSeconds(1), p.updatedAt());
            var transitions = List.of(
                    new PaymentTimeline.Transition(1, null, "CREATED", "CREATED", null, created),
                    new PaymentTimeline.Transition(2, "CREATED", "PROCESSING", "PROCESSING_STARTED", null,
                            created.plusSeconds(1)),
                    new PaymentTimeline.Transition(3, "PROCESSING", p.status(),
                            p.status().equals("PENDING") ? "GATEWAY_TIMEOUT" : "GATEWAY_DECLINED", p.outcomeCode(),
                            p.updatedAt()));
            return new AgentViews.Timeline(new PaymentTimeline(view, "idem_" + p.paymentId(), 0, null,
                    List.of(attempt), transitions));
        });
    }

    @Override
    public List<AgentViews.BreakerStatus> circuitBreakers() {
        return breakers;
    }

    @Override
    public List<AgentViews.LedgerLine> ledgerEntries(String paymentId) {
        return List.of(); // failed and pending payments have no ledger entries
    }
}
