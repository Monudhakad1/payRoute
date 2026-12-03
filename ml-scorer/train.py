"""
Train the success predictor: logistic regression, on purpose.

Why not something bigger: the decision it informs is a prior for Thompson sampling, which keeps
exploring regardless; a calibrated probability matters more than ranking power, and logistic
regression is calibrated by construction, explainable weight by weight, and evaluable in-process
from Java. Move beyond it only if calibration or recall on failures is shown to be the bottleneck.

Usage:
    python train.py --data training.csv --out model.json

The CSV comes from `SimulatorMain --export-training` (or an export of payment_attempts with the
same columns). Rows are in time order; the last 20% are held out, so evaluation is on the future.
"""
import argparse
import json
from datetime import datetime, timezone

import numpy as np
import pandas as pd
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import brier_score_loss, precision_score, recall_score, roc_auc_score

from model_spec import CATEGORICAL, features


def encode(frame: pd.DataFrame, names: list[str] | None = None):
    rows = [features(r) for r in frame.to_dict("records")]
    if names is None:
        names = sorted({k for row in rows for k in row})
    index = {n: i for i, n in enumerate(names)}
    x = np.zeros((len(rows), len(names)))
    for i, row in enumerate(rows):
        for k, v in row.items():
            if k in index:
                x[i, index[k]] = v
    return x, names


def calibration(y: np.ndarray, p: np.ndarray, bins: int = 10) -> list[dict]:
    edges = np.linspace(0, 1, bins + 1)
    table = []
    for lo, hi in zip(edges[:-1], edges[1:]):
        mask = (p >= lo) & (p < hi if hi < 1 else p <= hi)
        if mask.sum() == 0:
            continue
        table.append({"bin": f"{lo:.1f}-{hi:.1f}", "n": int(mask.sum()),
                      "predicted": round(float(p[mask].mean()), 4), "observed": round(float(y[mask].mean()), 4)})
    return table


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", required=True)
    parser.add_argument("--out", default="model.json")
    args = parser.parse_args()

    df = pd.read_csv(args.data)
    df = df.rename(columns={"payment_method": "method"})
    split = int(len(df) * 0.8)
    train, test = df.iloc[:split], df.iloc[split:]

    x_train, names = encode(train)
    x_test, _ = encode(test, names)
    y_train, y_test = train["success"].to_numpy(), test["success"].to_numpy()

    model = LogisticRegression(max_iter=2000, C=1.0)
    model.fit(x_train, y_train)
    p = model.predict_proba(x_test)[:, 1]
    predicted = (p >= 0.5).astype(int)

    report = {
        "rows_train": len(train),
        "rows_test": len(test),
        "base_rate_test": round(float(y_test.mean()), 4),
        # Success class, and the class that matters operationally: failures.
        "precision_success": round(float(precision_score(y_test, predicted, zero_division=0)), 4),
        "recall_success": round(float(recall_score(y_test, predicted, zero_division=0)), 4),
        "precision_failure": round(float(precision_score(1 - y_test, 1 - predicted, zero_division=0)), 4),
        "recall_failure": round(float(recall_score(1 - y_test, 1 - predicted, zero_division=0)), 4),
        "roc_auc": round(float(roc_auc_score(y_test, p)), 4),
        "brier": round(float(brier_score_loss(y_test, p)), 4),
        "calibration": calibration(y_test, p),
    }

    exported = {
        "version": datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ"),
        "kind": "logistic_regression",
        "features": names,
        "weights": [round(float(w), 6) for w in model.coef_[0]],
        "intercept": round(float(model.intercept_[0]), 6),
        "categorical": CATEGORICAL,
        "evaluation": report,
    }
    with open(args.out, "w", encoding="utf-8") as fh:
        json.dump(exported, fh, indent=2)

    print(f"Trained on {report['rows_train']:,} rows, evaluated on the next {report['rows_test']:,} (time-ordered).")
    for key in ["base_rate_test", "precision_success", "recall_success", "precision_failure", "recall_failure",
                "roc_auc", "brier"]:
        print(f"  {key:<18} {report[key]}")
    print("  calibration (predicted vs observed success rate per bin):")
    for row in report["calibration"]:
        print(f"    {row['bin']}  n={row['n']:>6}  predicted={row['predicted']:.3f}  observed={row['observed']:.3f}")
    print(f"Model written to {args.out}")


if __name__ == "__main__":
    main()
