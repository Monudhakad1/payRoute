package com.payroute.routing;

import java.util.List;
import java.util.concurrent.atomic.LongAdder;
import java.util.random.RandomGenerator;

/**
 * Level 3: Thompson sampling over a Beta posterior per (resolved) segment. Each decision draws
 * one sample per candidate from Beta(prior + successes, prior + failures) and picks the highest.
 *
 * <p>Exploration is choosing a gateway that is credibly worse: its posterior mean is below the
 * best by more than two posterior standard errors (and at least a small absolute tolerance).
 * Choosing among statistically indistinguishable gateways is not exploration, so healthy
 * gateways share traffic instead of being pinned to whichever leads by noise. The exploration
 * share over a moving window (an exponential average over about
 * {@value #WINDOW} decisions) is bounded: at the maximum, the decision exploits instead. A
 * moving window refills, so a burst of exploration during one outage does not leave the
 * algorithm unable to notice the next recovery.
 * Counters are LongAdders, not synchronized, so virtual threads never pin.
 */
public class ThompsonSamplingAlgorithm implements RoutingAlgorithm {

    /** Posterior means closer than this are treated as equally good. */
    public static final double DEFAULT_TOLERANCE = 0.02;

    private final double maxExplorationShare;
    private final double tolerance;
    static final int WINDOW = 1000;

    private final LongAdder decisions = new LongAdder();
    private final LongAdder explorations = new LongAdder();
    /** Exponential moving average of the explore indicator, as double bits; updated by CAS. */
    private final java.util.concurrent.atomic.AtomicLong recentShareBits = new java.util.concurrent.atomic.AtomicLong();

    public ThompsonSamplingAlgorithm(double maxExplorationShare) {
        this(maxExplorationShare, DEFAULT_TOLERANCE);
    }

    public ThompsonSamplingAlgorithm(double maxExplorationShare, double tolerance) {
        this.maxExplorationShare = maxExplorationShare;
        this.tolerance = tolerance;
    }

    @Override
    public String name() {
        return "thompson";
    }

    /** Prior pseudo-counts {alpha, beta} per candidate. Overridden to inject a model's prediction. */
    protected double[][] priors(List<Candidate> candidates, DecisionContext context) {
        double[][] p = new double[candidates.size()][];
        java.util.Arrays.setAll(p, i -> new double[] {1.0, 1.0});
        return p;
    }

    @Override
    public String choose(List<Candidate> candidates, DecisionContext context, RandomGenerator random) {
        int best = -1;
        int sampled = -1;
        double bestMean = -1;
        double bestSample = -1;
        double[] means = new double[candidates.size()];
        double[] variances = new double[candidates.size()];
        double[][] priors = priors(candidates, context);
        for (int i = 0; i < candidates.size(); i++) {
            var c = candidates.get(i);
            double[] p = priors[i];
            double a = p[0] + c.stats().successes();
            double b = p[1] + c.stats().failures();
            double mean = a / (a + b);
            means[i] = mean;
            variances[i] = a * b / ((a + b) * (a + b) * (a + b + 1));
            double draw = BetaSampler.sample(a, b, random);
            if (mean > bestMean) {
                bestMean = mean;
                best = i;
            }
            if (draw > bestSample) {
                bestSample = draw;
                sampled = i;
            }
        }
        double margin = Math.max(tolerance, 2 * Math.sqrt(variances[best] + variances[sampled]));
        boolean explore = means[sampled] < bestMean - margin;
        if (explore && recentExplorationShare() >= maxExplorationShare) {
            explore = false;
            sampled = best;
        }
        if (explore) {
            explorations.increment();
        }
        decisions.increment();
        updateRecent(explore ? 1.0 : 0.0);
        return candidates.get(sampled).gateway();
    }

    /**
     * Exploration share over roughly the last {@value #WINDOW} decisions: what the bound gates on.
     * Bias-corrected, because the average starts at zero and would otherwise under-report (and so
     * under-enforce) for the first thousand or so decisions.
     */
    public double recentExplorationShare() {
        long n = decisions.sum();
        if (n == 0) {
            return 0.0;
        }
        double correction = 1.0 - Math.pow(1.0 - 1.0 / WINDOW, n);
        return Double.longBitsToDouble(recentShareBits.get()) / correction;
    }

    private void updateRecent(double indicator) {
        recentShareBits.updateAndGet(bits -> {
            double ema = Double.longBitsToDouble(bits);
            return Double.doubleToLongBits(ema + (indicator - ema) / WINDOW);
        });
    }

    /** Long-run share of decisions that explored, for metrics and reports. */
    @Override
    public double explorationShare() {
        long n = decisions.sum();
        return n == 0 ? 0.0 : (double) explorations.sum() / n;
    }
}
