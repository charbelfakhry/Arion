import math

import numpy as np
import pytest

from ml.features import COLUMNS, race_matrix
from ml.model import ConditionalLogit
from ml.train import races_from_rows, train
from ml.tests.synthetic import rows


def test_matrix_imputes_missing_values_and_flags_missing_market():
    x = race_matrix(
        [
            {"speed_recent": 9.0, "market_prob": 0.5, "rules_prob": 0.4, "settle_lengths": 0},
            {"speed_recent": None, "market_prob": None, "rules_prob": None, "settle_lengths": 4},
        ]
    )
    assert x.shape == (2, len(COLUMNS))
    assert x[0, COLUMNS.index("speed_recent")] == 3.0  # clipped z-score
    assert x[1, COLUMNS.index("speed_recent")] == 0.0  # missing is the field mean
    assert x[1, COLUMNS.index("log_market")] == pytest.approx(math.log(0.5))  # uniform share
    assert list(x[:, COLUMNS.index("market_missing")]) == [0.0, 1.0]
    assert list(x[:, COLUMNS.index("settle_z")]) == [-1.0, 1.0]


def test_dead_heats_split_the_win_and_winnerless_races_are_dropped():
    data = [
        {"race_id": "a", "won": True, "market_prob": 0.5, "features": {"market_prob": 0.5}},
        {"race_id": "a", "won": True, "market_prob": 0.3, "features": {"market_prob": 0.3}},
        {"race_id": "a", "won": False, "market_prob": 0.2, "features": {"market_prob": 0.2}},
        {"race_id": "b", "won": False, "market_prob": 0.5, "features": {"market_prob": 0.5}},
        {"race_id": "b", "won": False, "market_prob": 0.5, "features": {"market_prob": 0.5}},
    ]
    races = races_from_rows(data)
    assert len(races) == 1
    assert list(races[0].won) == [0.5, 0.5, 0.0]


def test_model_finds_what_the_market_misses_and_is_promoted():
    races = races_from_rows(rows(3000, hidden=0.6))
    model, metrics, status = train(races, min_races=2000)
    beta = dict(zip(COLUMNS, model.beta))
    assert beta["speed_recent"] == pytest.approx(0.6, abs=0.15)
    assert beta["log_market"] == pytest.approx(1.0, abs=0.15)
    assert abs(beta["consistency"]) < 0.1
    assert metrics["holdout"]["log_loss"] < metrics["holdout"]["market_log_loss"]
    assert status == "active"


def test_a_model_with_nothing_to_add_stays_in_shadow():
    races = races_from_rows(rows(2500, hidden=0.0, seed=11))
    _, metrics, status = train(races, min_races=2000)
    assert status == "shadow"
    assert not metrics["beats_market"]


def test_too_little_history_stays_in_shadow():
    races = races_from_rows(rows(600, hidden=0.8))
    _, metrics, status = train(races, min_races=2000)
    assert metrics["beats_market"]
    assert status == "shadow"


def test_predictions_are_a_distribution_and_survive_serialisation():
    races = races_from_rows(rows(300, hidden=0.5))
    model = ConditionalLogit().fit(races)
    p = model.predict(races[0].x)
    assert p.sum() == pytest.approx(1.0)
    assert (p > 0).all()
    again = ConditionalLogit.from_json(model.to_json())
    assert np.allclose(again.predict(races[0].x), p)
    with pytest.raises(ValueError):
        ConditionalLogit.from_json({**model.to_json(), "schema": "other"})
