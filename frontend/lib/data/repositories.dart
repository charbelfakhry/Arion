import 'dart:convert';

import '../domain/client.dart';
import '../domain/live.dart';
import '../domain/racing.dart';
import 'api.dart';
import 'browser.dart' as browser;
import 'client_mapper.dart';
import 'json.dart';
import 'live_mapper.dart';
import 'racing_mapper.dart';
import 'requests.dart';

/// The only network I/O in the app. Each repository sends typed requests
/// (`requests.dart`) and returns domain models built by the mappers; nothing
/// above this layer sees JSON.

String _day(DateTime d) =>
    '${d.year.toString().padLeft(4, '0')}-'
    '${d.month.toString().padLeft(2, '0')}-'
    '${d.day.toString().padLeft(2, '0')}';

class RacingRepository {
  const RacingRepository(this._api);
  final Api _api;

  Future<List<Meeting>> meetings(DateTime day) async => decodeList(
    await _api.get('/meetings', query: {'date': _day(day)}),
    RacingMapper.meeting,
  );

  Future<RaceCard> card(String raceId) async =>
      RacingMapper.raceCard(J.decode(await _api.get('/races/$raceId')));

  Future<SpeedMap> speedMap(String raceId) async => RacingMapper.speedMap(
    J.decode(await _api.get('/races/$raceId/speedmap')),
  );

  Future<SelectionDay> selections(DateTime day) async =>
      RacingMapper.selectionDay(
        J.decode(await _api.get('/selections', query: {'date': _day(day)})),
      );

  Future<List<DayResult>> results(DateTime day) async => decodeList(
    await _api.get('/results', query: {'date': _day(day)}),
    RacingMapper.dayResult,
  );
}

class AccountRepository {
  const AccountRepository(this._api);
  final Api _api;

  /// The signed-in client, or null when there is no session.
  Future<Profile?> me() async {
    try {
      return ClientMapper.profile(J.decode(await _api.get('/me')));
    } on ApiException catch (e) {
      if (e.signedOut) return null;
      rethrow;
    }
  }

  Future<Profile> signIn(SignInRequest request) async =>
      ClientMapper.profile(J.decode(await _api.post('/auth/login', request)));

  Future<Profile> register(RegisterRequest request) async =>
      ClientMapper.profile(
        J.decode(await _api.post('/auth/register', request)),
      );

  Future<void> signOut() => _api.post('/auth/logout');

  Future<Profile> update(ProfileChange change) async =>
      ClientMapper.profile(J.decode(await _api.patch('/me', change)));

  Future<void> changePassword(PasswordChange change) =>
      _api.post('/me/password', change);

  Future<void> close(PasswordConfirm confirm) => _api.delete('/me', confirm);
}

class BlackbookRepository {
  const BlackbookRepository(this._api);
  final Api _api;

  Future<List<BlackbookEntry>> list() async =>
      decodeList(await _api.get('/blackbook'), ClientMapper.blackbookEntry);

  Future<List<SearchHit>> search(SubjectType type, String q) async =>
      decodeList(
        await _api.get('/blackbook/search', query: {'type': type.name, 'q': q}),
        ClientMapper.searchHit,
      );

  Future<BlackbookEntry> follow(FollowRequest request) async =>
      ClientMapper.blackbookEntry(
        J.decode(await _api.post('/blackbook', request)),
      );

  Future<BlackbookEntry> update(int id, EntryChange change) async =>
      ClientMapper.blackbookEntry(
        J.decode(await _api.patch('/blackbook/$id', change)),
      );

  Future<void> unfollow(int id) => _api.delete('/blackbook/$id');
}

class AlertRepository {
  const AlertRepository(this._api);
  final Api _api;

  Future<AlertPage> page({int before = 0, int limit = 30}) async =>
      ClientMapper.alertPage(
        J.decode(
          await _api.get(
            '/alerts',
            query: {'before': '$before', 'limit': '$limit'},
          ),
        ),
      );

  /// Marks alerts read; returns the unread count.
  Future<int> markRead(MarkRead request) async =>
      J.decode(await _api.post('/alerts/read', request)).integer('unread');
}

/// Browser push: the browser's subscription and its registration with Arion.
class PushRepository {
  const PushRepository(this._api);
  final Api _api;

  Future<PushState> state() => browser.pushState();

  /// Asks permission, subscribes this browser and registers it. Returns the
  /// resulting state, which is [PushState.blocked] if refused.
  Future<PushState> enable() async {
    final key = J.decode(await _api.get('/push/key')).str('publicKey');
    final sub = await browser.subscribePush(key);
    if (sub == null) return browser.pushState();
    final json = jsonDecode(sub);
    if (json is! Map<String, Object?>) {
      throw const FormatException('push subscription: expected an object');
    }
    await _api.post('/push/subscriptions', PushSubscriptionRequest(json));
    return PushState.on;
  }

  /// Unsubscribes this browser and forgets it on the server. Call while still
  /// signed in: the server side needs the session.
  Future<void> disable() async {
    final endpoint = await browser.unsubscribePush();
    if (endpoint != null) {
      await _api.delete('/push/subscriptions', PushEndpoint(endpoint));
    }
  }

  /// Unsubscribes this browser only, when the server has already forgotten
  /// it (the account was closed).
  Future<void> forgetBrowser() async {
    await browser.unsubscribePush();
  }
}

/// Membership and payments (`/billing`). Paying happens on Stripe's own pages:
/// the app asks the server for a page and leaves for it.
class BillingRepository {
  const BillingRepository(this._api, this._navigate);
  final Api _api;
  final void Function(Uri url) _navigate;

  Future<Membership> status() async =>
      ClientMapper.membership(J.decode(await _api.get('/billing')));

  /// Opens Stripe's Checkout for the subscription.
  Future<void> checkout() async => _navigate(
    ClientMapper.redirect(J.decode(await _api.post('/billing/checkout'))),
  );

  /// Opens Stripe's billing portal: card, invoices, cancelling.
  Future<void> portal() async => _navigate(
    ClientMapper.redirect(J.decode(await _api.post('/billing/portal'))),
  );

  /// Drops Checkout's success marker from the address bar.
  void forgetCheckoutReturn() => browser.forgetCheckoutReturn();
}

class AdminRepository {
  const AdminRepository(this._api);
  final Api _api;

  Future<Health> health() async =>
      ClientMapper.health(J.decode(await _api.get('/admin/health')));
}

/// An open live connection, as typed events. [close] ends it.
class LiveConnection {
  const LiveConnection(this.events, this.connected, this.close);
  final Stream<LiveEvent> events;

  /// Each change of state: true when up, false while reconnecting.
  final Stream<bool> connected;
  final void Function() close;
}

/// The live stream (`/api/v1/stream`): the client's alerts, plus [races].
class LiveRepository {
  const LiveRepository(this._open);
  final browser.LiveSource Function(String url) _open;

  LiveConnection open(Set<String> races) {
    final source = _open(
      races.isEmpty
          ? '/api/v1/stream'
          : '/api/v1/stream?races=${races.join(',')}',
    );
    return LiveConnection(
      source.frames.expand((f) {
        try {
          return [LiveMapper.event(f)];
        } on FormatException {
          // A frame this build does not understand; the next snapshot
          // covers it.
          return const <LiveEvent>[];
        }
      }),
      source.connected,
      source.close,
    );
  }
}
