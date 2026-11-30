package com.payroute.simulation;

import com.payroute.routing.Candidate;
import com.payroute.routing.DecisionContext;
import com.payroute.routing.InMemoryStatsStore;
import com.payroute.routing.RoutingAlgorithm;
import com.payroute.routing.Segment;
import com.payroute.routing.StatsResolver;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.function.Supplier;

/**
 * Offline judge for routing algorithms. No Spring, no database: the production algorithm
 * classes run against in-memory statistics with the same decay, on simulated time (one
 * payment per second).
 *
 * <p>Timed-out payments deliver their reward late (after {@code rewardDelay}), as in production
 * where the resolver learns the outcome only later.
 */
public final class Simulator {

    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final int SHARE_WINDOW = 200;
    private static final int BUCKETS = 100;

    private final Scenario scenario;
    private final Duration decayTau;
    private final double minSegmentSamples;
    private final Duration rewardDelay;

    public Simulator(Scenario scenario, Duration decayTau, double minSegmentSamples, Duration rewardDelay) {
        this.scenario = scenario;
        this.decayTau = decayTau;
        this.minSegmentSamples = minSegmentSamples;
        this.rewardDelay = rewardDelay;
    }

    public static Simulator standard() {
        return new Simulator(Scenario.standard(), Duration.ofMinutes(5), 20, Duration.ofSeconds(60));
    }

    private record PendingReward(long dueAtSecond, Segment segment, boolean success) {
    }

    /** Observes each decision; used to export training data. */
    public interface Observer {
        void observe(TrafficProfile.Payment payment, String gateway, double progress, double recentRate,
                     boolean success);
    }

    public SimulationResult run(String name, Supplier<RoutingAlgorithm> factory, TrafficProfile traffic,
                                long decisionSeed) {
        return run(name, factory, traffic, decisionSeed, null);
    }

    public SimulationResult run(String name, Supplier<RoutingAlgorithm> factory, TrafficProfile traffic,
                                long decisionSeed, Observer observer) {
        var algorithm = factory.get();
        var clock = new SimulationClock(START);
        var store = new InMemoryStatsStore(clock, decayTau);
        var random = new Random(decisionSeed);
        var pending = new PriorityQueue<PendingReward>((x, y) -> Long.compare(x.dueAtSecond(), y.dueAtSecond()));

        int n = traffic.payments().size();
        int successes = 0;
        int suboptimal = 0;
        double regret = 0;
        var recent = new ArrayDeque<String>(SHARE_WINDOW);
        int bucketSize = Math.max(1, n / BUCKETS);
        var buckets = new ArrayList<SimulationResult.Bucket>();
        int bSucc = 0;
        int[] bShare = new int[3];
        int outageStartIdx = (int) (scenario.outageStart() * n);
        int outageEndIdx = (int) (scenario.outageEnd() * n);
        Double shiftSeconds = null;
        Double restoreSeconds = null;

        for (var payment : traffic.payments()) {
            int i = payment.index();
            clock.set(START.plusSeconds(i));
            while (!pending.isEmpty() && pending.peek().dueAtSecond() <= i) {
                var r = pending.poll();
                store.record(r.segment(), r.success(), clock.instant());
            }
            double progress = (double) i / n;
            var ctx = new DecisionContext(payment.bank(), payment.method(), payment.band(), clock.instant());
            var leaves = Scenario.GATEWAYS.stream().map(g -> Segment.leaf(g, ctx)).toList();
            var stats = store.fetch(leaves.stream().flatMap(l -> l.lineage().stream()).toList());
            List<Candidate> candidates = leaves.stream()
                    .map(l -> new Candidate(l.gateway(), 1, StatsResolver.resolve(l, stats, minSegmentSamples)))
                    .toList();
            String chosen = algorithm.choose(candidates, ctx, random);

            double rate = scenario.trueRate(chosen, payment.bank(), progress);
            double best = Scenario.GATEWAYS.stream()
                    .mapToDouble(g -> scenario.trueRate(g, payment.bank(), progress)).max().orElseThrow();
            regret += best - rate;
            if (best - rate > 0.05) {
                suboptimal++;
            }
            boolean success = payment.luck() < rate;
            if (success) {
                successes++;
                bSucc++;
            }
            if (observer != null) {
                var own = candidates.stream().filter(c -> c.gateway().equals(chosen)).findFirst().orElseThrow();
                observer.observe(payment, chosen, progress, own.stats().smoothedRate(), success);
            }
            var leaf = Segment.leaf(chosen, ctx);
            if (payment.timesOut()) {
                pending.add(new PendingReward(i + rewardDelay.toSeconds(), leaf, success));
            } else {
                store.record(leaf, success, clock.instant());
            }

            if (recent.size() == SHARE_WINDOW) {
                recent.pollFirst();
            }
            recent.addLast(chosen);
            bShare[Scenario.GATEWAYS.indexOf(chosen)]++;
            double shareA = recent.stream().filter("gw_a"::equals).count() / (double) recent.size();
            if (shiftSeconds == null && i >= outageStartIdx && i < outageEndIdx && shareA < 0.10) {
                shiftSeconds = (double) (i - outageStartIdx);
            }
            if (restoreSeconds == null && i >= outageEndIdx && shareA > 0.20) {
                restoreSeconds = (double) (i - outageEndIdx);
            }
            if ((i + 1) % bucketSize == 0) {
                buckets.add(new SimulationResult.Bucket(buckets.size(), (double) bSucc / bucketSize,
                        (double) bShare[0] / bucketSize, (double) bShare[1] / bucketSize,
                        (double) bShare[2] / bucketSize));
                bSucc = 0;
                bShare = new int[3];
            }
        }
        return new SimulationResult(name, n, traffic.fingerprint(), (double) successes / n, regret, shiftSeconds,
                restoreSeconds, algorithm.explorationShare(), (double) suboptimal / n, buckets);
    }
}
