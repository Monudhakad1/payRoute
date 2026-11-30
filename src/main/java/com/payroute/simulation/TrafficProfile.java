package com.payroute.simulation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * A pre-generated list of payments, replayed identically for every algorithm. Each payment also
 * carries its own uniform draw: an outcome is {@code luck < trueRate(chosen gateway)}, so two
 * algorithms that make the same choice get the same result (common random numbers). Differences
 * between algorithms are then due to their choices, not to luck.
 */
public record TrafficProfile(long seed, List<Payment> payments) {

    public record Payment(int index, String bank, String method, String band, double luck, boolean timesOut) {
    }

    public static TrafficProfile generate(long seed, int count, double timeoutRate) {
        var random = new Random(seed);
        var list = new ArrayList<Payment>(count);
        String[] methods = {"card", "card", "upi", "upi", "upi", "netbanking"};
        String[] bands = {"LOW", "LOW", "MID", "MID", "MID", "HIGH"};
        double[] bankWeights = {0.35, 0.30, 0.20, 0.15};
        for (int i = 0; i < count; i++) {
            double r = random.nextDouble();
            int bank = 0;
            while (bank < bankWeights.length - 1 && r > bankWeights[bank]) {
                r -= bankWeights[bank];
                bank++;
            }
            list.add(new Payment(i, Scenario.BANKS.get(bank), methods[random.nextInt(methods.length)],
                    bands[random.nextInt(bands.length)], random.nextDouble(), random.nextDouble() < timeoutRate));
        }
        return new TrafficProfile(seed, Collections.unmodifiableList(list));
    }

    /** Order-sensitive fingerprint, to prove two runs saw identical traffic. */
    public long fingerprint() {
        long h = 1125899906842597L;
        for (var p : payments) {
            h = 31 * h + p.bank().hashCode();
            h = 31 * h + p.method().hashCode();
            h = 31 * h + p.band().hashCode();
            h = 31 * h + Double.hashCode(p.luck());
            h = 31 * h + (p.timesOut() ? 1 : 0);
        }
        return h;
    }
}
