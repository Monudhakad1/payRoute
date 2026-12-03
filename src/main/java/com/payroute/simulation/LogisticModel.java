package com.payroute.simulation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.payroute.routing.DecisionContext;
import com.payroute.routing.SuccessPredictor;

import java.io.IOException;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

/**
 * The scorer's logistic regression, evaluated in-process from the JSON the Python trainer
 * exports. The simulator uses this (100k HTTP calls would measure the network, not the model);
 * production calls the same model over HTTP through {@code ScoringClient}.
 *
 * <p>Features: one-hot gateway, bank, method, amount band; sin/cos of the hour; recent success rate.
 */
public final class LogisticModel implements SuccessPredictor {

    private final Map<String, Double> weights;
    private final double intercept;

    LogisticModel(Map<String, Double> weights, double intercept) {
        this.weights = weights;
        this.intercept = intercept;
    }

    public static LogisticModel load(Path path) throws IOException {
        JsonNode root = new ObjectMapper().readTree(path.toFile());
        var w = new HashMap<String, Double>();
        var names = root.get("features");
        var values = root.get("weights");
        for (int i = 0; i < names.size(); i++) {
            w.put(names.get(i).asText(), values.get(i).asDouble());
        }
        return new LogisticModel(w, root.get("intercept").asDouble());
    }

    public double probability(String gateway, String bank, String method, String band, int hour, double recentRate) {
        double z = intercept
                + w("gateway=" + gateway) + w("bank=" + bank) + w("method=" + method) + w("amount_band=" + band)
                + w("hour_sin") * Math.sin(2 * Math.PI * hour / 24.0)
                + w("hour_cos") * Math.cos(2 * Math.PI * hour / 24.0)
                + w("recent_success_rate") * recentRate;
        return 1.0 / (1.0 + Math.exp(-z));
    }

    @Override
    public Map<String, Double> predict(java.util.List<com.payroute.routing.Candidate> candidates, DecisionContext ctx) {
        int hour = ctx.now().atZone(ZoneOffset.UTC).getHour();
        var out = new HashMap<String, Double>();
        for (var c : candidates) {
            out.put(c.gateway(), probability(c.gateway(), ctx.bank(), ctx.paymentMethod(), ctx.amountBand(), hour,
                    c.stats().smoothedRate()));
        }
        return out;
    }

    private double w(String feature) {
        return weights.getOrDefault(feature, 0.0);
    }
}
