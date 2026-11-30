package com.payroute.simulation;

import com.payroute.routing.RollingSuccessRateAlgorithm;
import com.payroute.routing.StaticWeightAlgorithm;
import com.payroute.routing.ThompsonSamplingAlgorithm;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Phases 6b and 9: the simulator is reproducible, and it ranks the algorithms. */
class SimulatorTest {

    private final Simulator simulator = Simulator.standard();

    @Test
    void simulatorReplaysIdenticalTrafficAcrossAlgorithms() {
        var traffic = TrafficProfile.generate(42, 20_000, 0.02);
        assertThat(TrafficProfile.generate(42, 20_000, 0.02)).isEqualTo(traffic);

        var a = simulator.run("static", StaticWeightAlgorithm::new, traffic, 43);
        var b = simulator.run("rolling", () -> new RollingSuccessRateAlgorithm(8), traffic, 43);
        assertThat(a.trafficFingerprint()).isEqualTo(b.trafficFingerprint());

        // Same algorithm, same seeds: bit-for-bit the same result.
        var again = simulator.run("rolling", () -> new RollingSuccessRateAlgorithm(8), traffic, 43);
        assertThat(again).isEqualTo(b);

        // Acceptance for P6b: level 1 has lower regret than level 0.
        assertThat(b.regret()).isLessThan(a.regret());
    }

    @Test
    void thompsonSamplingBeatsStaticRoutingOnSuccessRate() {
        var traffic = TrafficProfile.generate(7, 30_000, 0.02);
        var fixed = simulator.run("static", StaticWeightAlgorithm::new, traffic, 8);
        var thompson = simulator.run("thompson", () -> new ThompsonSamplingAlgorithm(0.15), traffic, 8);

        assertThat(thompson.successRate()).isGreaterThan(fixed.successRate());
        assertThat(thompson.regret()).isLessThan(fixed.regret());
        assertThat(thompson.secondsToShiftAfterOutage()).isNotNull();
    }

    @Test
    void hundredThousandPaymentsRunInSeconds() {
        var traffic = TrafficProfile.generate(1, 100_000, 0.02);
        long start = System.nanoTime();
        simulator.run("thompson", () -> new ThompsonSamplingAlgorithm(0.15), traffic, 2);
        assertThat((System.nanoTime() - start) / 1e9).isLessThan(20.0);
    }
}
