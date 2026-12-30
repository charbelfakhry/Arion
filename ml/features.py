"""The one feature schema shared by training and scoring.

Each runner arrives as the map the engine stored on its assessment: the rating factors as
within-race z-scores, plus settling position, rule consensus, rating, the rules probability and the
margin-free market probability. Training reads it from ``ml_training_set``; the backend sends
the same map to ``/score``. Both go through :func:`race_matrix`, so the model always sees
identically built columns.
"""

from __future__ import annotations

import math
from typing import Mapping, Sequence

import numpy as np

SCHEMA = "arion-features-v1"

FACTORS = (
    "speed_recent",
    "speed_last",
    "class_drop",
    "weight_change",
    "freshness",
    "jockey_form",
    "combo_form",
    "pace_fit",
    "barrier",
    "course_record",
    "consistency",
    "market_move",
)

# Columns of the design matrix, in order.
COLUMNS = (
    *FACTORS,
    "consensus",
    "settle_z",
    "log_rules",
    "log_market",
    "market_missing",
)

_FLOOR = 1e-4


def _number(value: object) -> float | None:
    if value is None or isinstance(value, bool):
        return None
    try:
        number = float(value)  # type: ignore[arg-type]
    except (TypeError, ValueError):
        return None
    return number if math.isfinite(number) else None


def race_matrix(runners: Sequence[Mapping[str, object]]) -> np.ndarray:
    """Design matrix for one race: one row per runner, columns as :data:`COLUMNS`.

    Missing factors are 0, which is the field mean on the z-score scale. Settling lengths are
    standardised within the race. A runner with no market price gets the uniform share, and the
    flag records that it was imputed.
    """
    n = len(runners)
    if n == 0:
        return np.zeros((0, len(COLUMNS)))
    x = np.zeros((n, len(COLUMNS)))
    for i, runner in enumerate(runners):
        for j, name in enumerate(FACTORS):
            value = _number(runner.get(name))
            x[i, j] = 0.0 if value is None else max(-3.0, min(3.0, value))
        x[i, len(FACTORS)] = _number(runner.get("consensus")) or 0.0

    settle = np.array([_number(r.get("settle_lengths")) for r in runners], dtype=object)
    known = np.array([v is not None for v in settle])
    column = len(FACTORS) + 1
    if known.sum() >= 2:
        values = settle[known].astype(float)
        spread = values.std()
        if spread > 1e-9:
            x[known, column] = (values - values.mean()) / spread

    uniform = 1.0 / n
    for i, runner in enumerate(runners):
        rules = _number(runner.get("rules_prob"))
        market = _number(runner.get("market_prob"))
        x[i, column + 1] = math.log(max(_FLOOR, rules if rules is not None else uniform))
        x[i, column + 2] = math.log(max(_FLOOR, market if market is not None else uniform))
        x[i, column + 3] = 1.0 if market is None else 0.0
    return x
