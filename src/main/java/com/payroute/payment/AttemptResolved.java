package com.payroute.payment;

import java.time.Instant;

/**
 * A gateway attempt's outcome became known. Feeds routing statistics after commit. A timed-out
 * attempt publishes this only when it is resolved, so the reward is delayed, not guessed.
 */
public record AttemptResolved(String gateway, String bank, String paymentMethod, String amountBand,
                              boolean success, Instant occurredAt) {
}
