package com.payroute.webhook;

import com.payroute.payment.PaymentStatusChanged;

import java.time.Instant;

/** The Kafka message for one payment transition. Keyed by payment id, so order per payment holds. */
public record LifecycleEvent(
        String eventId,
        String paymentId,
        int seq,
        String fromStatus,
        String toStatus,
        String reason,
        long amountMinor,
        String currency,
        String orderId,
        String gateway,
        String bank,
        Instant occurredAt) {

    static LifecycleEvent from(PaymentStatusChanged e) {
        return new LifecycleEvent(e.eventId(), e.publicId(), e.seq(), e.from() == null ? null : e.from().name(),
                e.to().name(), e.reason().name(), e.amountMinor(), e.currency(), e.orderId(), e.gateway(), e.bank(),
                e.occurredAt());
    }

    /** Merchant-facing type, or null if merchants are not told about this status. */
    String webhookType() {
        return switch (toStatus) {
            case "SUCCESS" -> "payment.succeeded";
            case "FAILED" -> "payment.failed";
            case "PENDING" -> "payment.pending";
            case "MANUAL_REVIEW" -> "payment.under_review";
            case "REFUNDED" -> "payment.refunded";
            default -> null;
        };
    }
}
