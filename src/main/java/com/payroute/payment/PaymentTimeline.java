package com.payroute.payment;

import java.time.Instant;
import java.util.List;

/** Everything the operations console shows for one payment. Records only, never entities. */
public record PaymentTimeline(
        PaymentView payment,
        String idempotencyKey,
        int pollCount,
        Instant nextPollAt,
        List<Attempt> attempts,
        List<Transition> transitions) {

    public record Attempt(int attemptNo, String gateway, String reference, String status, String outcomeCode,
                          String gatewayTxnId, Integer latencyMs, Instant createdAt, Instant updatedAt) {
    }

    public record Transition(int seq, String from, String to, String reason, String detail, Instant occurredAt) {
    }
}
