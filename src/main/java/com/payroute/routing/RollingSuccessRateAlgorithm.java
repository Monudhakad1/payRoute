package com.payroute.routing;

import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Level 1: traffic proportional to weight × (decayed success rate)^k. A sharp exponent moves
 * traffic off a degraded gateway quickly while still splitting it among healthy ones. There is
 * no deliberate exploration, so a gateway that fell far enough recovers only as its bad history
 * decays.
 */
public class RollingSuccessRateAlgorithm implements RoutingAlgorithm {

    private final double exponent;

    public RollingSuccessRateAlgorithm(double exponent) {
        this.exponent = exponent;
    }

    @Override
    public String name() {
        return "rolling";
    }

    @Override
    public String choose(List<Candidate> candidates, DecisionContext context, RandomGenerator random) {
        double[] weights = new double[candidates.size()];
        for (int i = 0; i < weights.length; i++) {
            var c = candidates.get(i);
            weights[i] = c.staticWeight() * Math.pow(c.stats().smoothedRate(), exponent);
        }
        return RoutingAlgorithm.weightedPick(candidates, weights, random);
    }
}
