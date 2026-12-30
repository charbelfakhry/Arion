import 'dart:convert';

import 'package:arion/app.dart';
import 'package:arion/state/providers.dart';
import 'package:arion/race/speed_map.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;

import 'fixtures.dart';

Future<void> boot(
  WidgetTester t,
  FakeServer server,
  FakeLive live, {
  Size size = const Size(390, 844),
  List<Uri>? navigated,
  bool returnedFromCheckout = false,
}) async {
  t.view.physicalSize = size;
  t.view.devicePixelRatio = 1;
  addTearDown(t.view.reset);
  final now = DateTime.now();
  await t.pumpWidget(
    ProviderScope(
      overrides: [
        httpClientProvider.overrideWithValue(server.client),
        liveOpenerProvider.overrideWithValue(live.open),
        nowProvider.overrideWith((ref) => Stream.value(now)),
        navigatorProvider.overrideWithValue(
          navigated == null ? (_) {} : navigated.add,
        ),
        checkoutReturnProvider.overrideWith((ref) => returnedFromCheckout),
      ],
      child: const ArionApp(),
    ),
  );
  await t.pumpAndSettle();
}

Future<void> openRace(WidgetTester t) async {
  await t.tap(find.text('R4').last);
  await t.pumpAndSettle();
  // Let the live race set settle and the connection reopen.
  await t.pump(const Duration(milliseconds: 400));
  await t.pumpAndSettle();
}

Future<void> openAccount(WidgetTester t) async {
  final icon = find.byTooltip('Account');
  await t.tap(icon.evaluate().isNotEmpty ? icon : find.text('Account').last);
  await t.pumpAndSettle();
}

/// The analysis is a tab on narrow screens and beside the card on wide ones.
Future<void> showAnalysis(WidgetTester t) async {
  final tab = find.text('Analysis');
  if (tab.evaluate().isNotEmpty) {
    await t.tap(tab.last);
    await t.pumpAndSettle();
  }
}

Map<String, Object?> priceEvent(int id, double to) => {
  'id': id,
  'kind': 'price_moved',
  'raceId': raceId,
  'runnerId': r1,
  'at': DateTime.now().toUtc().toIso8601String(),
  'data': {'from': 3.4, 'to': to, 'place': 1.5},
};

void main() {
  testWidgets('a visitor signs in and lands on race day', (t) async {
    final server = FakeServer(signedIn: false);
    server.routes['POST /api/v1/auth/login'] = (req) {
      final body = jsonDecode(req.body) as Map<String, Object?>;
      expect(body, {
        'email': 'client@example.com',
        'password': 'correct horse',
      });
      server.signedIn = true;
      return profileJson();
    };
    await boot(t, server, FakeLive());
    expect(find.text('Welcome back'), findsOneWidget);

    await t.enterText(find.byType(TextFormField).at(0), 'client@example.com');
    await t.enterText(find.byType(TextFormField).at(1), 'correct horse');
    await t.tap(find.text('Sign in'));
    await t.pumpAndSettle();

    expect(find.text('Race day'), findsOneWidget);
    expect(find.text('Flemington'), findsWidgets);
    expect(server.count('GET', '/api/v1/auth/csrf'), 1);
  });

  testWidgets('a wrong password is explained, not thrown', (t) async {
    final server = FakeServer(signedIn: false);
    server.routes['POST /api/v1/auth/login'] = (_) =>
        http.Response(jsonEncode({'detail': 'wrong email or password'}), 401);
    await boot(t, server, FakeLive());
    await t.enterText(find.byType(TextFormField).at(0), 'client@example.com');
    await t.enterText(find.byType(TextFormField).at(1), 'nope');
    await t.tap(find.text('Sign in'));
    await t.pumpAndSettle();
    expect(find.text('Wrong email or password'), findsOneWidget);
  });

  testWidgets('a race card follows live prices and flashes the change', (
    t,
  ) async {
    final server = FakeServer();
    final live = FakeLive();
    await boot(t, server, live);
    expect(live.urls.first, '/api/v1/stream');

    await openRace(t);
    expect(find.text('Turf Signal'), findsWidgets);
    expect(find.text(r'$3.40'), findsOneWidget);
    expect(live.urls.last, '/api/v1/stream?races=$raceId');

    live.up();
    live.emit('price_moved', priceEvent(1, 3.1));
    live.emit('price_moved', priceEvent(2, 3.0));
    await t.pump(const Duration(milliseconds: 150));
    await t.pump();
    expect(find.text(r'$3.00'), findsOneWidget);
    expect(find.byIcon(Icons.arrow_downward), findsOneWidget);
    expect(find.text('Live'), findsOneWidget);
    await t.pumpAndSettle();
    expect(find.byIcon(Icons.arrow_downward), findsNothing);

    // A replay of an applied event changes nothing.
    live.emit('price_moved', priceEvent(2, 8.0));
    await t.pump(const Duration(milliseconds: 150));
    expect(find.text(r'$3.00'), findsOneWidget);

    // A result cannot be patched: the card is fetched again.
    final fetches = server.count('GET', '/api/v1/races/$raceId');
    live.emit('result_posted', {
      ...priceEvent(3, 0),
      'kind': 'result_posted',
      'runnerId': null,
      'data': {'revision': 1, 'status': 'interim', 'places': <Object>[]},
    });
    await t.pump(const Duration(milliseconds: 150));
    await t.pumpAndSettle();
    expect(server.count('GET', '/api/v1/races/$raceId'), fetches + 1);
  });

  testWidgets('following a runner from the card posts to the blackbook', (
    t,
  ) async {
    final server = FakeServer();
    Map<String, Object?>? posted;
    server.routes['POST /api/v1/blackbook'] = (req) {
      posted = jsonDecode(req.body) as Map<String, Object?>;
      return {
        'id': 1,
        'type': 'jockey',
        'subjectId': 202,
        'name': 'Jockey 2',
        'note': null,
        'alerts': {
          'entry': true,
          'scratch': true,
          'firming': true,
          'jump': false,
          'result': true,
        },
        'createdAt': '2026-12-30T00:00:00Z',
        'next': null,
      };
    };
    await boot(t, server, FakeLive());
    await openRace(t);
    await t.tap(find.text('Amber Rail'));
    await t.pumpAndSettle();
    await t.tap(find.widgetWithText(OutlinedButton, 'Follow').at(1));
    await t.pumpAndSettle();
    expect(posted, {'type': 'jockey', 'subjectId': 202});
    expect(find.text('Following'), findsOneWidget);
  });

  testWidgets('a live alert is announced and counted', (t) async {
    final server = FakeServer();
    final live = FakeLive();
    await boot(t, server, live);
    expect(find.text('1'), findsOneWidget); // unread badge

    live.emit('alert', {
      'id': 10,
      'kind': 'scratch',
      'raceId': raceId,
      'runnerId': r3,
      'title': 'Slate Night scratched',
      'body': 'Flemington R4',
      'createdAt': DateTime.now().toUtc().toIso8601String(),
      'url': '/races/$raceId',
    });
    await t.pump();
    await t.pump(const Duration(milliseconds: 500));
    expect(find.text('Slate Night scratched'), findsOneWidget);
    expect(find.text('2'), findsOneWidget);
  });

  testWidgets('the speed map settles at once when motion is reduced', (
    t,
  ) async {
    final server = FakeServer();
    await boot(t, server, FakeLive(), size: const Size(1280, 900));
    final root = find.byType(MaterialApp);
    t.platformDispatcher.accessibilityFeaturesTestValue =
        const FakeAccessibilityFeatures(disableAnimations: true);
    addTearDown(t.platformDispatcher.clearAccessibilityFeaturesTestValue);
    expect(root, findsOneWidget);
    await openRace(t);
    await t.pump();
    final paint = t.widget<CustomPaint>(
      find.byWidgetPredicate(
        (w) => w is CustomPaint && w.painter is SpeedMapPainter,
      ),
    );
    expect((paint.painter! as SpeedMapPainter).progress.value, 1);
    expect(find.text('Genuine pace'), findsOneWidget);
    expect(find.text('No estimate: #2'), findsOneWidget);
  });

  testWidgets('a free client sees teasers and leaves for Checkout to unlock', (
    t,
  ) async {
    final server = FakeServer(premium: false);
    server.routes['POST /api/v1/billing/checkout'] = (_) => {
      'url': 'https://checkout.stripe.test/c1',
    };
    final navigated = <Uri>[];
    await boot(t, server, FakeLive(), navigated: navigated);
    await openRace(t);
    await showAnalysis(t);

    expect(find.text('Runner and reasons for members'), findsOneWidget);
    expect(find.text('High confidence'), findsOneWidget);
    expect(find.textContaining('Fastest recent figure'), findsNothing);
    expect(find.text('Rules'), findsNothing);

    await t.tap(find.text('Unlock selections'));
    await t.pumpAndSettle();
    expect(server.count('POST', '/api/v1/billing/checkout'), 1);
    expect(navigated, [Uri.parse('https://checkout.stripe.test/c1')]);
  });

  testWidgets(
    'a free client\'s selection list keeps the record, not the runners',
    (t) async {
      final server = FakeServer(premium: false);
      await boot(t, server, FakeLive());
      await t.tap(find.text('Selections').last);
      await t.pumpAndSettle();

      expect(find.text('Runner for members'), findsOneWidget);
      expect(find.text('See today’s runners'), findsOneWidget);
      expect(find.text('Turf Signal'), findsNothing);
      expect(find.textContaining('Won'), findsWidgets);
    },
  );

  testWidgets('back from Checkout, the payment is confirmed and the stream '
      'reopens with full selections', (t) async {
    final server = FakeServer(premium: false);
    final live = FakeLive();
    await boot(t, server, live, returnedFromCheckout: true);
    await openAccount(t);
    expect(
      find.text('Thanks! Confirming your payment with Stripe…'),
      findsOneWidget,
    );
    expect(find.text('Become a member'), findsNothing);
    final opened = live.urls.length;

    // Stripe's webhook lands on the server.
    server.premium = true;
    await t.pump(const Duration(seconds: 2));
    await t.pumpAndSettle();

    expect(find.text('Member'), findsOneWidget);
    expect(find.textContaining('Renews on 30 Jan 2027'), findsOneWidget);
    expect(find.text('Manage billing'), findsOneWidget);
    // The profile learnt of it, so the live connection was replaced.
    expect(server.count('GET', '/api/v1/me'), greaterThanOrEqualTo(2));
    expect(live.urls.length, greaterThan(opened));
    expect(live.closed, greaterThan(0));
  });

  testWidgets('a member manages billing on Stripe\'s portal', (t) async {
    final server = FakeServer();
    server.routes['POST /api/v1/billing/portal'] = (_) => {
      'url': 'https://billing.stripe.test/p1',
    };
    final navigated = <Uri>[];
    await boot(t, server, FakeLive(), navigated: navigated);
    await openAccount(t);
    expect(find.text('Member'), findsOneWidget);
    expect(find.text('Become a member'), findsNothing);
    await t.tap(find.text('Manage billing'));
    await t.pumpAndSettle();
    expect(navigated, [Uri.parse('https://billing.stripe.test/p1')]);
  });

  testWidgets('selection alerts are for members', (t) async {
    await boot(t, FakeServer(premium: false), FakeLive());
    await openAccount(t);
    final toggle = t.widget<SwitchListTile>(
      find.widgetWithText(SwitchListTile, 'Selection alerts'),
    );
    expect(toggle.onChanged, isNull);
    expect(toggle.value, isFalse);
  });

  for (final size in const [
    Size(320, 640),
    Size(390, 844),
    Size(860, 1000),
    Size(1440, 900),
  ]) {
    testWidgets('every screen lays out at ${size.width.toInt()} px', (t) async {
      final server = FakeServer(admin: true);
      await boot(t, server, FakeLive(), size: size);
      expect(find.text('Race day'), findsOneWidget);
      await openRace(t);
      expect(find.text('Turf Signal'), findsWidgets);
      if (size.width >= 850) {
        expect(find.text('Speed map'), findsOneWidget);
        expect(find.text('TOP PICK'), findsOneWidget);
      } else {
        await t.tap(find.text('Map'));
        await t.pumpAndSettle();
        expect(find.text('Speed map'), findsOneWidget);
        await t.tap(find.text('Analysis'));
        await t.pumpAndSettle();
        expect(find.text('TOP PICK'), findsOneWidget);
      }
      await t.pageBack();
      await t.pumpAndSettle();
      for (final section in ['Selections', 'Results', 'Blackbook', 'Alerts']) {
        await t.tap(find.text(section).last);
        await t.pumpAndSettle();
      }
      expect(find.text('Turf Signal is firming'), findsOneWidget);
      await openAccount(t);
      expect(find.text('MEMBERSHIP'), findsOneWidget);
    });

    testWidgets(
      'a free client\'s screens lay out at ${size.width.toInt()} px',
      (t) async {
        final server = FakeServer(premium: false);
        await boot(t, server, FakeLive(), size: size);
        await openRace(t);
        await showAnalysis(t);
        expect(find.text('Unlock selections'), findsOneWidget);
        await t.pageBack();
        await t.pumpAndSettle();
        await t.tap(find.text('Selections').last);
        await t.pumpAndSettle();
        // Below the unlock notice on a small screen: scroll to it.
        await t.scrollUntilVisible(
          find.text('Runner for members'),
          200,
          scrollable: find.byType(Scrollable).last,
        );
        expect(find.text('Runner for members'), findsOneWidget);
        await openAccount(t);
        expect(find.text('Become a member'), findsOneWidget);
      },
    );
  }
}
