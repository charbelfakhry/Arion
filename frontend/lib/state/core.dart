import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:http/http.dart' as http;

import '../data/api.dart';
import '../data/browser.dart' as browser;
import '../data/live_mapper.dart';
import '../data/repositories.dart';
import 'session.dart';

/// Wiring, the composition root: the HTTP client, the API, the browser, the
/// repositories and the clock. The only state file that builds data-layer
/// plumbing; the rest use repositories. Tests override [httpClientProvider],
/// [liveOpenerProvider], [navigatorProvider], [checkoutReturnProvider] and
/// [nowProvider].

final httpClientProvider = Provider<http.Client>((ref) {
  final client = http.Client();
  ref.onDispose(client.close);
  return client;
});

final apiProvider = Provider<Api>(
  (ref) => Api(
    ref.watch(httpClientProvider),
    csrfToken: () => browser.readCookie('XSRF-TOKEN'),
    onSignedOut: () => ref.read(sessionProvider.notifier).sessionEnded(),
  ),
);

/// Opens a live connection; tests override it with a fake source.
final liveOpenerProvider = Provider<browser.LiveSource Function(String url)>(
  (ref) =>
      (url) => browser.openLive(url, LiveMapper.streamKinds),
);

final liveRepositoryProvider = Provider(
  (ref) => LiveRepository(ref.watch(liveOpenerProvider)),
);
final racingRepositoryProvider = Provider(
  (ref) => RacingRepository(ref.watch(apiProvider)),
);
final accountRepositoryProvider = Provider(
  (ref) => AccountRepository(ref.watch(apiProvider)),
);
final blackbookRepositoryProvider = Provider(
  (ref) => BlackbookRepository(ref.watch(apiProvider)),
);
final alertRepositoryProvider = Provider(
  (ref) => AlertRepository(ref.watch(apiProvider)),
);
final pushRepositoryProvider = Provider(
  (ref) => PushRepository(ref.watch(apiProvider)),
);

/// Leaves the app for a payment page; tests override it to record the URL.
final navigatorProvider = Provider<void Function(Uri url)>(
  (ref) => browser.navigate,
);

/// True from Stripe's redirect after a successful Checkout until the payment
/// is confirmed (or given up on).
final checkoutReturnProvider = StateProvider<bool>(
  (ref) => browser.returnedFromCheckout(),
);

final billingRepositoryProvider = Provider(
  (ref) =>
      BillingRepository(ref.watch(apiProvider), ref.watch(navigatorProvider)),
);
final adminRepositoryProvider = Provider(
  (ref) => AdminRepository(ref.watch(apiProvider)),
);

/// Ticks once a second for countdowns; only the chips that show one watch it.
final nowProvider = StreamProvider.autoDispose<DateTime>((ref) async* {
  yield DateTime.now();
  yield* Stream.periodic(const Duration(seconds: 1), (_) => DateTime.now());
});

/// The race day being viewed on Today, Selections and Results.
final dayProvider = StateProvider<DateTime>((ref) {
  final now = DateTime.now();
  return DateTime(now.year, now.month, now.day);
});
