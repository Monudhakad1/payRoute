package com.payroute.gateway;

import java.time.Duration;

/**
 * Everything a charge call can end in. Sealed, so every {@code switch} over it is exhaustive:
 * adding a fifth outcome is a compile error at every place that must handle it.
 */
public sealed interface GatewayOutcome {

    /** The gateway confirmed the charge. */
    record Succeeded(String gatewayTxnId) implements GatewayOutcome {
    }

    /** The gateway definitively refused. {@code retryable} means another gateway may succeed. */
    record Declined(String code, boolean retryable) implements GatewayOutcome {
    }

    /** No answer within the read timeout. The charge may have happened: this is UNKNOWN, not failed. */
    record TimedOut(Duration after) implements GatewayOutcome {
    }

    /**
     * Something other than a clean answer. {@code chargeCertainlyNotMade} is true only when the
     * request provably never reached the gateway (connection refused, connect timeout, circuit
     * open). Otherwise the outcome is as unknown as a timeout.
     */
    record Errored(String reason, boolean chargeCertainlyNotMade) implements GatewayOutcome {
    }
}
