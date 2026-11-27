package com.payroute.routing;

/** Time-decayed success and failure counts. Doubles are fine here: these are weights, not money. */
public record SegmentStats(double successes, double failures) {

    public static final SegmentStats EMPTY = new SegmentStats(0, 0);

    public double samples() {
        return successes + failures;
    }

    /** Laplace-smoothed success rate: 0.5 with no data, never exactly 0 or 1. */
    public double smoothedRate() {
        return (successes + 1) / (samples() + 2);
    }
}
