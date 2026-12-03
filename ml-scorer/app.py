"""
Success-probability scorer for PayRoute routing.

POST /score  {"items": [{gateway, bank, method, amount_band, hour_of_day, recent_success_rate}, ...]}
          -> {"probabilities": [...], "model_version": "..."}

One call per routing decision, all candidates at once. The Java client gives this 50ms; anything
slower is ignored and routing proceeds without the model. Serving needs no scikit-learn: the
logistic regression is evaluated from model.json, exactly as the Java simulator does.
"""
import json
import os
from typing import List

from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, Field

from model_spec import probability

MODEL_PATH = os.environ.get("MODEL_PATH", os.path.join(os.path.dirname(__file__), "model.json"))


class Item(BaseModel):
    gateway: str
    bank: str
    method: str
    amount_band: str
    hour_of_day: int = Field(ge=0, le=23)
    recent_success_rate: float = Field(ge=0.0, le=1.0)


class ScoreRequest(BaseModel):
    items: List[Item] = Field(min_length=1, max_length=20)


class ScoreResponse(BaseModel):
    probabilities: List[float]
    model_version: str


def load_model(path: str = MODEL_PATH) -> dict:
    with open(path, encoding="utf-8") as fh:
        return json.load(fh)


app = FastAPI(title="PayRoute scorer")
_model = None


def model() -> dict:
    global _model
    if _model is None:
        try:
            _model = load_model()
        except FileNotFoundError as exc:
            raise HTTPException(status_code=503, detail="no model loaded") from exc
    return _model


@app.get("/health")
def health() -> dict:
    m = model()
    return {"status": "UP", "model_version": m["version"]}


@app.post("/score", response_model=ScoreResponse)
def score(request: ScoreRequest) -> ScoreResponse:
    m = model()
    return ScoreResponse(probabilities=[round(probability(m, item.model_dump()), 6) for item in request.items],
                         model_version=m["version"])
