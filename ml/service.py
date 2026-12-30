"""Scores a race's field for the backend.

    ARION_ML_TOKEN=... ARION_ML_DSN=postgresql://arion_ml@host/db python -m ml.service

POST /score with a bearer token and ``{"race", "schema", "runners": [{"id", "features"}]}`` and
it returns ``{"version", "status", "probs": {id: p}}``. ``status`` is the registered model's
status, shadow or active; the backend blends only active scores. The newest active model is
preferred, else the newest shadow one, re-read from the database every few minutes so a
promotion needs no restart. Binds to loopback only.
"""

from __future__ import annotations

import hmac
import os
import sys
import threading
import time
from dataclasses import dataclass
from typing import Any, Callable, Optional

from fastapi import FastAPI, Header, HTTPException
from pydantic import BaseModel, Field

from .features import SCHEMA, race_matrix
from .model import ConditionalLogit


@dataclass(frozen=True)
class Loaded:
    version: str
    status: str
    model: ConditionalLogit


class ModelSource:
    """Caches the current model, reloading it at most every ``ttl`` seconds."""

    def __init__(self, load: Callable[[], Optional[Loaded]], ttl: float = 300.0):
        self._load = load
        self._ttl = ttl
        self._lock = threading.Lock()
        self._current: Optional[Loaded] = None
        self._at = float("-inf")

    def get(self) -> Optional[Loaded]:
        with self._lock:
            if time.monotonic() - self._at >= self._ttl:
                try:
                    self._current = self._load()
                except Exception as e:  # keep serving the last good model
                    print(f"model reload failed: {e}", file=sys.stderr)
                self._at = time.monotonic()
            return self._current


def from_database(dsn: str) -> Callable[[], Optional[Loaded]]:
    def load() -> Optional[Loaded]:
        import psycopg

        with psycopg.connect(dsn, connect_timeout=3) as conn:
            row = conn.execute(
                """
                SELECT version, status, weights FROM arion.ml_model
                WHERE status IN ('active', 'shadow') AND weights IS NOT NULL
                ORDER BY status = 'active' DESC, trained_at DESC LIMIT 1
                """
            ).fetchone()
        if row is None:
            return None
        return Loaded(version=row[0], status=row[1], model=ConditionalLogit.from_json(row[2]))

    return load


class Runner(BaseModel):
    id: str = Field(min_length=1, max_length=64)
    features: dict[str, Any]


class ScoreRequest(BaseModel):
    race: str = Field(min_length=1, max_length=64)
    schema_: str = Field(default=SCHEMA, alias="schema")
    runners: list[Runner] = Field(min_length=1, max_length=40)


def create_app(source: ModelSource, token: str) -> FastAPI:
    app = FastAPI(title="Arion model", docs_url=None, redoc_url=None, openapi_url=None)
    expected = f"Bearer {token}".encode()

    def authorise(header: Optional[str]) -> None:
        if not header or not hmac.compare_digest(header.encode(), expected):
            raise HTTPException(status_code=401, detail="unauthorised")

    @app.get("/health")
    def health() -> dict:
        current = source.get()
        return {
            "status": "ok",
            "schema": SCHEMA,
            "model": None if current is None else current.version,
            "mode": None if current is None else current.status,
        }

    @app.post("/score")
    def score(request: ScoreRequest, authorization: Optional[str] = Header(default=None)) -> dict:
        authorise(authorization)
        if request.schema_ != SCHEMA:
            raise HTTPException(status_code=422, detail=f"expected schema {SCHEMA}")
        if len({r.id for r in request.runners}) != len(request.runners):
            raise HTTPException(status_code=422, detail="duplicate runner id")
        current = source.get()
        if current is None:
            raise HTTPException(status_code=503, detail="no model registered")
        probs = current.model.predict(race_matrix([r.features for r in request.runners]))
        return {
            "version": current.version,
            "status": current.status,
            "probs": {r.id: round(float(p), 6) for r, p in zip(request.runners, probs)},
        }

    return app


def main() -> int:
    token = os.environ.get("ARION_ML_TOKEN", "")
    dsn = os.environ.get("ARION_ML_DSN", "")
    if len(token) < 16 or not dsn:
        print("Set ARION_ML_TOKEN (16+ characters) and ARION_ML_DSN", file=sys.stderr)
        return 2
    import uvicorn

    app = create_app(ModelSource(from_database(dsn)), token)
    uvicorn.run(app, host="127.0.0.1", port=int(os.environ.get("ARION_ML_PORT", "8190")), log_level="warning")
    return 0


if __name__ == "__main__":
    sys.exit(main())
