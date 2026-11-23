package com.payroute.payment;

import java.time.Instant;

/**
 * Published inside the transaction that changed the status. Listeners that act on it outside
 * the database must use {@code @TransactionalEventListener(phase = AFTER_COMMIT)}, so a
 * rolled-back change is never seen.
 */
public record PaymentStatusChanged(
        long paymentId,
        String publicId,
        PaymentStatus from,
        PaymentStatus to,
        TransitionReason reason,
        int seq,
        long amountMinor,
        String currency,
        String orderId,
        String gateway,
        String bank,
        String paymentMethod,
        Instant occurredAt) {

    /** Stable across retries and redeliveries: one id per (payment, transition). */
    public String eventId() {
        return "evt_" + publicId + "_" + seq;
    }
}
