# Arion frontend: CLAUDE.md

Flutter Web (Flutter 3.47.5, Dart ≥3.10), with state in Riverpod 2 and HTTP through `package:http`. Browser APIs come from `package:web`, `dart:js_interop`. The release build is served by the Spring Boot backend from the same origin, so API calls use relative `/api/v1/...` paths.

## Commands

```sh
flutter pub get --enforce-lockfile
dart format lib test                       # run before finishing
flutter analyze --no-pub                   # must be clean (flutter_lints)
flutter test --no-pub
flutter build web --release --no-web-resources-cdn   # what the launcher and CI serve
```

## Structure

| Layer | Path | Owns |
|---|---|---|
| Domain | `lib/domain/` | Plain Dart, no Flutter and no JSON: immutable models with display rules as getters (`racing.dart` exports the race-day models: `racing_terms`, `runner`, `race_card`, `race_day`, `speed_map`; and `client.dart`), typed live events and the pure `applyEvents` reducer (`live.dart`), and `ApiException` (`errors.dart`) |
| Data | `lib/data/` | All I/O. `api.dart` (the one HTTP client: 8 s timeout, CSRF echo), `json.dart` (the checked reader `J`), **mappers** from API JSON to domain models (`racing_mapper.dart`, `client_mapper.dart`, `live_mapper.dart`), **request DTOs** (`requests.dart`, mirroring the server's), **repositories** (`repositories.dart`, the only network I/O), and the browser boundary `browser.dart` (web `browser_web.dart`, stub `browser_stub.dart`: cookies, EventSource, push) |
| State | `lib/state/` | Riverpod providers and notifiers over the repositories, one file per feature (`session`, `race_day`, `live`, `alerts`, `blackbook`, `account`, `billing`), wired in `core.dart`. Screens import the barrel `state/providers.dart` |
| Presentation | `lib/style/tokens.dart` | Design tokens and the theme: `Palette`, `Typo` (Space Grotesk, tabular figures), `Space`, `Radii`, `Motion`, `Layout` (850 px breakpoint, `inset`). **The only place** colours and text styles are defined |
| | `lib/common/` | Shared widgets (`ArionMark`, `Panel`, `Tag`, `Sparkline`, `ProbabilityBar`, `AsyncBody`, `PageWidth`), `race_bits.dart` (`Countdown`, `DayPicker`, `Saddlecloth`) and pure `format.dart` |
| | `lib/<feature>/` | One folder per screen: `today/`, `race/` (`race_screen`, `runner_row` with `PriceFlash`, `speed_map` with the pure `layoutSpeedMap`, `analysis_panel`, `selection_card`, `result_panel`, `follow_sheet`), `selections/`, `results/`, `blackbook/`, `alerts/`, `account/`, `admin/` |
| | `lib/app.dart`, `lib/navigation.dart` | Routes (hash URLs: `/`, `/selections`, …, `/races/<id>`), the sign-in gate, the shell (bottom bar or rail) and alert toasts |
| | `web/push-sw.js` | The web-push service worker, and the only one: `web/flutter_bootstrap.js` leaves out Flutter's deprecated worker, which would unregister it |

`test/architecture_test.dart` enforces the layering. The domain imports no package, `dart:convert`, data or state. Data never imports state or screens. State outside `core.dart` imports only repositories and requests from data. Screens import only domain and state, and never name a repository provider.

The build must be self-contained: the backend's Content-Security-Policy allows only same-origin scripts, fonts and connections, so CanvasKit comes from the build (`--no-web-resources-cdn`), the font is bundled, and `web/` has no inline scripts (`loading.js` holds the first-frame hook). `./scripts/local.sh dev` rebuilds it when `lib/`, `web/`, `assets/` or the pubspec change.

As a file passes about 400 lines, split it by feature into focused widget files rather than adding more private widgets.

## Architecture rules

**Use a one-way data flow: repository → notifier/provider → widget, the same layering as the backend.**
- Only repositories do I/O. They send request DTOs from `requests.dart` (never hand-built maps) and return domain models built by a mapper. Widgets never call `http` or `EventSource`, and never read a repository provider: anything that changes data is a notifier method (`Session.changePassword`, `PushSettings.enable`, `BlackbookActions.follow`).
- Expose data through providers. Use `FutureProvider` for one-shot loads, and `.autoDispose.family` for per-id data such as a race card, so that leaving a screen frees it. Inject dependencies through providers so tests can override them.
- Keep transformation logic pure and top-level, such as a stream-patch reducer, so it can be unit-tested without widgets.

**Models and mappers.**
- Domain models are immutable classes with `final` fields and no JSON code. Parse JSON once, in a `*Mapper` (`RacingMapper.raceCard(J j)`), at the boundary. Widgets never index into `Map<String, dynamic>`.
- Mapper field names follow the server's DTOs (`backend/.../<feature>/<Feature>Dto.java`), which are the wire contract; change both together. `test/contract_test.dart` parses real server responses from `../contract/` with every mapper: when the server's shape changes on purpose, it re-records them (`./scripts/local.sh contract`) and this test shows what to update.
- Validate server invariants when parsing and throw `FormatException` on bad shapes. Never render partially valid data silently.
- Put derived display values on the model as getters (`percent`, `fair`, `result`), not inline in `build`.

**Widgets.**
- Prefer small `StatelessWidget`/`ConsumerWidget` classes over helper methods that return `Widget`, because classes rebuild independently and can be `const`.
- Keep local UI state (selected tab, scroll) in `State`. Shared or async state lives in Riverpod. Don't mirror provider data into `setState`.
- Always dispose controllers, subscriptions and stream sources (`dispose`, `ref.onDispose`, `onCancel`). Check `mounted` before calling `setState` after an `await` or in a stream callback.
- Handle all three async states (loading, error, data) explicitly with `AsyncValue.when`. Error UI must offer a retry path.
- Use colours and text styles only from `style/tokens.dart`, with no raw `Color(0x...)` in screens. Use `MediaQuery.sizeOf(context)` for responsiveness (the breakpoint is 850 px).

**Paid features.**
- The server decides what a client may see. A selection's pick is a nullable object (`Selection.pick`, `DaySelection.pick`): render the teaser when it is null, and never fill it in from elsewhere (a runner's flags, a live frame). The mapper refuses a teaser that carries a pick.
- `isPremiumProvider` comes from the profile. Race cards, the selections list and the live connection watch it, so a new membership reloads them.
- Paying happens on Stripe's pages: `MembershipNotifier.upgrade` / `manage` ask the server for the URL and leave through `navigatorProvider`. After Checkout the app asks a bounded number of times whether the webhook has landed; never poll without a bound.

**Network and real-time.**
- Every request has a timeout (currently 8 s). Never add an unbounded retry or polling loop. `EventSource` owns reconnection and `Last-Event-ID`.
- Apply stream patches with a revision check, and when a base is missing require a fresh snapshot rather than guessing. `LiveMapper` turns frames into typed events (`PriceMoved`, `StatusChanged`, …); `applyEvents` skips event ids at or below `RaceCard.lastEventId`, and asks for a reload for anything it cannot describe (a new runner, a result, a selection).
- One live connection per tab (`liveConnectionProvider`, kept open by the shell). A race card registers its race in `liveRacesProvider`. Changes settle for 300 ms before the connection is replaced.
- Animations (price flash, speed-map settle) use implicit or explicit animation controllers sized by the motion tokens, honour `MediaQuery.disableAnimations`, and never animate layout of long lists.

## Performance checklist

- **Use `const` everywhere possible.** Constructors, `EdgeInsets`, `SizedBox`, `Text` and decorations should all be `const` where they can be. The lints help here.
- **Narrow rebuilds.** `ref.watch` only what the widget renders, and use `.select((v) => v.field)` when you need one field of a larger object. Use `ref.read` in callbacks and never in `build`. Push `Consumer` and `setState` down to the smallest subtree that changes.
- **Keep `build` cheap and pure.** Don't parse, sort, filter or format large collections in `build`. Do it in the model or provider, or memoise it. Never start I/O in `build`.
- **Lazy lists.** For long or unbounded lists use `ListView.builder`/`SliverList` with stable `ValueKey(id)` keys. Don't use `Column` + `map().toList()`.
- **Isolate repaints.** Wrap frequently updating widgets (live prices, timers, `CustomPaint` such as the speed map) in `RepaintBoundary`, and make `CustomPainter.shouldRepaint` return `false` unless its inputs changed.
- **Apply stream updates in batches.** Merge a full patch, then emit one state change rather than one per row.
- **Watch web bundle size.** Avoid new dependencies unless they earn their weight in `main.dart.js`. Prefer the SDK and existing packages, and justify any addition to `pubspec.yaml`.
- **Profile before optimising.** Use `flutter run -d chrome --profile` and DevTools (rebuild counts, frame chart), and state what you measured.

## Testing

- Widget tests override providers with `ProviderScope(overrides: [...])`: `httpClientProvider` with `FakeServer.client` (`FakeServer(premium: false)` plays a free client), `liveOpenerProvider` with `FakeLive.open`, `navigatorProvider` to record where payment would go, and `nowProvider` with a fixed stream (`test/fixtures.dart`). Never hit the network in tests.
- `test/app_test.dart` lays out every screen at 320, 390, 860 and 1440 px. An overflow fails it, so keep rows flexible (`Flexible`, ellipsis, `FittedBox` for figures).
- Unit-test pure functions (reducers, mappers, request DTOs, model getters) directly, including malformed-input cases.
- Every behaviour change ships with a test in `test/`.

## Style

- Follow `dart format` output and `flutter_lints`, with no `// ignore:` unless it carries a justification comment.
- Name things in domain terms (`meeting`, `raceCard`, `selection`, `blackbook`). Don't add speculative abstractions such as base classes, generic "managers" or a second state-management library.
- Write user-facing copy in plain Australian English, and use `—` for missing values, consistent with the existing models.
