import 'dart:convert';

import 'package:arion/data/browser.dart';
import 'package:arion/data/json.dart';
import 'package:arion/data/live_mapper.dart';
import 'package:arion/data/racing_mapper.dart';
import 'package:arion/domain/live.dart';
import 'package:arion/domain/racing.dart';
import 'package:flutter_test/flutter_test.dart';

import 'fixtures.dart';

RaceCard card() => RacingMapper.raceCard(J(jsonDecode(jsonEncode(cardJson()))));

RaceEvent ev(
  int id,
  String kind, {
  String race = raceId,
  String? runner,
  Map<String, Object?> data = const {},
}) => LiveMapper.raceEvent(
  J(
    jsonDecode(
      jsonEncode({
        'id': id,
        'kind': kind,
        'raceId': race,
        'runnerId': ?runner,
        'data': data,
      }),
    ),
  ),
);

void main() {
  test('a price move updates the price and appends a fluc', () {
    final p = applyEvents(card(), [
      ev(
        5,
        'price_moved',
        runner: r1,
        data: {'from': 3.4, 'to': 3.1, 'place': 1.6},
      ),
    ]);
    final r = p.card.runner(r1)!;
    expect(r.price.win, 3.1);
    expect(r.price.place, 1.6);
    expect(r.price.low, 3.1);
    expect(r.flucs, [3.4, 3.1]);
    expect(p.card.lastEventId, 5);
    expect(p.reload, isFalse);
  });

  test(
    'unchanged runners keep their identity, so their rows do not rebuild',
    () {
      final before = card();
      final p = applyEvents(before, [
        ev(1, 'price_moved', runner: r1, data: {'to': 3.0}),
      ]);
      expect(identical(p.card.runner(r2), before.runner(r2)), isTrue);
      expect(identical(p.card.runner(r1), before.runner(r1)), isFalse);
    },
  );

  test('replays and other races are skipped', () {
    final first = applyEvents(card(), [
      ev(10, 'price_moved', runner: r1, data: {'to': 3.0}),
    ]).card;
    final p = applyEvents(first, [
      ev(10, 'price_moved', runner: r1, data: {'to': 9.0}),
      ev(9, 'price_moved', runner: r1, data: {'to': 9.0}),
      ev(11, 'price_moved', race: otherRaceId, runner: r1, data: {'to': 9.0}),
    ]);
    expect(identical(p.card, first), isTrue);
    expect(p.card.runner(r1)!.price.win, 3.0);
  });

  test('a batch applies in order and yields one card', () {
    final p = applyEvents(card(), [
      ev(1, 'price_moved', runner: r2, data: {'to': 4.4}),
      ev(2, 'price_moved', runner: r2, data: {'to': 4.0}),
      ev(3, 'race_status', data: {'from': 'open', 'to': 'closed'}),
    ]);
    expect(p.card.runner(r2)!.flucs, [4.8, 4.4, 4.0]);
    expect(p.card.status, RaceStatus.closed);
    expect(p.card.lastEventId, 3);
  });

  test('a scratching marks the runner and flags the speed map', () {
    final p = applyEvents(card(), [ev(1, 'runner_scratched', runner: r3)]);
    expect(p.card.runner(r3)!.scratched, isTrue);
    expect(p.scratched, isTrue);
    expect(p.card.active.length, 2);
  });

  test('anything the events cannot describe asks for a fresh card', () {
    for (final e in [
      ev(1, 'price_moved', runner: 'unknown', data: {'to': 2.0}),
      ev(1, 'runner_accepted', runner: 'unknown'),
      ev(1, 'result_posted', data: {'revision': 1}),
      ev(1, 'selection_published', runner: r1),
    ]) {
      expect(
        applyEvents(card(), [e]).reload,
        isTrue,
        reason: e.runtimeType.toString(),
      );
    }
  });

  test('flucs are capped and do not repeat the same price', () {
    var c = card();
    for (var i = 1; i <= 40; i++) {
      c = applyEvents(c, [
        ev(i, 'price_moved', runner: r1, data: {'to': 3.0 + i / 100}),
      ]).card;
    }
    c = applyEvents(c, [
      ev(41, 'price_moved', runner: r1, data: {'to': 3.4}),
    ]).card;
    expect(c.runner(r1)!.flucs, hasLength(maxFlucs));
    expect(c.runner(r1)!.flucs.last, 3.4);
  });

  group('frames', () {
    test('parse into typed events', () {
      expect(LiveMapper.event(const LiveFrame('resync', '{}')), isA<Resync>());
      final e = LiveMapper.event(
        LiveFrame(
          'price_moved',
          jsonEncode({
            'id': 4,
            'kind': 'price_moved',
            'raceId': raceId,
            'runnerId': r1,
            'at': '2026-12-30T01:00:00Z',
            'data': {'from': 3.4, 'to': 3.2},
          }),
        ),
      );
      expect(
        e,
        isA<PriceMoved>()
            .having((e) => e.id, 'id', 4)
            .having((e) => e.win, 'win', 3.2),
      );
    });

    test('reject unknown kinds and bad JSON', () {
      expect(
        () => LiveMapper.event(
          LiveFrame(
            'x',
            jsonEncode({
              'id': 1,
              'kind': 'mystery',
              'raceId': raceId,
              'data': {},
            }),
          ),
        ),
        throwsFormatException,
      );
      expect(
        () => LiveMapper.event(const LiveFrame('alert', '{"id":"x"}')),
        throwsFormatException,
      );
    });
  });
}
