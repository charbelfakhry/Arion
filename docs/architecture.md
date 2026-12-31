# Arion architecture

This is for engineers joining the codebase. It explains how the parts fit together, why they are built this way, and where to look. The per-part rules live in `backend/CLAUDE.md`, `frontend/CLAUDE.md` and `ml/CLAUDE.md`.

## The system

Arion is one Spring Boot process, one PostgreSQL database, an optional Python model service, and a Flutter Web client that the backend serves itself. There is no message broker and no cache server: Postgres triggers and `LISTEN/NOTIFY` carry the events, so a single node needs nothing else.

```mermaid
flowchart LR
  subgraph Ladbrokes
    API[Affiliates API<br/>meetings, events, prices, results]
    FORM[Form guide pages<br/>past runs, records]
  end
  subgraph Arion["Arion (one JVM)"]
    FEED[feed + jobs<br/>rate-limited fetches]
    SEL[selection + analysis<br/>pure engine]
    EVT[events<br/>one LISTEN reader]
    ALR[alerts<br/>blackbook fan-out, Web Push]
    WEB[accounts, racing,<br/>blackbook, admin<br/>JSON API + SSE]
    BIL[billing<br/>Checkout, portal, webhook]
  end
  STRIPE[Stripe]
  ML[ml/service.py<br/>conditional-logit model]
  PG[(PostgreSQL<br/>schema arion)]
  APP[Flutter Web client]
  PUSH[Browser push services]

  API --> FEED
  FORM --> FEED
  FEED -->|change-detecting upserts| PG
  PG -->|inputs at T-60| SEL
  SEL <-->|/score, 2 s timeout| ML
  SEL -->|runs, assessments, selections| PG
  PG -->|triggers: domain_event + pg_notify| EVT
  EVT --> ALR
  EVT -->|frames| WEB
  ALR -->|alert rows| PG
  ALR --> PUSH
  WEB <-->|repositories: rows to DTOs| PG
  APP <-->|same origin: /api/v1, /api/v1/stream| WEB
  BIL <-->|customers, sessions, subscriptions| STRIPE
  STRIPE -->|signed webhook| BIL
  BIL -->|subscription rows| PG
  APP -.->|redirect to pay| STRIPE
  PUSH --> APP
```

| Directory | Contents |
|---|---|
| `backend/src/main/java/au/arion/` | Packages by feature: `feed`, `jobs`, `analysis`, `selection`, `events`, `alerts`, `accounts`, `racing`, `blackbook`, `billing`, `admin` |
| `backend/src/main/resources/db/migration/` | The schema. Migrations are never edited once applied |
| `ml/` | Feature schema, model, training and scoring service |
| `frontend/lib/` | `data/` (models, repositories, live reducer), `common/`, one folder per screen |
| `scripts/local.sh` | The launcher: private Postgres, model service, VAPID keys and the app |

## A race day

```mermaid
sequenceDiagram
  autonumber
  participant J as RaceJobs
  participant L as Ladbrokes
  participant DB as PostgreSQL
  participant S as SelectionPipeline
  participant M as Model service
  J->>L: 05:00 Sydney: meetings for today and tomorrow
  J->>L: each event + its form guide
  J->>DB: one transaction per race (upserts, no-op when unchanged)
  loop every tick: one indexed "due" query
    J->>L: prices and results for races that are due
    J->>DB: runner_price changed? price_tick row + trigger event
  end
  Note over J,S: start time minus 60 minutes
  S->>DB: load inputs as they stood at the cutoff
  S->>S: rules + rating + market (pure)
  S->>M: score the field
  M-->>S: probabilities (or 503: model off)
  S->>DB: selection_run, assessments, rule outcomes, selections
  Note over DB: the selection trigger fires the selection_published event
  J->>DB: after the finish: result, dividends, settlement
```

**Polling cadence** (`feed/Cadence`): every 10 minutes until 2 hours out, 60 seconds until 30 minutes, 15 seconds until 5 minutes, then 5 seconds. After the jump, every 10 seconds until the result is final, then a 30-minute protest watch. One query picks the due races on each tick. There are no per-race timers.

**Fetching** (`feed/LadbrokesClient`): every call shares one token bucket (`ARION_FEED_RATE`, default 4 per second). Timeouts are 10 s, with at most 3 attempts, and `Retry-After` is honoured. Every call is logged in `fetch_log`, which feeds the admin health page. Network calls never happen inside a database transaction.

## The selection engine

`analysis` is pure Java: no Spring, no database, no clock. It takes `Inputs` and returns records, so every rule has a direct unit test.

```mermaid
flowchart TB
  IN[Inputs at the cutoff<br/>runners, past runs before race day,<br/>records, prices, speed map]
  SF[SpeedFigure<br/>seconds per km, adjusted]
  R[Rules<br/>speed edge, close, confirmed,<br/>track/distance, points ...]
  RT[Rating<br/>12 factors, incl. pace scenario<br/>softmax per race]
  MK[Market<br/>margin-free probabilities]
  MLP[Model probabilities<br/>if active]
  B[Blend<br/>rules^a · ml^b · market^c, renormalised]
  OUT[Selections: top, value, each way<br/>confidence + rationale]
  IN --> SF --> R
  IN --> RT
  IN --> MK
  R --> B
  RT --> B
  MK --> B
  MLP -.-> B
  B --> OUT
```

- **No leakage.** Past runs are always before race day; the loader and `FormRepository.saveForm` both enforce it. Prices and scratchings are those known at the cutoff: the loader reads the latest observed (`price_tick`) or bookmaker-reported (`price_fluc`) price at or before it, so backfilled races and the backtest never see a closing price. Published selections are made only before the jump: `selection` is insert-only and unique per race and kind.
- **Earned trust.** A new model is registered in `shadow`: its scores are stored on each assessment but not blended. It becomes `active` only with at least 2,000 races and a held-out log-loss below the market's (`ml/train.py`). The admin page shows which model is live.
- **The speed map agrees with the analysis.** `RacingMapper.speedMap` reads the engine's own `Rating.settle` and `Rating.pace`.

## Events and real time

```mermaid
sequenceDiagram
  participant W as Writer (any transaction)
  participant DB as PostgreSQL
  participant ES as EventStream
  participant H as LiveHub
  participant A as AlertEngine
  participant P as PushSender
  participant C as Browser (EventSource)
  W->>DB: UPDATE runner_price SET win = ...
  DB->>DB: trigger: INSERT domain_event, pg_notify(id)
  Note over DB: both commit, or neither does
  DB-->>ES: NOTIFY arion_event
  ES->>DB: read events after the cursor, in id order
  ES->>H: publish (one frame built per event)
  ES->>A: publish
  H-->>C: SSE frame (id = event id)
  A->>DB: INSERT alert ... ON CONFLICT (user_id, dedupe_key) DO NOTHING
  A->>H: alert frame to that client's streams
  A->>P: bounded queue (5,000)
  P-->>C: Web Push (RFC 8291, VAPID)
  ES->>DB: advance event_cursor
```

- **Events come only from triggers** (`V2__events.sql`). Java never inserts into `domain_event`, so an event can't be lost or emitted for a rolled-back write. Upserts compare with `IS DISTINCT FROM`, so an unchanged poll emits nothing.
- **Exactly one reader.** `EventStream` holds the `LISTEN` connection and reads in id order. It tolerates gaps from concurrent transactions (`Sequencer`), and resumes from `event_cursor` after a restart. Sinks must be idempotent; alerts get this from their unique dedupe key.
- **Slow clients never slow the stream.** Each subscriber has a 256-frame queue. One that overflows is dropped, reconnects with `Last-Event-ID` and gets the missed events replayed from the database. Past 500 missed events it gets `resync` and reloads.
- **Alerts are timely or not at all.** `AlertEngine` only alerts on things about to happen or just happened, so backfills and replays never notify anyone.

In the client, one `EventSource` per tab carries the client's alerts and the races on screen (`liveConnectionProvider`). `RaceCardNotifier` buffers events for 120 ms and applies them with the pure `applyEvents` reducer:
- It skips event ids at or below the card's `lastEventId`.
- It refetches the card for anything an event cannot describe (a new runner, a result, a selection).
- Each widget selects only its slice of the card, so a price tick rebuilds one runner row, whose price flashes.

## Code layering

Each feature package serves the API through the same four parts, so a request always takes the same path:

```mermaid
flowchart LR
  REQ[HTTP request] --> C["Controller<br/>validates a request DTO"]
  C -->|domain inputs| R["Repository<br/>the only SQL"]
  R -->|rows / domain records| M["Mapper<br/>pure functions"]
  M -->|response DTO| C
  C -->|Jackson| RES[JSON response]
```

- **Repositories** (`RaceCardRepository`, `BlackbookRepository`, `InboxRepository`, `HealthRepository`, …) are the only classes that run SQL. They return flat `*Row` records or domain records, never JSON.
- **DTOs** are records nested in `<Feature>Dto` (`RacingDto.Card`, `BlackbookDto.Entry`, `AlertDto.Item`, …). They are the wire contract with the Flutter models in `frontend/lib/data/`.
- **Mappers** (`RacingMapper`, `BlackbookMapper`, `AlertMapper`, `AdminMapper`, `AccountMapper`) are pure static functions. They group child rows under their parents, compute summaries and URLs, and decide display rules such as when health is degraded. Unit tests cover them without a database.
- **Feed mappers** (`LadbrokesMapper`, `FormGuideMapper`) do the same at the other edge: Ladbrokes JSON to `Feed` records. `StripeMapper` does it for Stripe.
- `ArchitectureTest` fails the build if SQL appears outside a repository, if a controller returns a `String` or `Map`, or if SQL builds JSON. It also holds the allowed dependencies between packages, shown below, and fails on any other edge, on a new package nobody placed, or on a cycle. The engine (`analysis`) may use no framework, database, network or clock.

```mermaid
flowchart BT
  analysis
  feed --> analysis
  selection --> analysis
  jobs --> feed & selection
  racing --> analysis & selection & accounts
  events --> accounts
  alerts --> accounts & events
  blackbook --> accounts
  admin --> alerts & events
  billing --> accounts
```

  `billing` is a leaf: features learn who has paid from `accounts.Viewer`, a handler parameter resolved from `accounts.PaidAccess`, and closing an account runs every `accounts.AccountClosing`; billing implements both. Taking payments out, or swapping the provider, touches no other package.
- **The wire contract** is pinned by real responses in `contract/`: the backend's `ContractTest` records them from a race day built through the feed and the pipeline and fails when the server's shape drifts, and the app's `contract_test.dart` parses each one with its mappers.

The Flutter client mirrors this in four layers. `lib/domain/` holds plain Dart models and the pure live-event reducer. `lib/data/` holds the API client, mappers from JSON to domain models, request DTOs and repositories. `lib/state/` holds the Riverpod notifiers, and the screens sit on top. A selection's pick is a separate, nullable object (`Pick`, `DayPick`), so a screen cannot show a runner the server withheld. `test/architecture_test.dart` checks the import rules between the layers.

## Data model

The full schema is in `V1__core.sql` to `V6__accounts.sql`. This diagram shows the core relationships.

```mermaid
erDiagram
  venue ||--o{ meeting : hosts
  meeting ||--o{ race : has
  race ||--o{ runner : fields
  horse ||--o{ runner : "runs as"
  jockey |o--o{ runner : rides
  trainer |o--o{ runner : trains
  horse ||--o{ past_run : "form (before race day)"
  runner ||--o{ runner_stat : records
  runner ||--|| runner_price : "current price"
  runner ||--o{ price_tick : "history (monthly partitions)"
  race ||--o{ result : revisions
  result ||--o{ result_place : places
  race ||--o{ dividend : pays
  race ||--o{ selection_run : analysed
  selection_run ||--o{ runner_assessment : scores
  selection_run ||--o{ rule_outcome : rules
  race ||--o{ selection : "top / value / each way"
  selection ||--o| selection_settlement : settles
  app_user ||--o{ blackbook_entry : follows
  app_user ||--o{ alert : receives
  app_user ||--o{ push_subscription : browsers
  app_user ||--o{ spring_session : sessions
  app_user ||--o| subscription : pays
```

- **Hot and cold prices.** `runner_price` is one small row per runner, the current price. `price_tick` keeps history only when a price changes, range-partitioned by month, with a BRIN index on time.
- **Indexes follow the queries.** Examples: `race (start_time) WHERE status = 'open'` for polling, `blackbook_entry (subject_type, subject_id)` for alert fan-out, a partial index on unread alerts, and prefix indexes on horse, jockey and trainer names for search. A new query ships with its index, checked with `EXPLAIN ANALYZE`.
- **Integrity in the database.** Foreign keys, uniques and `CHECK`s on every table. `src/test/resources/db/invariants.sql` proves, as the app role, that bad rows are rejected and that the role cannot reach what it shouldn't.

## Security

```mermaid
flowchart LR
  B[Browser] -->|HttpOnly SameSite=Lax session cookie<br/>+ X-XSRF-TOKEN on changes| S[Spring Security]
  S -->|caller = @AuthenticationPrincipal Account<br/>every query scoped by its id| API[Controllers]
  API -->|arion_app: SELECT + column-level writes| DB[(PostgreSQL)]
  OWN[arion_owner: migrations,<br/>set_role] --> DB
  MLR[arion_ml: reads ml_training_set only] --> DB
```

- **Accounts.**
  - Passwords are hashed with Argon2id, at most 4 at a time.
  - Sign-in is throttled per account (5 failures in 15 minutes) and per address (30 attempts).
  - A wrong password and an unknown email get the same answer, in the same time.
  - Signing in rotates both the session id and the CSRF token.
  - Changing the password ends every other session.
- **Least privilege in the database.** The app role cannot delete races, rewrite selections, forge events or grant roles. `arion.set_role` is owner-only and signs the client out (`./scripts/local.sh role EMAIL ADMIN`).
- **The page.** A strict Content-Security-Policy lets only Arion's own files run and connect. The web build is self-contained (`--no-web-resources-cdn`), and WebAssembly is the only relaxation. Further headers: `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: same-origin`, and a Permissions-Policy that turns off the camera, microphone, location and payments.
- **Payments.** Card details stay on Stripe's pages; Arion stores only the customer and subscription ids, status and period end. The webhook is the one unauthenticated write: it is exempt from CSRF and needs no session, but its HMAC signature must verify within five minutes, each event is applied once (`stripe_event`), and the status applied is the one Stripe reports when asked, never the event body's. Stripe keys come only from the environment.
- **Paid fields never leave the server.** Responses for free clients carry teasers (`locked: true`, no runner, price, probability or reasons), and so do live `selection_published` frames and their Last-Event-ID replay; the mapper refuses a teaser that carries its pick.
- **Licensed data.** Form-guide content is licensed. Arion stores figures and records, and never republishes raw comments or form text.

## Performance budget

| Path | Budget, as measured |
|---|---|
| Race card read | Nine indexed statements in one read-only snapshot: about 3 ms end to end warm, 11 KB; unchanged cards revalidate as 304 via ETag |
| Polling | One indexed "due" query per tick, fetches on a 4-thread pool under one rate limit |
| Writes | `batchUpdate` with change detection, one transaction per race |
| Live fan-out | One frame per event for all subscribers; bounded queues everywhere |
| Web app | Release build served gzip-compressed, revalidated on every load; rebuilds narrowed with `select`; live and animated widgets behind `RepaintBoundary` |
| Timeouts | Hikari 3 s, JDBC 5 s, Ladbrokes 10 s × 3, model 2 s, push 10 s, client requests 8 s |

## Running and checking

```sh
export PG_BIN=/path/to/postgresql/bin
./scripts/local.sh check     # everything CI runs
./scripts/local.sh dev       # http://127.0.0.1:8180, live Ladbrokes schedule, rebuilds the web app if needed
```

CI (`.github/workflows/verify.yml`) runs three jobs:
- **Backend:** formatting, SQL invariants, every Java test including the database and HTTP tests, and a backup-restore check, on PostgreSQL 16.
- **ML:** the model's unit and service contract tests.
- **Web:** formatting, analysis, widget tests at four widths, and a release build.

## Known limits

- **Membership changes and open streams.** A live stream is opened as either a member's or a free client's. The app reconnects as soon as it learns of a change, but a stream held open by a lapsed member keeps full selections until it reconnects (at most 30 minutes).

- **One node.** The login throttle is in memory, and live delivery fans out from the single JVM that holds the `LISTEN` connection. Running several nodes would need a shared throttle and a broadcast between nodes. The event table already makes replay node-independent.
- **History prices.** Backfill learns from final prices, not the price at the cutoff.
- **Jockey changes.** Booking a different jockey onto a runner raises no alert.
- **Push on devices.** The browser side is built but not yet verified on a real phone.
