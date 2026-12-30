import 'dart:convert';
import 'dart:io';

import 'package:arion/data/browser.dart';
import 'package:arion/data/client_mapper.dart';
import 'package:arion/data/json.dart';
import 'package:arion/data/live_mapper.dart';
import 'package:arion/data/racing_mapper.dart';
import 'package:arion/domain/live.dart';
import 'package:arion/domain/racing.dart';
import 'package:flutter_test/flutter_test.dart';

/// The wire contract: real server responses in `contract/` (recorded by the
/// backend's `ContractTest`, which also checks the server still answers in
/// their shape) must parse with the app's mappers. A field renamed, removed
/// or retyped on the server fails here; see `contract/README.md`.
void main() {
  final dir = Directory('../contract');

  List<T> list<T>(Object? v, T Function(J) parse) => [
    for (final e in v! as List<Object?>) parse(J(e)),
  ];

  /// One reader per sample, with what the sample must show once parsed.
  final readers = <String, void Function(Object?)>{
    'profile': (v) => expect(ClientMapper.profile(J(v)).premium, isTrue),
    'profile-free': (v) => expect(ClientMapper.profile(J(v)).premium, isFalse),
    'meetings': (v) => expect(list(v, RacingMapper.meeting), isNotEmpty),
    'race-card': (v) {
      final c = RacingMapper.raceCard(J(v));
      expect(c.analysis, isNotNull);
      expect(
        c.selections,
        everyElement(predicate<Selection>((s) => !s.locked)),
      );
      expect(c.result, isNotNull);
    },
    'race-card-free': (v) {
      final c = RacingMapper.raceCard(J(v));
      expect(c.analysis, isNull);
      expect(c.hasLockedSelection, isTrue);
    },
    'speed-map': (v) => expect(RacingMapper.speedMap(J(v)).runners, isNotEmpty),
    'selections': (v) =>
        expect(RacingMapper.selectionDay(J(v)).hasLocked, isFalse),
    'selections-free': (v) =>
        expect(RacingMapper.selectionDay(J(v)).hasLocked, isTrue),
    'results': (v) => expect(list(v, RacingMapper.dayResult), isNotEmpty),
    'blackbook': (v) =>
        expect(list(v, ClientMapper.blackbookEntry), isNotEmpty),
    'blackbook-search': (v) =>
        expect(list(v, ClientMapper.searchHit), isNotEmpty),
    'alerts': (v) => expect(ClientMapper.alertPage(J(v)).alerts, isNotEmpty),
    'billing': (v) => expect(ClientMapper.membership(J(v)).premium, isTrue),
    'billing-free': (v) =>
        expect(ClientMapper.membership(J(v)).canUpgrade, isTrue),
    'billing-redirect': (v) =>
        expect(ClientMapper.redirect(J(v)).scheme, 'https'),
    'admin-health': (v) => ClientMapper.health(J(v)),
  };

  /// Live frames: `{event, data}` as the stream sends them.
  final frames = <String, Matcher>{
    'frame-price_moved': isA<PriceMoved>(),
    'frame-runner_scratched': isA<RunnerScratched>(),
    'frame-runner_accepted': isA<RunnerAccepted>(),
    'frame-race_status': isA<StatusChanged>(),
    'frame-result_posted': isA<ResultPosted>(),
    'frame-selection_published': isA<SelectionPublished>().having(
      (e) => e.runnerId,
      'runnerId',
      isNotNull,
    ),
    'frame-selection_published-free': isA<SelectionPublished>().having(
      (e) => e.runnerId,
      'runnerId',
      isNull,
    ),
    'frame-alert': isA<AlertArrived>(),
  };

  final samples = {
    for (final f in dir.listSync().whereType<File>())
      if (f.path.endsWith('.json'))
        f.uri.pathSegments.last.replaceAll('.json', ''): f,
  };

  test('every sample has a reader, and every reader a sample', () {
    expect(samples.keys.toSet(), {...readers.keys, ...frames.keys});
  });

  for (final MapEntry(key: name, value: read) in readers.entries) {
    test('$name parses', () {
      final file = samples[name];
      expect(file, isNotNull, reason: 'contract/$name.json is missing');
      read(jsonDecode(file!.readAsStringSync()));
    });
  }

  for (final MapEntry(key: name, value: matcher) in frames.entries) {
    test('$name parses', () {
      final file = samples[name];
      expect(file, isNotNull, reason: 'contract/$name.json is missing');
      final frame =
          jsonDecode(file!.readAsStringSync()) as Map<String, Object?>;
      final event = LiveMapper.event(
        LiveFrame(frame['event']! as String, jsonEncode(frame['data'])),
      );
      expect(event, matcher);
    });
  }
}
