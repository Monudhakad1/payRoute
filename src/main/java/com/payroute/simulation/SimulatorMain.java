package com.payroute.simulation;

import com.payroute.routing.ModelPriorThompsonAlgorithm;
import com.payroute.routing.RollingSuccessRateAlgorithm;
import com.payroute.routing.RoutingAlgorithm;
import com.payroute.routing.StaticWeightAlgorithm;
import com.payroute.routing.ThompsonSamplingAlgorithm;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Command line:
 * <pre>
 *   java -cp target/classes com.payroute.simulation.SimulatorMain \
 *        --payments=100000 --seed=42 --algorithms=static,rolling,thompson \
 *        --csv=target/simulation.csv [--model=ml-scorer/model.json] [--export-training=train.csv --shift=0.35]
 * </pre>
 * Prints a comparison table. Every number it prints is from simulation, with its sample size.
 */
public final class SimulatorMain {

    private SimulatorMain() {
    }

    public static void main(String[] args) throws IOException {
        Map<String, String> opts = new HashMap<>();
        for (String a : args) {
            int eq = a.indexOf('=');
            opts.put(a.substring(2, eq < 0 ? a.length() : eq), eq < 0 ? "true" : a.substring(eq + 1));
        }
        int payments = Integer.parseInt(opts.getOrDefault("payments", "100000"));
        long seed = Long.parseLong(opts.getOrDefault("seed", "42"));
        double shift = Double.parseDouble(opts.getOrDefault("shift", "0"));
        var simulator = new Simulator(new Scenario(shift), java.time.Duration.ofMinutes(5), 20,
                java.time.Duration.ofSeconds(60));
        var traffic = TrafficProfile.generate(seed, payments, 0.02);

        if (opts.containsKey("export-training")) {
            exportTraining(simulator, traffic, seed, Path.of(opts.get("export-training")));
            return;
        }

        LogisticModel model = opts.containsKey("model") ? LogisticModel.load(Path.of(opts.get("model"))) : null;
        var results = new ArrayList<SimulationResult>();
        long t0 = System.nanoTime();
        for (String name : opts.getOrDefault("algorithms", "static,rolling,thompson").split(",")) {
            results.add(simulator.run(name, factory(name.trim(), model), traffic, seed + 1));
        }
        double seconds = (System.nanoTime() - t0) / 1e9;

        printTable(results, payments, seed, shift, seconds);
        if (opts.containsKey("csv")) {
            writeCsv(results, Path.of(opts.get("csv")));
            System.out.println("CSV written to " + opts.get("csv"));
        }
    }

    static Supplier<RoutingAlgorithm> factory(String name, LogisticModel model) {
        return switch (name) {
            case "static" -> StaticWeightAlgorithm::new;
            case "rolling" -> () -> new RollingSuccessRateAlgorithm(8);
            case "thompson" -> () -> new ThompsonSamplingAlgorithm(0.15);
            case "model-thompson" -> {
                if (model == null) {
                    throw new IllegalArgumentException("model-thompson needs --model=path/to/model.json");
                }
                yield () -> new ModelPriorThompsonAlgorithm(0.15, model, 20);
            }
            default -> throw new IllegalArgumentException("unknown algorithm " + name);
        };
    }

    static void printTable(List<SimulationResult> results, int payments, long seed, double shift, double seconds) {
        System.out.printf(Locale.ROOT, "%nSimulation: %,d synthetic payments, seed %d, schedule shift %.2f, %.1fs%n",
                payments, seed, shift, seconds);
        System.out.println("Source: offline simulator (synthetic traffic), not production.");
        System.out.printf(Locale.ROOT, "%-16s %9s %13s %12s %14s %12s %12s%n", "algorithm", "success",
                "regret/1000", "shift (s)", "restore (s)", "exploration", "suboptimal");
        for (var r : results) {
            System.out.printf(Locale.ROOT, "%-16s %8.2f%% %13.2f %12s %14s %11.2f%% %11.2f%%%n", r.algorithm(),
                    100 * r.successRate(), r.regretPerThousand(), fmt(r.secondsToShiftAfterOutage()),
                    fmt(r.secondsToRestoreAfterRecovery()), 100 * r.explorationShare(), 100 * r.suboptimalShare());
        }
        System.out.printf(Locale.ROOT, "Traffic fingerprint (identical for all rows): %d%n",
                results.getFirst().trafficFingerprint());
    }

    private static String fmt(Double v) {
        return v == null ? "never" : String.format(Locale.ROOT, "%.0f", v);
    }

    static void writeCsv(List<SimulationResult> results, Path path) throws IOException {
        if (path.getParent() != null) {
            Files.createDirectories(path.getParent());
        }
        try (var out = new PrintWriter(Files.newBufferedWriter(path))) {
            out.println("algorithm,bucket,success_rate,share_gw_a,share_gw_b,share_gw_c");
            for (var r : results) {
                for (var b : r.buckets()) {
                    out.printf(Locale.ROOT, "%s,%d,%.4f,%.4f,%.4f,%.4f%n", r.algorithm(), b.index(), b.successRate(),
                            b.shareA(), b.shareB(), b.shareC());
                }
            }
        }
    }

    /**
     * Training rows from a Thompson-sampling run: the features the scorer uses and the observed
     * outcome. Run with a different seed and --shift than the evaluation, so the model cannot
     * memorise the evaluation schedule.
     */
    static void exportTraining(Simulator simulator, TrafficProfile traffic, long seed, Path path) throws IOException {
        if (path.getParent() != null) {
            Files.createDirectories(path.getParent());
        }
        try (var out = new PrintWriter(Files.newBufferedWriter(path))) {
            out.println("gateway,bank,method,amount_band,hour_of_day,recent_success_rate,success");
            simulator.run("thompson", () -> new ThompsonSamplingAlgorithm(0.15), traffic, seed + 1,
                    (p, gw, progress, recentRate, success) -> out.printf(Locale.ROOT, "%s,%s,%s,%s,%d,%.4f,%d%n",
                            gw, p.bank(), p.method(), p.band(), (p.index() / 3600) % 24, recentRate,
                            success ? 1 : 0));
        }
        System.out.println("Training data written to " + path + " (" + traffic.payments().size() + " rows)");
    }
}
