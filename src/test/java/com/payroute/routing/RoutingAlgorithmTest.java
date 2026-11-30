package com.payroute.routing;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Phases 6a and 6c: algorithm behaviour under scripted gateway health. */
class RoutingAlgorithmTest {

    private static final List<String> THREE = List.of("gw_a", "gw_b", "gw_c");

    static Stream<RoutingAlgorithm> adaptive() {
        return Stream.of(new RollingSuccessRateAlgorithm(8), new ThompsonSamplingAlgorithm(0.15));
    }

    @ParameterizedTest
    @MethodSource("adaptive")
    void healthyGatewaysReceiveDistributedTraffic(RoutingAlgorithm algorithm) {
        var h = new RoutingHarness(algorithm, THREE);
        h.run(3000, g -> 0.95);
        assertThat(h.shareOfLast(3000).values()).allSatisfy(share -> assertThat(share).isGreaterThan(0.15));
    }

    @ParameterizedTest
    @MethodSource("adaptive")
    void degradedGatewayLosesTrafficWithinWindow(RoutingAlgorithm algorithm) {
        var h = new RoutingHarness(algorithm, THREE);
        h.run(1500, g -> 0.95);
        // Precondition only: gw_b is in rotation. Among equal gateways Thompson's shares drift.
        assertThat(h.shareOfLast(500).get("gw_b")).isGreaterThan(0.05);

        // gw_b degrades; within 300 decisions (5 simulated minutes) it must have lost its traffic.
        h.run(300, g -> g.equals("gw_b") ? 0.2 : 0.95);
        assertThat(h.shareOfLast(100).get("gw_b")).isLessThan(0.10);
    }

    @Test
    void recoveredGatewayRegainsTraffic() {
        var h = new RoutingHarness(new ThompsonSamplingAlgorithm(0.15), THREE);
        h.run(1000, g -> g.equals("gw_b") ? 0.1 : 0.95);
        assertThat(h.shareOfLast(200).get("gw_b")).isLessThan(0.05);

        // Recovery: exploration never stopped and old failures decay, so traffic comes back:
        // from under 5% to over 10% within ~40 simulated minutes (parity would be a third).
        h.run(2500, g -> 0.95);
        assertThat(h.shareOfLast(600).get("gw_b")).isGreaterThan(0.10);
    }

    @Test
    void explorationShareStaysWithinConfiguredBound() {
        // gw_worse is credibly worse (mean 0.68 vs 0.75, just past two standard errors), yet its
        // samples still beat gw_best about 1% of the time: exploration the bound must cap.
        var candidates = List.of(new Candidate("gw_best", 1, new SegmentStats(300, 100)),
                new Candidate("gw_worse", 1, new SegmentStats(272, 128)));
        var ctx = new DecisionContext("HDFC", "card", "MID", java.time.Instant.EPOCH);

        var unbounded = new ThompsonSamplingAlgorithm(1.0);
        var bounded = new ThompsonSamplingAlgorithm(0.002);
        var random = new java.util.Random(11);
        int worseUnbounded = 0;
        int worseBounded = 0;
        for (int i = 0; i < 40_000; i++) {
            worseUnbounded += unbounded.choose(candidates, ctx, random).equals("gw_worse") ? 1 : 0;
            worseBounded += bounded.choose(candidates, ctx, random).equals("gw_worse") ? 1 : 0;
        }
        assertThat(unbounded.explorationShare()).isGreaterThan(0.005);
        assertThat(bounded.explorationShare()).isLessThanOrEqualTo(0.002 + 1.0 / 1000);
        assertThat(bounded.recentExplorationShare()).isLessThanOrEqualTo(0.002 + 1.0 / 1000);
        assertThat(worseBounded).isLessThan(worseUnbounded / 2);
    }

    @Test
    void newGatewayIsNotGivenFullTrafficImmediately() {
        var h = new RoutingHarness(new ThompsonSamplingAlgorithm(0.15), List.of("gw_a", "gw_b"));
        h.run(1000, g -> 0.95);

        h.gateways = List.of("gw_a", "gw_b", "gw_new");
        h.run(200, g -> 0.95);
        double newShare = h.shareOfLast(200).get("gw_new");
        assertThat(newShare).isGreaterThan(0.0).isLessThan(0.40);
    }

    @Test
    void sparseSegmentFallsBackToParentSegment() {
        var leaf = Segment.leaf("gw_a", "HDFC", "card", "HIGH");
        var parent = new Segment("gw_a", "HDFC", "card", Segment.ANY);
        var root = new Segment("gw_a", Segment.ANY, Segment.ANY, Segment.ANY);

        var sparseLeaf = Map.of(leaf, new SegmentStats(0, 3), parent, new SegmentStats(45, 5),
                root, new SegmentStats(900, 100));
        assertThat(StatsResolver.resolve(leaf, sparseLeaf, 20)).isEqualTo(new SegmentStats(45, 5));

        var richLeaf = Map.of(leaf, new SegmentStats(30, 10), parent, new SegmentStats(45, 5));
        assertThat(StatsResolver.resolve(leaf, richLeaf, 20)).isEqualTo(new SegmentStats(30, 10));

        // Nothing anywhere: the empty root, which Thompson treats as Beta(1,1).
        assertThat(StatsResolver.resolve(leaf, Map.of(), 20)).isEqualTo(SegmentStats.EMPTY);
    }

    @Test
    void staticWeightsAreRespected() {
        var algorithm = new StaticWeightAlgorithm();
        var random = new java.util.Random(1);
        var ctx = new DecisionContext("X", "card", "LOW", java.time.Instant.EPOCH);
        var candidates = List.of(new Candidate("a", 3, SegmentStats.EMPTY), new Candidate("b", 1, SegmentStats.EMPTY),
                new Candidate("c", 0, SegmentStats.EMPTY));
        int a = 0;
        int c = 0;
        for (int i = 0; i < 4000; i++) {
            String g = algorithm.choose(candidates, ctx, random);
            a += g.equals("a") ? 1 : 0;
            c += g.equals("c") ? 1 : 0;
        }
        assertThat(a / 4000.0).isBetween(0.70, 0.80);
        assertThat(c).isZero();
    }

    @Test
    void betaSamplerHasTheRightMean() {
        var random = new java.util.Random(3);
        double sum = 0;
        for (int i = 0; i < 20000; i++) {
            sum += BetaSampler.sample(2, 8, random);
        }
        assertThat(sum / 20000).isBetween(0.19, 0.21);
    }

    @Test
    void decayHalvesWeightAfterTauLn2() {
        assertThat(Decay.factor((long) (300_000 * Math.log(2)), java.time.Duration.ofMinutes(5)))
                .isBetween(0.499, 0.501);
    }
}
