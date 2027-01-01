# Arion

Arion is a race-analysis product for Australian thoroughbred racing. It loads cards, form, prices and results from Ladbrokes on a schedule. An hour before each race it publishes selections, each with a written rationale. It tracks prices and results in near real time, and alerts clients about the horses, jockeys and trainers in their blackbook. Selections are for subscribers, paid through Stripe; speed maps, live prices, results and the blackbook are free.

| Part | Stack |
|---|---|
| `backend/` | Spring Boot 4.1 (Java 17), PostgreSQL with Flyway, plain JDBC |
| `frontend/` | Flutter Web with Riverpod: the "Night Meet" client |
| `ml/` | Python race model: training and scoring service |
| `contract/` | Real API responses that both the backend and the app test against |
| `scripts/local.sh` | Local stack: `dev`, `test`, `check`, `backfill`, `backtest`, `train`, `contract` |

The design, with diagrams of the data flow, engine, events, schema and security, is in [docs/architecture.md](docs/architecture.md).

## How it works

1. **Ingest** (`backend/.../feed`, `jobs`):
   - A daily load at 05:00 Sydney time fetches today's and tomorrow's meetings, each race's field and the form guide.
   - Prices and results are then polled more often as the jump approaches: every 10 minutes at first, down to every 5 seconds near the jump, then every 10 seconds until the race is final, with a 30-minute protest watch.
   - All requests share one rate limit, and each is logged in `fetch_log`.
2. **Store** (`db/migration`):
   - A normalised schema in `arion` holds venues, meetings, races, horses, jockeys, trainers and runners, plus past runs with speed figures, records, current prices, monthly-partitioned price history, results and dividends.
   - Triggers write `domain_event` rows and `pg_notify` in the same transaction as the change. Unchanged polls write nothing.
3. **Select** (`analysis`, `selection`), 60 minutes before each race:
   - Eight form rules run over speed figures, distance bands, weight, placings and course records.
   - A composite rating covers twelve factors, including the pace scenario from the speed map, and is converted to probabilities.
   - These are blended with the margin-free market, and with the ML model once it is proven.
   - The engine publishes up to three selections (top, value, each way), each with a confidence and a rationale.
   - Settlement uses level stakes.
4. **Learn** (`ml`):
   - Backfill assesses past race days without publishing, which builds a training set from what was knowable at each cutoff plus the final result.
   - A conditional-logit model is fitted over each field. It learns how far to trust the market and the form rules, and what both miss.
   - It is registered in **shadow** (scores recorded, never blended). It becomes **active** only with 2,000+ races and lower held-out log-loss than the market. Ladbrokes serves only two weeks of history (about 45 races a day), so those races are recorded over six to seven weeks: by the running app, or by a backfill rerun within every two weeks.
5. **Deliver** (`events`, `alerts`):
   - One listener reads the trigger-written events in commit order and resumes where it stopped after a restart.
   - Clients follow races live over server-sent events (`/api/v1/stream?races=…`): prices, scratchings, status, results and selections. A dropped connection resumes from Last-Event-ID.
   - Blackbook alerts fire when a followed horse, jockey or trainer is entered, scratched, firms 15% or more from its opening price, jumps or finishes. High-confidence selections are alerted too.
   - Each alert is stored once per client, shown in-app and sent by Web Push (VAPID). Push needs no third-party library.
6. **Pay** (`billing`): a monthly subscription through Stripe.
   - Clients pay on Stripe's hosted Checkout and manage their card, invoices and cancellation in Stripe's billing portal. Arion never sees card details, and its page never loads Stripe's scripts.
   - Stripe's webhook is verified by its signature. Arion then re-reads the subscription from Stripe rather than trusting the event body, so retried, duplicated and out-of-order deliveries cannot leave the wrong status.
   - What is paid: each selection's runner, price, probability and rationale, the rule verdicts and runner assessments, and selection alerts. Free clients get a teaser instead: a selection exists for the race, its kind and confidence, and later its outcome, so the track record stays public. The server withholds the fields in every response and on the live stream; the app only chooses how to show the teaser.
   - Access is one SQL rule (`arion.is_premium`): an administrator, or a subscription that is active, trialing or past due, with a three-day grace past the period end.
   - Closing an account cancels its subscription at Stripe first.
   - With no Stripe keys set, billing is off and everything is open.
7. **Serve** (`accounts`, `racing`, `blackbook`, `alerts`, `billing`, `admin`): a same-origin JSON API under `/api/v1`.
   - Accounts: email and password, hashed with Argon2id. Sessions are stored in Postgres behind an HttpOnly, SameSite=Lax cookie, and every change needs the CSRF token from the `XSRF-TOKEN` cookie (sent back as `X-XSRF-TOKEN`). Sign-in is throttled per account and per address. Changing the password signs out every other session.
   - Roles: the app can never grant a role; `./scripts/local.sh role EMAIL ADMIN` (owner only) does, and signs that client out.

   | Endpoint | |
   |---|---|
   | `GET /auth/csrf`, `POST /auth/register`, `/auth/login`, `/auth/logout` | Sign-up and sign-in |
   | `GET`, `PATCH`, `DELETE /me`; `POST /me/password` | Profile, alert preference, password, closing the account |
   | `GET /meetings?date=`, `/races/{id}`, `/races/{id}/speedmap` | Race day: card with prices, flucs, assessment, rules, selections and result; expected run and pace |
   | `GET /selections?date=`, `/results?date=` | Published selections with settlement; results with dividends |
   | `GET /blackbook`, `/blackbook/search?type=&q=`; `POST`, `PATCH`, `DELETE /blackbook/{id}` | Follow horses, jockeys and trainers |
   | `GET /alerts`, `POST /alerts/read`; `GET /push/key`, `POST`/`DELETE /push/subscriptions` | Inbox and browser push |
   | `GET /stream?races=` | Live events, and the client's alerts as `alert` events |
   | `GET /billing`; `POST /billing/checkout`, `/billing/portal` | Membership and plan; a Stripe Checkout or billing-portal URL to go to |
   | `POST /billing/webhook` | Stripe's webhook: no session or CSRF token, verified by its signature instead |
   | `GET /admin/health` | Feed latency and failures, stalled races, jobs, event lag, models, delivery (administrators) |

   Each feature has a repository (the only place SQL runs), typed DTOs for every request and response, and a pure mapper between them. Reads are a few indexed statements with no per-row queries, are privately cacheable for a few seconds and carry ETags.
8. **Show** (`frontend/`): a Flutter Web client served by the backend from the same origin, in its own dark "Night Meet" design (turf green for firming and winners, amber for drifting and the jump).
   - Screens:
     - **Today**: next to jump and every meeting, with live countdowns.
     - **Race**: the field, with prices that flash as they move and flucs sparklines; an animated speed map; selections with their factors; rules; the result.
     - **Selections**: the day's selections and profit/loss. Free clients see teasers and the way to join.
     - **Results**.
     - **Blackbook**: search, follow, notes and alert switches.
     - **Alerts**: the inbox, plus live toasts.
     - **Account**: profile, membership (join, or manage billing on Stripe), selection alerts, push to this browser, password, closing the account.
     - **Health**: for administrators.
   - Live: one EventSource per tab carries the client's alerts and the races on screen. Events are applied in 120 ms batches by a pure reducer, and a race card rebuilds only the runner that changed.
   - Push: `web/push-sw.js` is the only service worker. Flutter's own, now deprecated, worker is left out by `web/flutter_bootstrap.js`.
   - Security: the page runs under a strict same-origin Content-Security-Policy. The build is self-contained (engine, font, icons), with no CDN and no inline script. Static files are compressed (`main.dart.js` is about 0.9 MB gzipped) and revalidated on every load.
   - Phones get a bottom bar and tabs on the race screen. From 850 px there is a navigation rail and the race screen is two columns.

## Run it

```sh
export PG_BIN=/path/to/postgresql/bin
./scripts/local.sh test       # SQL invariants, all Java tests incl. database tests, restore check
./scripts/local.sh check      # everything CI runs: formatting, test, ML tests, Flutter checks and build, shellcheck
./scripts/local.sh dev        # live schedule on a throwaway database, http://127.0.0.1:8180 (rebuilds the web app when it changed)
export ARION_DATA_DIR=$HOME/.arion   # keep the cluster between runs
./scripts/local.sh backfill   # the last 14 days: all Ladbrokes serves, so rerun within two weeks to keep history unbroken
./scripts/local.sh backtest   # replay the engine over the kept races as each stood an hour out; writes $ARION_DATA_DIR/backtest.json
./scripts/local.sh train      # fit and register the model; dev and backfill start its service
./scripts/local.sh role you@example.com ADMIN   # make an administrator on the kept cluster
```

The model service needs the ML venv: `python3.12 -m venv .local/venv && .local/venv/bin/pip install -r ml/requirements.txt`.

Configuration is read from env vars; see `backend/src/main/resources/application.yml`:
- `ARION_LADBROKES_KEY` is an optional affiliate key.
- `ARION_FORM_SCRAPE=false` disables the form guide.
- `ARION_FEED_RATE` sets the requests per second.
- `ARION_ML_URL` and `ARION_ML_TOKEN` connect the model service.
- `ARION_VAPID_PUBLIC`, `ARION_VAPID_PRIVATE` and `ARION_VAPID_SUBJECT` turn on web push. The launcher generates a key pair, and keeps it in `ARION_DATA_DIR` when that is set.
- `ARION_OPEN_REGISTRATION=false` closes sign-up.
- Payments: set `ARION_STRIPE_SECRET_KEY` (a restricted key is enough: Customers, Checkout Sessions, Billing portal, Subscriptions and Prices), `ARION_STRIPE_PRICE` (the recurring price's `price_…` id) and `ARION_STRIPE_WEBHOOK_SECRET` (`whsec_…`). Set `ARION_PUBLIC_URL` to the address clients use, for Stripe's return links. All three Stripe settings must be present for billing to turn on.
  - In Stripe, add a webhook endpoint at `<ARION_PUBLIC_URL>/api/v1/billing/webhook` with the events `checkout.session.completed` and `customer.subscription.created`, `.updated`, `.deleted`, `.paused` and `.resumed`, and turn on the customer portal.
  - Locally, `stripe listen --forward-to 127.0.0.1:8180/api/v1/billing/webhook` prints the `whsec_…` secret to use.
- Behind a TLS proxy, set `ARION_FORWARD_HEADERS=native` (real client addresses for throttling) and `ARION_SECURE_COOKIES=true`.

## Data use

Form-guide content is licensed by its provider. Arion stores derived figures and records for its own analysis, and does not republish raw form text or comments.
