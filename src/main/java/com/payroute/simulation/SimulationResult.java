package com.payroute.simulation;

import java.util.List;

/** What one algorithm achieved on one traffic profile. */
public record SimulationResult(
        String algorithm,
        int payments,
        long trafficFingerprint,
        double successRate,
        double regret,
        Double secondsToShiftAfterOutage,
        Double secondsToRestoreAfterRecovery,
        double explorationShare,
        double suboptimalShare,
        List<Bucket> buckets) {

    /** Per-bucket time series for the CSV. */
    public record Bucket(int index, double successRate, double shareA, double shareB, double shareC) {
    }

    public double regretPerThousand() {
        return 1000.0 * regret / payments;
    }
}
