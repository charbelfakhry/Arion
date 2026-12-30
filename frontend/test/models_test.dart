import 'dart:convert';

import 'package:arion/data/client_mapper.dart';
import 'package:arion/data/json.dart';
import 'package:arion/data/racing_mapper.dart';
import 'package:arion/data/requests.dart';
import 'package:arion/domain/client.dart';
import 'package:arion/domain/racing.dart';
import 'package:flutter_test/flutter_test.dart';

import 'fixtures.dart';

J j(Object? v) => J(jsonDecode(jsonEncode(v)));

void main() {
  group('race card', () {
    test('parses the full shape the server sends', () {
      final c = RacingMapper.raceCard(j(cardJson()));
      expect(c.venue, 'Flemington');
      expect(c.status, RaceStatus.open);
      expect(c.runners, hasLength(3));
      final top = c.runners.first;
      expect(top.followed, {SubjectType.horse});
      expect(top.assessment!.finalProb, 0.32);
      expect(top.assessment!.fairPrice, closeTo(3.125, 1e-9));
      expect(c.selectionFor(r1)!.kind, SelectionKind.top);
      expect(c.analysis!.rules.first.title, 'Speed edge');
      expect(c.analysis!.rules.last.fired, isFalse);
      expect(c.overround, closeTo(1 / 3.4 + 1 / 4.8 + 1 / 9.0, 1e-9));
    });

    test('rejects an unknown status', () {
      expect(
        () => RacingMapper.raceCard(j({...cardJson(), 'status': 'paused'})),
        throwsFormatException,
      );
    });

    test('rejects a selection for a runner not in the field', () {
      final bad = cardJson();
      (bad['selections'] as List).first['runnerId'] = 'nobody';
      expect(() => RacingMapper.raceCard(j(bad)), throwsFormatException);
    });

    test('rejects a wrongly typed field and names its path', () {
      final bad = cardJson();
      (bad['runners'] as List).first['number'] = 'one';
      expect(
        () => RacingMapper.raceCard(j(bad)),
        throwsA(
          isA<FormatException>().having(
            (e) => e.message,
            'message',
            contains(r'$.runners[0].number'),
          ),
        ),
      );
    });
  });

  group('price', () {
    test('movement is the change from the open; negative is firming', () {
      expect(const Price(win: 3, open: 4).movement, closeTo(-0.25, 1e-9));
      expect(const Price(win: 3).movement, isNull);
    });

    test('a new win price widens the high and low', () {
      final p = const Price(win: 4, open: 4, high: 4, low: 4).withWin(5, null);
      expect((p.win, p.high, p.low, p.open), (5.0, 5.0, 4.0, 4.0));
    });
  });

  test('a speed map with an order but no lengths is rejected', () {
    final bad = speedMapJson();
    (bad['runners'] as List).first['lengths'] = null;
    expect(() => RacingMapper.speedMap(j(bad)), throwsFormatException);
  });

  test('meetings need at least one race', () {
    final m = meetingsJson().first..['races'] = <Object>[];
    expect(() => RacingMapper.meeting(j(m)), throwsFormatException);
  });

  test('a meeting knows its next open race', () {
    final m = RacingMapper.meeting(j(meetingsJson().first));
    expect(m.nextAt(DateTime.now())!.number, 4);
  });

  test('profile roles and initials', () {
    final p = ClientMapper.profile(j(profileJson(admin: true)));
    expect(p.isAdmin, isTrue);
    expect(p.initials, 'SC');
    expect(
      () => ClientMapper.profile(j({...profileJson(), 'role': 'ROOT'})),
      throwsFormatException,
    );
  });

  test('alert prefs round-trip through a request and toggle one key', () {
    const prefs = AlertPrefs();
    final off = prefs.withValue('scratch', false);
    expect(off.scratch, isFalse);
    final sent = EntryChange(alerts: off).toJson()['alerts'];
    expect((sent! as Map)['entry'], isTrue);
    expect(ClientMapper.alertPrefs(j(sent)).scratch, isFalse);
  });

  test('requests leave out what did not change', () {
    expect(const ProfileChange(notifySelections: false).toJson(), {
      'notifySelections': false,
    });
    expect(const EntryChange(note: '').toJson(), {'note': ''});
    expect(const MarkRead.upTo(9).toJson(), {'upTo': 9});
    expect(const FollowRequest(SubjectType.jockey, 4).toJson(), {
      'type': 'jockey',
      'subjectId': 4,
    });
  });

  test('a selection day computes its strike rate', () {
    final d = RacingMapper.selectionDay(
      j({
        'summary': {
          'count': 4,
          'settled': 4,
          'won': 1,
          'placed': 2,
          'units': -1.5,
        },
        'selections': <Object>[],
      }),
    );
    expect(d.strikeRate, 0.25);
  });

  group('teasers', () {
    test('a teaser card has selections without picks and no analysis', () {
      final c = RacingMapper.raceCard(j(teaserCardJson()));
      final s = c.selections.single;
      expect(s.locked, isTrue);
      expect(s.pick, isNull);
      expect(s.confidence, Confidence.high);
      expect(c.hasLockedSelection, isTrue);
      expect(c.selectionFor(r1), isNull);
      expect(c.analysis, isNull);
      expect(c.runners.first.assessment, isNull);
    });

    test('a teaser that carries its pick is refused, not shown', () {
      final card = teaserCardJson();
      final leaky = {
        ...(card['selections']! as List).single as Map<String, Object?>,
        'runnerId': r1,
      };
      expect(
        () => RacingMapper.raceCard(
          j({
            ...card,
            'selections': [leaky],
          }),
        ),
        throwsFormatException,
      );
    });

    test('a member\'s selection day has picks; a free client\'s, teasers', () {
      final paid = RacingMapper.selectionDay(j(selectionDayJson()));
      final pick = paid.selections.single.pick!;
      expect(pick.horse, 'Turf Signal');
      expect(pick.firmed, isTrue);
      expect(paid.hasLocked, isFalse);

      final free = RacingMapper.selectionDay(
        j(selectionDayJson(premium: false)),
      );
      expect(free.hasLocked, isTrue);
      expect(free.selections.single.pick, isNull);
      expect(free.selections.single.outcome, Outcome.won);
      expect(free.units, 2.6);
    });
  });

  group('membership', () {
    test('parses a member and a free client', () {
      final member = ClientMapper.membership(j(billingJson()));
      expect(member.premium, isTrue);
      expect(member.canUpgrade, isFalse);
      expect(member.canManage, isTrue);
      expect(member.statusLabel, 'Active');
      expect(member.renewsAt, DateTime.utc(2027, 1, 30));
      expect(member.plan!.label, r'A$19.99 a month');

      final free = ClientMapper.membership(j(billingJson(premium: false)));
      expect(free.canUpgrade, isTrue);
      expect(free.canManage, isFalse);
      expect(free.statusLabel, 'Free');
    });

    test('labels the states that need the client', () {
      const due = Membership(enabled: true, premium: true, status: 'past_due');
      expect(due.paymentDue, isTrue);
      expect(due.statusLabel, 'Payment due');
      const ending = Membership(
        enabled: true,
        premium: true,
        status: 'active',
        cancelAtPeriodEnd: true,
      );
      expect(ending.statusLabel, 'Ends at the period end');
      const off = Membership(enabled: false, premium: true, status: 'none');
      expect(off.canUpgrade, isFalse);
      expect(off.canManage, isFalse);
    });

    test('the profile says whether the client is a member', () {
      expect(ClientMapper.profile(j(profileJson())).premium, isTrue);
      expect(
        ClientMapper.profile(j(profileJson(premium: false))).premium,
        isFalse,
      );
      expect(
        () => ClientMapper.profile(j({...profileJson(), 'premium': null})),
        throwsFormatException,
      );
    });

    test('only an https payment page is followed', () {
      expect(
        ClientMapper.redirect(
          j({'url': 'https://checkout.stripe.com/c/pay/cs_1'}),
        ).host,
        'checkout.stripe.com',
      );
      for (final bad in [
        'javascript:alert(1)',
        'http://evil.example/pay',
        '/relative',
        'not a url',
        '',
      ]) {
        expect(
          () => ClientMapper.redirect(j({'url': bad})),
          throwsFormatException,
          reason: bad,
        );
      }
    });
  });
}
