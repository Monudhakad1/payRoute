package com.payroute.payment;

/** Coarse amount buckets for routing statistics: below ₹100, below ₹10,000, and above. */
public final class AmountBand {

    private AmountBand() {
    }

    public static String of(long amountMinor) {
        if (amountMinor < 10_000L) {
            return "LOW";
        }
        if (amountMinor < 1_000_000L) {
            return "MID";
        }
        return "HIGH";
    }
}
