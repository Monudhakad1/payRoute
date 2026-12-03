"""Feature encoding shared by training and serving. The Java LogisticModel mirrors this exactly."""
import math

CATEGORICAL = ["gateway", "bank", "method", "amount_band"]


def features(item: dict) -> dict:
    """One scoring item -> {feature_name: value}. Unknown categories simply have no weight."""
    out = {f"{c}={item[c]}": 1.0 for c in CATEGORICAL}
    hour = int(item["hour_of_day"])
    out["hour_sin"] = math.sin(2 * math.pi * hour / 24.0)
    out["hour_cos"] = math.cos(2 * math.pi * hour / 24.0)
    out["recent_success_rate"] = float(item["recent_success_rate"])
    return out


def probability(model: dict, item: dict) -> float:
    weights = dict(zip(model["features"], model["weights"]))
    z = model["intercept"] + sum(weights.get(name, 0.0) * value for name, value in features(item).items())
    return 1.0 / (1.0 + math.exp(-z))
