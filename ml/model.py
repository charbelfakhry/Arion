"""Conditional logit over each race's field, the Benter-style model of race outcomes.

A runner's win probability is softmax(x · beta) across its race, so probabilities always sum to one
per race and the fit is maximum likelihood on who won. With the log market and log rules
probabilities as features, the coefficients learn how far to trust each, and the factors learn
what both miss. L2 shrinkage keeps it stable on small samples.
"""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from typing import Sequence

import numpy as np
from scipy.optimize import minimize

from .features import COLUMNS, SCHEMA


@dataclass(frozen=True)
class Race:
    """One settled race: its design matrix and the share of the win each runner took."""

    x: np.ndarray
    won: np.ndarray  # dead heats split the win; rows sum to 1
    market: np.ndarray  # margin-free market probability, uniform where unknown


def pad(races: Sequence[Race]) -> tuple[np.ndarray, np.ndarray, np.ndarray]:
    """Stacks races into (races, max field, columns) with a mask of real runners."""
    width = max(len(r.won) for r in races)
    x = np.zeros((len(races), width, len(COLUMNS)))
    won = np.zeros((len(races), width))
    mask = np.zeros((len(races), width), dtype=bool)
    for i, race in enumerate(races):
        n = len(race.won)
        x[i, :n] = race.x
        won[i, :n] = race.won
        mask[i, :n] = True
    return x, won, mask


def _probs(beta: np.ndarray, x: np.ndarray, mask: np.ndarray) -> np.ndarray:
    utility = np.where(mask, x @ beta, -np.inf)
    utility -= utility.max(axis=1, keepdims=True)
    e = np.where(mask, np.exp(utility), 0.0)
    return e / e.sum(axis=1, keepdims=True)


@dataclass
class ConditionalLogit:
    l2: float = 1.0
    beta: np.ndarray = field(default_factory=lambda: np.zeros(len(COLUMNS)))

    def fit(self, races: Sequence[Race]) -> "ConditionalLogit":
        x, won, mask = pad(races)
        count = len(races)

        def loss(beta: np.ndarray) -> tuple[float, np.ndarray]:
            p = _probs(beta, x, mask)
            nll = -np.sum(won * np.log(np.where(mask, np.maximum(p, 1e-12), 1.0))) / count
            # d(-log p_w)/d beta = E_p[x] - x_w, averaged over races.
            expected = np.einsum("rn,rnd->rd", p, x)
            actual = np.einsum("rn,rnd->rd", won, x)
            grad = (expected - actual).sum(axis=0) / count
            return nll + 0.5 * self.l2 * beta @ beta / count, grad + self.l2 * beta / count

        start = np.zeros(len(COLUMNS))
        # Start from "believe the market", which the optimum is usually near.
        start[COLUMNS.index("log_market")] = 1.0
        result = minimize(loss, start, jac=True, method="L-BFGS-B", options={"maxiter": 500})
        self.beta = result.x
        return self

    def predict(self, x: np.ndarray) -> np.ndarray:
        if len(x) == 0:
            return np.zeros(0)
        return _probs(self.beta, x[None, :, :], np.ones((1, len(x)), dtype=bool))[0]

    def to_json(self) -> dict:
        return {"schema": SCHEMA, "columns": list(COLUMNS), "beta": self.beta.tolist(), "l2": self.l2}

    @classmethod
    def from_json(cls, data: dict | str) -> "ConditionalLogit":
        if isinstance(data, str):
            data = json.loads(data)
        if data.get("schema") != SCHEMA or list(data.get("columns", [])) != list(COLUMNS):
            raise ValueError(f"model was trained on {data.get('schema')}, not {SCHEMA}")
        return cls(l2=float(data.get("l2", 1.0)), beta=np.asarray(data["beta"], dtype=float))


def evaluate(model: ConditionalLogit, races: Sequence[Race]) -> dict:
    """Log-loss and Brier score per race, for the model and for the market alone."""
    model_ll = market_ll = model_brier = market_brier = 0.0
    for race in races:
        p = model.predict(race.x)
        model_ll -= float(race.won @ np.log(np.maximum(p, 1e-12)))
        market_ll -= float(race.won @ np.log(np.maximum(race.market, 1e-12)))
        model_brier += float(np.sum((p - race.won) ** 2))
        market_brier += float(np.sum((race.market - race.won) ** 2))
    n = max(1, len(races))
    return {
        "races": len(races),
        "log_loss": round(model_ll / n, 5),
        "market_log_loss": round(market_ll / n, 5),
        "brier": round(model_brier / n, 5),
        "market_brier": round(market_brier / n, 5),
    }
