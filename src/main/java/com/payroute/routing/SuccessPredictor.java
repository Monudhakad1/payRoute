package com.payroute.routing;

import java.util.List;
import java.util.Map;

/**
 * An optional model of success probability, asked once per decision for all candidates.
 * Returns an empty map on any failure or timeout, in which case routing proceeds as if there
 * were no model. The model never chooses; it only shapes a prior that sampling explores around.
 */
public interface SuccessPredictor {

    /** gateway → predicted success probability; may omit gateways it cannot score. */
    Map<String, Double> predict(List<Candidate> candidates, DecisionContext context);
}
