package com.payroute.routing;

import java.util.List;
import java.util.random.RandomGenerator;

/** Level 0: configured weights, ignoring all statistics. Also the fallback when Redis is down. */
public class StaticWeightAlgorithm implements RoutingAlgorithm {

    @Override
    public String name() {
        return "static";
    }

    @Override
    public String choose(List<Candidate> candidates, DecisionContext context, RandomGenerator random) {
        double[] weights = candidates.stream().mapToDouble(Candidate::staticWeight).toArray();
        return RoutingAlgorithm.weightedPick(candidates, weights, random);
    }
}
