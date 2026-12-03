package com.payroute.routing;

import java.util.List;

/**
 * Level 4: Thompson sampling whose prior comes from a success predictor. A prediction p with
 * strength n becomes Beta(1 + p·n, 1 + (1 − p)·n); observed outcomes still dominate as they
 * accumulate, and sampling still explores around the model's opinion. With no prediction (the
 * scorer is down, slow, or has no opinion) the prior is the uninformed Beta(1, 1): plain level 3.
 */
public class ModelPriorThompsonAlgorithm extends ThompsonSamplingAlgorithm {

    private final SuccessPredictor predictor;
    private final double priorStrength;

    public ModelPriorThompsonAlgorithm(double maxExplorationShare, SuccessPredictor predictor, double priorStrength) {
        super(maxExplorationShare);
        this.predictor = predictor;
        this.priorStrength = priorStrength;
    }

    @Override
    public String name() {
        return "model-thompson";
    }

    @Override
    protected double[][] priors(List<Candidate> candidates, DecisionContext context) {
        double[][] priors = super.priors(candidates, context);
        var predictions = predictor.predict(candidates, context);
        for (int i = 0; i < candidates.size(); i++) {
            Double p = predictions.get(candidates.get(i).gateway());
            if (p != null && p >= 0 && p <= 1) {
                priors[i] = new double[] {1.0 + p * priorStrength, 1.0 + (1.0 - p) * priorStrength};
            }
        }
        return priors;
    }
}
