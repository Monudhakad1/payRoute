package com.payroute.payment;

import java.time.Instant;

/** Read-only snapshot of a payment: what other modules may see. */
public record PaymentView(
        long id,
        String publicId,
        long amountMinor,
        String currency,
        PaymentStatus status,
        String gateway,
        String orderId,
        String paymentMethod,
        String bank,
        Instant createdAt,
        Instant updatedAt) {

    /** Amount band used as a routing segment dimension. Thresholds in paise. */
    public String amountBand() {
        return AmountBand.of(amountMinor);
    }
}
