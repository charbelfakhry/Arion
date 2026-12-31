# Arion backend: CLAUDE.md

Spring Boot 4.1 on Java 17, built with the Maven wrapper. PostgreSQL is accessed through `JdbcTemplate` and plain SQL, with no ORM. Flyway runs the migrations, and Jackson 3 (`tools.jackson.*`) handles JSON. There is no broker and no cache server. Postgres triggers write `domain_event` rows and `pg_notify` in the same transaction as the change, and those rows are the event stream.

## Commands

```sh
./mvnw spotless:apply                       # format (google-java-format, AOSP); run before finishing
./mvnw spotless:check                       # CI gate
./mvnw -Dtest=AnalysisTest test             # pure engine tests, no DB
(cd .. && ./scripts/local.sh test)          # everything: disposable Postgres, SQL invariants, DB tests
(cd .. && ./scripts/local.sh contract)      # re-record contract/ after an intended DTO change
```

DB tests (`FeedRepositoryTest`, `SelectionPipelineTest`, `EventStreamTest`, `AlertFlowTest`, `PushSenderTest`, and `ApiTest`, which runs the real server over HTTP) run only when `ARION_TEST_DB_URL` is set. `local.sh test` sets it against a throwaway database. **Never point it at a real database**, because `TestDatabase.fresh()` truncates.

## Package layout (by feature, not by layer)

| Package | Owns |
|---|---|
| `feed` | Ladbrokes boundary: `LadbrokesClient` (the only HTTP to Ladbrokes, with a rate limit and retries), the pure `LadbrokesMapper` and `FormGuideMapper` (external JSON to `Feed` records), `FeedRepository` (meetings and race events) and `FormRepository` (the form guide: horse identity, past runs, records), both transactional, change-detecting upserts over the pure `FeedValues`, `FetchLogRepository` and `Cadence` (polling intervals) |
| `analysis` | The pure selection engine: `Inputs`, `SpeedFigure`, `Classes`, `Rules`, `Rating`, `Market` and `Engine`. No Spring, no DB, no clock |
| `selection` | `SelectionRepository` (load inputs at the cutoff, persist runs and selections, settle), `SelectionPipeline` (decide, consult the model, re-decide only if it is active) and `ModelClient` (ML service; feature `SCHEMA` shared with `ml/features.py`) |
| `jobs` | Schedules: `RaceJobs` (the daily load, adaptive polling, selection at T−60), `Backfill` and `JobRepository` (due races, the job log) |
| `events` | The event stream: `EventStream` (the one LISTEN reader of `domain_event`, gap-tolerant through `Sequencer`, resumable through `event_cursor`), `EventRepository` (all event SQL, including the stream's own connection), `LiveHub` and `StreamController` (SSE at `/api/v1/stream`, with Last-Event-ID replay) and `Retention` |
| `alerts` | Client alerts: `AlertEngine` (an `EventSink` that turns events into blackbook and selection alerts), `AlertText` (pure wording, dedupe keys, the firming rule), `AlertRepository`, Web Push in `WebPush` (RFC 8291/8292 on the JDK), `PushRepository` and `PushSender`; the inbox in `InboxRepository` and `AlertController` |
| `accounts` | `Security` (the filter chain), `AccountController` (sign-up, sign-in, profile), `PasswordLogin`, `Passwords` (Argon2id, bounded concurrency), `LoginThrottle`, `UserRepository` and the session principal `Account` |
| `racing` | Race-day reads: `RaceDayRepository` (a day's meetings, selections and results) and `RaceCardRepository` (one race card in a snapshot), both returning `RaceRows`, `RacingMapper` (rows to documents, and the speed map from the engine's settling estimates) and `RaceController` |
| `blackbook` | `BlackbookRepository` and `BlackbookController`: follow, edit, unfollow, prefix search |
| `billing` | Stripe subscriptions, a leaf no feature imports: `BillingSettings` (on only when all three Stripe settings are set), `StripeClient` (the only HTTP to Stripe: form-encoded, idempotency keys, 10 s), the pure `StripeMapper` and `WebhookSignature`, `BillingRepository`, `BillingService` (Checkout, portal, webhook; the `AccountClosing` that cancels), `BillingController`, and `Entitlements`, the `PaidAccess` every paid read asks |
| `admin` | `HealthRepository`, `AdminMapper` (including when Arion counts as degraded) and `AdminController` |

Each feature that serves the API has the same four parts:

| Part | Name | Rule |
|---|---|---|
| Repository | `<Name>Repository`, `@Repository` | **The only place SQL runs.** Returns domain records or flat `*Row` records it declares, never JSON or DTOs, and takes domain inputs, never request bodies |
| DTO | records nested in `<Feature>Dto` | Every request and response body. They are the wire contract with the app (`frontend/lib/data/`), pinned by real samples in `contract/`: change one, then `./scripts/local.sh contract` and the app's mappers, in one commit. Whole-number columns map to `int`/`Integer`, `numeric` to `BigDecimal`, so the app sees the same JSON types |
| Mapper | `<Feature>Mapper`, a final class of static methods | Pure: rows to DTOs, request DTOs to repository inputs, plus display rules such as grouping, summaries and URLs. No I/O. Unit-tested in `<Feature>MapperTest` |
| Controller | `<Feature>Controller` | HTTP only: validate, call the repository, map, set status and caching. Returns `ResponseEntity<SomeDto>`, never a `String` of JSON or a `Map` |

`ArchitectureTest` enforces the repository and controller rules, and that no SQL builds JSON for the API. It also fixes which packages each package may use (`ALLOWED`: an acyclic graph; a new package or edge is added there on purpose), and keeps `analysis` free of Spring, JDBC, HTTP and the clock. Features never import `billing`: they learn who has paid from `accounts.Viewer` (or `PaidAccess.paywall()`), and account deletion runs every `accounts.AccountClosing`, both of which billing implements.

`ContractTest` checks every response the app reads against `contract/` (see `contract/README.md`), and `frontend/test/contract_test.dart` parses the same samples, so the two sides cannot drift apart unnoticed.

Put new code in the feature package it belongs to. Don't add `controller/`, `service/` or `repository/` layer packages, or `utils`.

## Design rules

**Keep the domain pure, and put I/O at the edges.**
- Decisions live in static, side-effect-free classes (`analysis.*`, `Cadence`, the mappers). They take explicit inputs and return records. Unit-test them directly.
- Repositories do SQL. Pipelines and jobs orchestrate: fetch, store, load, decide, store. They don't calculate.
- **No network calls inside a DB transaction.** Fetch first, then write in one `TransactionTemplate` block.

**Model with types.** Use records for values, enums for closed sets, `Instant` for time, `LocalDate` for race days (Sydney), and `Optional` only for return values. The engine computes in `double`. Values are rounded and stored as `numeric`, and prices on the wire are `BigDecimal`.

**Keep visibility narrow.** Classes and members are package-private unless another package needs them. Use constructor injection only.

**Database.**
- Schema changes go in a new `db/migration/V<n>__description.sql`. **Never edit an applied migration.**
- Roles (`V4__roles.sql`): `arion_app` has SELECT plus specific INSERT/UPDATE grants. It cannot delete races, rewrite selections or forge events. A new table or written column needs its GRANT in the same migration. `arion_ml` reads only `ml_training_set`.
- Events come only from triggers (`V2__events.sql`). Never insert into `domain_event` from Java. A new kind of change gets a new trigger.
- Events are consumed only through `EventStream` and `EventSink`. A sink runs on the stream thread: it may query, but anything slow or networked (push, SSE writes) goes to a bounded queue. Sinks must be idempotent, because events can be replayed after a restart. Alerts get this from their unique `(user_id, dedupe_key)`.
- An alert is only for something about to happen or that just happened. Respect `AlertEngine`'s time windows, so that backfill and replays never notify anyone.
- Upserts compare with `IS DISTINCT FROM`, so an unchanged poll writes nothing and emits nothing. Keep that property: `FeedRepositoryTest.anUnchangedPollWritesNothing` guards it.
- Write SQL as text blocks with `?` binds and fully qualified `arion.` names. Prefer set-based statements and `batchUpdate`.
- `src/test/resources/db/invariants.sql` asserts constraints, triggers and grants as `arion_app`. Extend it with every schema change.

**Data integrity rules for analysis.**
- Inputs are what was knowable at the cutoff. Past runs are always `run_date < race day`; the loader and `FormRepository.saveForm` both enforce this. `SelectionRepository.load(race, cutoff)` takes each runner's latest price at or before the cutoff (Arion's `price_tick` or the bookmaker's reported `price_fluc`) and only the scratchings made by then, so a race loaded after the fact is assessed as it stood, never on its closing price.
- `Backtest` (`./scripts/local.sh backtest`) replays the engine over stored races at the cutoff and settles its picks with `Settlement`, the same rules as `SelectionRepository.settle`; `SelectionPipelineTest` checks the two agree. It writes nothing.
- Published selections are only ever made before the jump (`selection` is insert-only and unique per race and kind). Backfill assesses without publishing.
- Form-guide content is licensed. Store figures and records, and never republish raw comments or form text.

**API and security.**
- Everything under `/api` needs a session, except `GET /auth/csrf`, `POST /auth/login|register` and Stripe's `POST /billing/webhook`, which proves itself by signature instead. `/api/v1/admin/**` needs `ADMIN`. Take the caller from `@AuthenticationPrincipal Account`, or from a `Viewer` parameter when the response depends on whether they have paid, and scope every query by its id: a client must never reach another client's rows.
- Unsafe requests need the CSRF token (double-submit cookie). Don't disable CSRF for an endpoint; the app sends the header. The one exemption is the Stripe webhook (`Security.STRIPE_WEBHOOK`), which no browser calls.
- Roles change only through the owner-only `arion.set_role`. The app role has no INSERT or UPDATE on `app_user.role`.
- Anything that signs a client in goes through `AccountController.establish`, which rotates the session id and the CSRF token.
- Read endpoints return DTOs, with `Cache-Control: private` and ETags; responses about the client alone are `no-store`.
- `Security` sends a strict Content-Security-Policy (`CONTENT_POLICY`: same-origin only, `'wasm-unsafe-eval'` for the Flutter engine, no `'unsafe-eval'`, no frames) and a Permissions-Policy. `ApiTest.everyResponseLocksThePageToArionsOwnFiles` guards both. Loosen them only with a reason in the commit, never with a wildcard.
- Static web files are served `Cache-Control: no-cache` (revalidated by Last-Modified, since Flutter's file names carry no hash) and compressed, wasm included. Never compress `text/event-stream`, because buffering breaks live delivery.
- Validate request bodies with Bean Validation on records, and answer with `ResponseStatusException` (a ProblemDetail). Never echo internals.

**Paid features.**
- What is paid is decided on the server, per response: `PaidAccess.premium(userId)` (backed by the SQL function `arion.is_premium`, the single definition). Handlers get the answer as a `Viewer` parameter (`accounts.Viewers` resolves it once per request); features never call `PaidAccess.premium` themselves, which `ArchitectureTest` checks. Mappers take a `premium` flag and leave paid fields null with `locked: true`; never send a paid field and rely on the app to hide it. The live stream does the same per subscriber (`LiveHub.teaser`), including Last-Event-ID replay.
- A webhook is a hint: verify its signature, skip an event already in `stripe_event`, then fetch the subscription from Stripe and apply that. Never take status from the event body.
- Stripe calls happen outside DB transactions and never on the event-stream thread.

**Configuration.** Each feature's settings are one `@Validated @ConfigurationProperties` record named `<Feature>Settings` (`FeedSettings`, `JobSettings`, `EventSettings`, `PushSettings`, `ModelSettings`, `AccountSettings`, `BillingSettings`), bound from its `arion.<feature>` block in `application.yml`, which reads env vars with safe defaults. Put defaults on the record (`@DefaultValue`) and limits on its components (`@Min`, `@Pattern`, …), so a bad value stops startup instead of failing later; normalise (strip, trailing slashes) in the compact constructor. A feature reads only its own block. `ArchitectureTest` refuses `@Value("${arion.…}")`, and `SettingsTest` binds the shipped `application.yml` and the limits through Spring's binder. Secrets come only from env vars, and are never committed or logged: a record holding one overrides `toString` to mask it.

## Performance checklist

- **Polling** costs one indexed "due" query per tick. Fetches run on the 4-thread `feedExecutor` under one shared token bucket. Never add per-race timers or unbounded queues.
- **Writes** go through `batchUpdate` and change-detecting upserts. One transaction per race.
- **Queries** filter on indexed columns. Add the index in the same migration as the query, and check with `EXPLAIN ANALYZE`.
- **Live delivery** builds each event's frame once for all subscribers. Each subscriber has a 256-frame queue, and a slow client is dropped and resumes with Last-Event-ID, so it never blocks the stream. Alert fan-out first filters the batch down to followed runners with one query.
- **Request reads** are a fixed handful of indexed statements, never one per row: a day of meetings is one, a day of results three, and a race card nine in one read-only snapshot transaction (about 3 ms end to end, warm). Group child rows in the mapper rather than querying per parent. Password hashing runs at most 4 at a time, so a burst of sign-ins cannot exhaust memory.
- **Timeouts are bounded** everywhere: Hikari 3 s, JDBC 5 s, Ladbrokes 10 s with 3 attempts, ML 2 s, push 10 s on 2 workers behind a 5,000-alert queue. Never add an unbounded wait or retry loop.
- **Measure before optimising**, and keep tests green.

## Style

- Comments explain *why* (invariants, safety boundaries), not *what*.
- Use small methods and domain names. Don't add speculative abstractions.
- Every behaviour change ships with a test. Pure logic gets a unit test, and SQL and transactional behaviour get a DB test.
