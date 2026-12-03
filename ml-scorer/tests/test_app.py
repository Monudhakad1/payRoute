import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(__file__)))

from fastapi.testclient import TestClient  # noqa: E402

import app as scorer  # noqa: E402

MODEL = {
    "version": "test",
    "features": ["gateway=gw_a", "gateway=gw_b", "recent_success_rate"],
    "weights": [1.0, -1.0, 2.0],
    "intercept": 0.0,
}


def client():
    scorer._model = MODEL
    return TestClient(scorer.app)


def item(gateway, rate=0.5):
    return {"gateway": gateway, "bank": "HDFC", "method": "card", "amount_band": "MID", "hour_of_day": 3,
            "recent_success_rate": rate}


def test_scores_every_candidate_in_one_call():
    response = client().post("/score", json={"items": [item("gw_a"), item("gw_b")]})
    assert response.status_code == 200
    body = response.json()
    assert len(body["probabilities"]) == 2
    assert body["probabilities"][0] > body["probabilities"][1]
    assert all(0.0 <= p <= 1.0 for p in body["probabilities"])


def test_unknown_category_has_no_weight():
    body = client().post("/score", json={"items": [item("gw_new", 0.0)]}).json()
    assert body["probabilities"] == [0.5]


def test_rejects_out_of_range_inputs():
    bad = item("gw_a")
    bad["hour_of_day"] = 24
    assert client().post("/score", json={"items": [bad]}).status_code == 422
    assert client().post("/score", json={"items": []}).status_code == 422
