package com.payroute.simulation;

import java.util.List;

/**
 * The hidden truth the algorithms must discover. Each gateway has a base success rate; scripted
 * events change it over the run. Times are fractions of the run so the scenario scales with the
 * payment count, and {@code shift} moves every event, so a model can be trained on one schedule
 * and evaluated on another.
 *
 * <ul>
 *   <li>Sudden outage: gw_a drops to 5% between 20% and 30% of the run, then recovers at once.</li>
 *   <li>Gradual degradation: gw_b slides from 92% to 50% between 40% and 55%, holds, recovers at 60%.</li>
 *   <li>Bank-specific failure: gw_c fails for SBI only (10%) between 70% and 85%.</li>
 * </ul>
 */
public record Scenario(double shift) {

    public static final List<String> GATEWAYS = List.of("gw_a", "gw_b", "gw_c");
    public static final List<String> BANKS = List.of("HDFC", "ICICI", "SBI", "AXIS");

    public static Scenario standard() {
        return new Scenario(0.0);
    }

    public double outageStart() {
        return wrap(0.20);
    }

    public double outageEnd() {
        return wrap(0.30);
    }

    /** True success probability of a gateway for a bank at a point in the run (0..1). */
    public double trueRate(String gateway, String bank, double progress) {
        double base = switch (gateway) {
            case "gw_a" -> 0.94;
            case "gw_b" -> 0.92;
            case "gw_c" -> 0.90;
            default -> 0.85;
        };
        double p = unshift(progress);
        if (gateway.equals("gw_a") && p >= 0.20 && p < 0.30) {
            return 0.05;
        }
        if (gateway.equals("gw_b") && p >= 0.40 && p < 0.60) {
            double slide = Math.min(1.0, (p - 0.40) / 0.15);
            return base - slide * (base - 0.50);
        }
        if (gateway.equals("gw_c") && bank.equals("SBI") && p >= 0.70 && p < 0.85) {
            return 0.10;
        }
        return base;
    }

    private double unshift(double progress) {
        double p = progress - shift;
        return p - Math.floor(p);
    }

    private double wrap(double p) {
        double v = p + shift;
        return v - Math.floor(v);
    }
}
