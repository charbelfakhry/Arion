"""Synthetic settled races shaped like ``ml_training_set`` rows."""

from __future__ import annotations

import uuid

import numpy as np


def rows(races: int, hidden: float, seed: int = 7) -> list[dict]:
    """Each race's market sees most of the truth; ``hidden`` weights the speed signal it misses."""
    rng = np.random.default_rng(seed)
    out = []
    for r in range(races):
        n = int(rng.integers(6, 13))
        public = rng.normal(0, 1, n)
        speed = rng.normal(0, 1, n)
        truth = np.exp(public + hidden * speed)
        truth /= truth.sum()
        market = np.exp(public)
        market /= market.sum()
        winner = rng.choice(n, p=truth)
        race = str(uuid.UUID(int=r + 1))
        for i in range(n):
            out.append(
                {
                    "race_id": race,
                    "runner_id": f"{race}-{i}",
                    "start_time": r,
                    "won": i == winner,
                    "market_prob": float(market[i]),
                    "features": {
                        "speed_recent": float(speed[i]),
                        "consistency": float(rng.normal(0, 1)),
                        "rules_prob": float(1 / n),
                        "market_prob": float(market[i]),
                        "consensus": 0,
                        "settle_lengths": float(rng.uniform(0, 8)),
                    },
                }
            )
    return out
