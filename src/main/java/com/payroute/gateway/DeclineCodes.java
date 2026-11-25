package com.payroute.gateway;

import java.util.Set;

/**
 * Gateway-side declines are worth retrying on another gateway; issuer or customer declines
 * (insufficient funds, invalid card) would be declined anywhere and are final.
 */
public final class DeclineCodes {

    private static final Set<String> RETRYABLE = Set.of(
            "gateway_unavailable", "processing_error", "issuer_unavailable", "rate_limited");

    private DeclineCodes() {
    }

    public static boolean isRetryable(String code) {
        return code != null && RETRYABLE.contains(code);
    }
}
