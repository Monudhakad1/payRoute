package com.payroute.ops;

import com.payroute.ledger.LedgerEntryView;
import com.payroute.payment.PaymentTimeline;
import com.payroute.webhook.WebhookDelivery;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Response records for the read-only operations API. Never entities. */
public final class OpsViews {

    private OpsViews() {
    }

    public record GatewayRow(String name, String circuitState, Double successRate, double trafficShare,
                             Long p99LatencyMs, int feeBps, long attempts) {
    }

    public record GatewaysResponse(Instant since, List<GatewayRow> gateways) {
    }

    /** successRate is null when the gateway had no attempts in the bucket (no data is not 0%). */
    public record TrafficPoint(Instant bucket, String gateway, long attempts, double share, Double successRate) {
    }

    public record CircuitMarker(String gateway, String from, String to, Instant at) {
    }

    public record TrafficResponse(Instant since, int bucketSeconds, List<TrafficPoint> points,
                                  List<CircuitMarker> circuitEvents) {
    }

    public record PaymentRow(String publicId, long amountMinor, String currency, String status, int attemptCount,
                             String lastGateway, String bank, Instant createdAt, Instant updatedAt) {
    }

    public record Page<T>(List<T> items, int page, int size, long total, Map<String, Long> statusCounts) {
    }

    public record PaymentDetail(PaymentTimeline timeline, List<LedgerEntryView> ledgerEntries,
                                List<WebhookDelivery> webhooks) {
    }

    public record Summary(Double successRateLastHour, long paymentsToday, long volumeTodayMinor,
                          long unresolvedPending, long manualReview, long duplicateCharges, long ledgerImbalance,
                          long webhookDeadLetters, String routingAlgorithm, double explorationShare,
                          Instant generatedAt) {
    }
}
