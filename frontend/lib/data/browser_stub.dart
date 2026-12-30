import 'browser_types.dart';

export 'browser_types.dart';

String? readCookie(String name) => null;

void navigate(Uri url) {}

bool returnedFromCheckout() => false;

void forgetCheckoutReturn() {}

LiveSource openLive(String url, List<String> events) => _Silent();

Future<PushState> pushState() async => PushState.unsupported;

/// Subscribes this browser; returns `PushSubscription.toJSON()` as JSON text.
Future<String?> subscribePush(String vapidKey) async => null;

/// Unsubscribes this browser; returns the endpoint it had, if any.
Future<String?> unsubscribePush() async => null;

class _Silent implements LiveSource {
  @override
  Stream<LiveFrame> get frames => const Stream.empty();
  @override
  Stream<bool> get connected => const Stream.empty();
  @override
  void close() {}
}
