package com.payroute.api;

import com.payroute.payment.PaymentView;

import java.time.Instant;

public record PaymentResponse(
        String publicId,
        String status,
        long amountMinor,
        String currency,
        String orderId,
        String gateway,
        Instant createdAt,
        Instant updatedAt) {

    static PaymentResponse from(PaymentView p) {
        return new PaymentResponse(p.publicId(), p.status().name(), p.amountMinor(), p.currency(), p.orderId(),
                p.gateway(), p.createdAt(), p.updatedAt());
    }
}
