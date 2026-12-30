"""Train the race model from settled assessments and register it.

    ARION_ML_DSN=postgresql://arion_ml@host/db python -m ml.train [--min-races 2000]

Reads ``arion.ml_training_set`` (the only relation the ``arion_ml`` role can read), holds out the
most recent fifth of races in time order, and fits on the rest. The model becomes **active** only
if it has at least ``--min-races`` races and beats the market's log-loss on the held-out races;
otherwise it is registered in **shadow**, where its scores are recorded but never blended.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
from collections import OrderedDict
from datetime import datetime, timezone
from typing import Iterable, Mapping, Sequence

import numpy as np

from .features import SCHEMA, race_matrix
from .model import ConditionalLogit, Race, evaluate

# The held-out model must beat the market by at least this much log-loss per race.
MARGIN = 0.001


def races_from_rows(rows: Iterable[Mapping]) -> list[Race]:
    """Groups training rows (in start-time order) into races; drops races with no winner."""
    grouped: "OrderedDict[str, list[Mapping]]" = OrderedDict()
    for row in rows:
        grouped.setdefault(str(row["race_id"]), []).append(row)
    races = []
    for rows_of_race in grouped.values():
        won = np.array([1.0 if r.get("won") else 0.0 for r in rows_of_race])
        if won.sum() == 0 or len(rows_of_race) < 2:
            continue
        features = [_features(r) for r in rows_of_race]
        n = len(features)
        market = np.array(
            [f.get("market_prob") if isinstance(f.get("market_prob"), (int, float)) else 1.0 / n for f in features],
            dtype=float,
        )
        races.append(Race(x=race_matrix(features), won=won / won.sum(), market=market / market.sum()))
    return races


def _features(row: Mapping) -> dict:
    features = row["features"]
    if isinstance(features, str):
        features = json.loads(features)
    features = dict(features)
    if features.get("market_prob") is None and row.get("market_prob") is not None:
        features["market_prob"] = float(row["market_prob"])
    return features


def train(races: Sequence[Race], min_races: int, l2: float = 1.0) -> tuple[ConditionalLogit, dict, str]:
    """Fits on the older 80%, scores the newest 20%, and decides shadow or active."""
    if len(races) < 50:
        raise ValueError(f"only {len(races)} settled races; need at least 50 to train")
    cut = int(len(races) * 0.8)
    model = ConditionalLogit(l2=l2).fit(races[:cut])
    metrics = {"train_races": cut, "holdout": evaluate(model, races[cut:])}
    held = metrics["holdout"]
    beats = held["log_loss"] < held["market_log_loss"] - MARGIN
    status = "active" if len(races) >= min_races and beats else "shadow"
    metrics["beats_market"] = beats
    metrics["min_races"] = min_races
    return model, metrics, status


def register(conn, model: ConditionalLogit, metrics: dict, status: str, races: int) -> str:
    version = "clogit-" + datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    with conn.transaction():
        if status == "active":
            conn.execute("UPDATE arion.ml_model SET status = 'retired' WHERE status = 'active'")
        conn.execute(
            "INSERT INTO arion.ml_model(version, status, races, metrics, weights) VALUES (%s, %s, %s, %s, %s)",
            (version, status, races, json.dumps(metrics), json.dumps(model.to_json())),
        )
    return version


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--min-races", type=int, default=2000)
    parser.add_argument("--l2", type=float, default=1.0)
    args = parser.parse_args(argv)
    dsn = os.environ.get("ARION_ML_DSN")
    if not dsn:
        print("Set ARION_ML_DSN to a connection string for the arion_ml role", file=sys.stderr)
        return 2

    import psycopg
    from psycopg.rows import dict_row

    with psycopg.connect(dsn, row_factory=dict_row) as conn:
        rows = conn.execute(
            "SELECT race_id, runner_id, start_time, features, market_prob, won "
            "FROM arion.ml_training_set ORDER BY start_time, race_id, runner_id"
        ).fetchall()
        races = races_from_rows(rows)
        try:
            model, metrics, status = train(races, args.min_races, args.l2)
        except ValueError as e:
            print(e, file=sys.stderr)
            return 1
        version = register(conn, model, metrics, status, len(races))
    print(json.dumps({"version": version, "schema": SCHEMA, "status": status, **metrics}, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
