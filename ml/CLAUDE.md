# Arion ML: CLAUDE.md

Python 3.12, numpy, scipy, FastAPI and psycopg 3. It is a conditional-logit race model: softmax over each race's field, fitted by maximum likelihood on who won.

## Commands

```sh
python3.12 -m venv .local/venv && .local/venv/bin/pip install -r ml/requirements.txt
.local/venv/bin/python -m pytest -q ml                     # unit + service contract tests
ARION_DATA_DIR=... ./scripts/local.sh train                # train on a kept, backfilled cluster
```

## Files

| File | Owns |
|---|---|
| `features.py` | `SCHEMA` and `race_matrix`: the **only** code that turns stored features into model columns |
| `model.py` | `ConditionalLogit` (fit, predict, JSON round trip) and `evaluate` (log-loss and Brier against the market) |
| `train.py` | Reads `arion.ml_training_set` as `arion_ml`, holds out a time-ordered test set, gates promotion and registers in `arion.ml_model` |
| `service.py` | `/score` and `/health`. Takes a bearer token, binds to loopback only, and loads the newest active model (else the newest shadow one), reloading every 5 minutes |

## Rules

- **One feature schema.** The backend stores `SelectionStore.features(...)` on each assessment and sends the same map to `/score`. A change of features means bumping `SCHEMA` here **and** `ModelClient.SCHEMA` in Java. Old models are then refused (`from_json` raises) rather than misread.
- **No leakage.** Training rows come only from `ml_training_set`: features as they stood at the cutoff, outcome from the final result. Split by time, never at random.
- **Promotion is earned.** A model is `active` only with at least `--min-races` races (default 2000) **and** held-out log-loss below the market's by `MARGIN`. Otherwise it stays in `shadow`, where scores are recorded on assessments but never blended. Keep this gate; it is what stops an overfit model reaching clients.
- **Probabilities are per race.** Everything returned sums to 1 over the field. Never calibrate runners independently.
- **The service degrades, never blocks.** A failed reload keeps the last model. With no model it answers 503, which the backend treats as model off.
- Keep dependencies small. Justify anything added to `requirements.in`, and pin it in `requirements.txt`.
