import pytest
from fastapi.testclient import TestClient

from ml.model import ConditionalLogit
from ml.service import Loaded, ModelSource, create_app
from ml.train import races_from_rows
from ml.tests.synthetic import rows

TOKEN = "t" * 24
AUTH = {"Authorization": f"Bearer {TOKEN}"}


@pytest.fixture(scope="module")
def model():
    return ConditionalLogit().fit(races_from_rows(rows(300, hidden=0.5)))


def client(loaded):
    return TestClient(create_app(ModelSource(lambda: loaded), TOKEN))


def body(n=4, schema="arion-features-v1"):
    return {
        "race": "r1",
        "schema": schema,
        "runners": [
            {"id": f"u{i}", "features": {"speed_recent": i - 1.5, "market_prob": 0.25, "rules_prob": 0.25}}
            for i in range(n)
        ],
    }


def test_scores_sum_to_one_and_carry_the_model_status(model):
    response = client(Loaded("v1", "shadow", model)).post("/score", json=body(), headers=AUTH)
    assert response.status_code == 200
    data = response.json()
    assert data["status"] == "shadow" and data["version"] == "v1"
    assert set(data["probs"]) == {"u0", "u1", "u2", "u3"}
    assert sum(data["probs"].values()) == pytest.approx(1.0, abs=1e-5)
    assert data["probs"]["u3"] > data["probs"]["u0"]  # faster runner rated higher


def test_rejects_missing_or_wrong_token(model):
    c = client(Loaded("v1", "active", model))
    assert c.post("/score", json=body()).status_code == 401
    assert c.post("/score", json=body(), headers={"Authorization": "Bearer nope"}).status_code == 401


def test_rejects_other_schemas_and_duplicate_runners(model):
    c = client(Loaded("v1", "active", model))
    assert c.post("/score", json=body(schema="v0"), headers=AUTH).status_code == 422
    dup = body()
    dup["runners"][1]["id"] = "u0"
    assert c.post("/score", json=dup, headers=AUTH).status_code == 422


def test_without_a_model_it_says_so():
    c = client(None)
    assert c.post("/score", json=body(), headers=AUTH).status_code == 503
    assert c.get("/health").json()["model"] is None


def test_a_failed_reload_keeps_the_last_model(model):
    calls = {"n": 0}

    def load():
        calls["n"] += 1
        if calls["n"] > 1:
            raise RuntimeError("db down")
        return Loaded("v1", "active", model)

    source = ModelSource(load, ttl=0)
    assert source.get().version == "v1"
    assert source.get().version == "v1"
