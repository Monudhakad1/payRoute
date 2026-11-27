package com.payroute.routing;

import com.payroute.gateway.GatewayDirectory;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Picks a gateway. The decision path makes no database query and exactly one blocking call: a
 * pipelined Redis read. If that read fails, the decision falls back to static weights and the
 * payment keeps flowing.
 */
@Service
public class RoutingEngine {

    private static final Logger log = LoggerFactory.getLogger(RoutingEngine.class);
    private static final StaticWeightAlgorithm FALLBACK = new StaticWeightAlgorithm();

    private final GatewayDirectory gateways;
    private final StatsStore stats;
    private final RoutingAlgorithm algorithm;
    private final RoutingProperties properties;
    private final Clock clock;
    private final Timer decisionTimer;
    private final Counter fallbacks;

    public RoutingEngine(GatewayDirectory gateways, StatsStore stats, RoutingAlgorithm algorithm,
                  RoutingProperties properties, Clock clock, MeterRegistry meters) {
        this.gateways = gateways;
        this.stats = stats;
        this.algorithm = algorithm;
        this.properties = properties;
        this.clock = clock;
        this.decisionTimer = Timer.builder("payroute.routing.decision")
                .description("Time to choose a gateway")
                .publishPercentiles(0.5, 0.99)
                .register(meters);
        this.fallbacks = Counter.builder("payroute.routing.fallback")
                .description("Decisions made with static weights because statistics were unavailable")
                .register(meters);
        Gauge.builder("payroute.routing.exploration.share", algorithm, RoutingAlgorithm::explorationShare)
                .register(meters);
    }

    public Optional<RoutingDecision> choose(RoutingRequest request) {
        long start = System.nanoTime();
        try {
            var context = new DecisionContext(request.bank(), request.paymentMethod(), request.amountBand(),
                    clock.instant());
            List<String> names = gateways.names().stream()
                    .filter(g -> !request.excluded().contains(g))
                    .filter(gateways::isRoutable)
                    .toList();
            if (names.isEmpty()) {
                return Optional.empty();
            }

            var leaves = names.stream().map(g -> Segment.leaf(g, context)).toList();
            Map<Segment, SegmentStats> fetched;
            RoutingAlgorithm chosenAlgorithm = algorithm;
            boolean fellBack = false;
            try {
                fetched = stats.fetch(leaves.stream().flatMap(l -> l.lineage().stream()).toList());
            } catch (RuntimeException e) {
                log.warn("Routing statistics unavailable, using static weights: {}", e.getMessage());
                fallbacks.increment();
                fetched = Map.of();
                chosenAlgorithm = FALLBACK;
                fellBack = true;
            }

            var candidates = new ArrayList<Candidate>(names.size());
            for (int i = 0; i < names.size(); i++) {
                var resolved = StatsResolver.resolve(leaves.get(i), fetched, properties.minSegmentSamples());
                candidates.add(new Candidate(names.get(i), gateways.staticWeight(names.get(i)), resolved));
            }
            String gateway = chosenAlgorithm.choose(candidates, context, ThreadLocalRandom.current());
            return Optional.of(new RoutingDecision(gateway, chosenAlgorithm.name(), fellBack));
        } finally {
            decisionTimer.record(System.nanoTime() - start, java.util.concurrent.TimeUnit.NANOSECONDS);
        }
    }

    public String algorithmName() {
        return algorithm.name();
    }

    public double explorationShare() {
        return algorithm.explorationShare();
    }
}
