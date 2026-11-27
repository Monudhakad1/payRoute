package com.payroute.routing;

import com.payroute.support.MutableClock;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.ToDoubleFunction;

/**
 * Closed loop for routing tests: decide, observe a success drawn from a hidden true rate, record,
 * advance the clock one second. Seeded, so every run is identical.
 */
final class RoutingHarness {

    final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
    final InMemoryStatsStore store = new InMemoryStatsStore(clock, Duration.ofMinutes(5));
    final Random random = new Random(7);
    final List<String> choices = new ArrayList<>();
    final RoutingAlgorithm algorithm;
    List<String> gateways;

    RoutingHarness(RoutingAlgorithm algorithm, List<String> gateways) {
        this.algorithm = algorithm;
        this.gateways = gateways;
    }

    /** Runs n decisions; the true rate may change with the gateway name. */
    void run(int n, ToDoubleFunction<String> trueRate) {
        var ctx = new DecisionContext("HDFC", "card", "MID", clock.instant());
        for (int i = 0; i < n; i++) {
            var leaves = gateways.stream().map(g -> Segment.leaf(g, ctx)).toList();
            var stats = store.fetch(leaves.stream().flatMap(l -> l.lineage().stream()).toList());
            var candidates = leaves.stream()
                    .map(l -> new Candidate(l.gateway(), 1, StatsResolver.resolve(l, stats, 20)))
                    .toList();
            String chosen = algorithm.choose(candidates, ctx, random);
            choices.add(chosen);
            boolean success = random.nextDouble() < trueRate.applyAsDouble(chosen);
            store.record(Segment.leaf(chosen, ctx), success, clock.instant());
            clock.advance(Duration.ofSeconds(1));
        }
    }

    /** Share of each gateway among the last {@code window} decisions. */
    Map<String, Double> shareOfLast(int window) {
        var tail = choices.subList(Math.max(0, choices.size() - window), choices.size());
        var shares = new LinkedHashMap<String, Double>();
        for (var g : gateways) {
            shares.put(g, tail.stream().filter(g::equals).count() / (double) tail.size());
        }
        return shares;
    }
}
