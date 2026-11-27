package com.payroute.routing;

import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Chooses one gateway from a non-empty candidate list. Implementations are pure Java with no
 * Spring or I/O, so the simulator judges exactly the code that runs in production.
 */
public interface RoutingAlgorithm {

    String name();

    String choose(List<Candidate> candidates, DecisionContext context, RandomGenerator random);

    /** Share of decisions that deliberately did not pick the current best estimate. */
    default double explorationShare() {
        return 0.0;
    }

    /** Weighted random choice; weights must be non-negative and not all zero. */
    static String weightedPick(List<Candidate> candidates, double[] weights, RandomGenerator random) {
        double total = 0;
        for (double w : weights) {
            total += w;
        }
        if (total <= 0) {
            return candidates.get(random.nextInt(candidates.size())).gateway();
        }
        double r = random.nextDouble() * total;
        for (int i = 0; i < weights.length; i++) {
            r -= weights[i];
            if (r < 0) {
                return candidates.get(i).gateway();
            }
        }
        return candidates.getLast().gateway();
    }
}
