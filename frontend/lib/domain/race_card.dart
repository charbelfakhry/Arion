/// One race as the app shows it: the field, Arion's analysis and
/// selections, and the result.
library;

import 'racing_terms.dart';
import 'runner.dart';

class RuleOutcome {
  const RuleOutcome({
    required this.rule,
    required this.reason,
    this.runnerId,
    this.score,
  });
  final String rule;
  final String? runnerId;
  final double? score;
  final String reason;

  bool get fired => runnerId != null;

  /// "speed_edge_wide" → "Speed edge wide".
  String get title {
    final words = rule.replaceAll('_', ' ');
    return words.isEmpty ? rule : words[0].toUpperCase() + words.substring(1);
  }
}

class Analysis {
  const Analysis({
    required this.createdAt,
    required this.engine,
    required this.modelMode,
    required this.rules,
    this.model,
  });
  final DateTime createdAt;
  final String engine;
  final String? model;
  final String modelMode;
  final List<RuleOutcome> rules;

  bool get modelBlended => modelMode == 'active';
}

/// What a selection picks and why. Paid: absent from a teaser.
class Pick {
  const Pick({
    required this.runnerId,
    required this.probability,
    required this.rationale,
    this.price,
  });
  final String runnerId;
  final double? price;
  final double probability;
  final String rationale;
}

/// A published selection. Without a subscription it is a teaser: its kind,
/// confidence and outcome are known, but [pick] is null.
class Selection {
  const Selection({
    required this.kind,
    required this.confidence,
    required this.publishedAt,
    this.pick,
    this.outcome,
    this.units,
  });
  final SelectionKind kind;
  final Confidence confidence;
  final DateTime publishedAt;
  final Pick? pick;
  final Outcome? outcome;
  final double? units;

  bool get locked => pick == null;
}

class Place {
  const Place({required this.runnerId, required this.position, this.margin});
  final String runnerId;
  final int position;
  final double? margin;
}

class RaceResult {
  const RaceResult({
    required this.status,
    required this.revision,
    required this.places,
    this.dividends = const [],
    this.protest,
  });
  final String status;
  final int revision;
  final String? protest;
  final List<Place> places;
  final List<Dividend> dividends;

  bool get isFinal => status == 'final';

  int? positionOf(String runnerId) {
    for (final p in places) {
      if (p.runnerId == runnerId) return p.position;
    }
    return null;
  }
}

class RaceCard {
  const RaceCard({
    required this.id,
    required this.meetingId,
    required this.venue,
    required this.date,
    required this.number,
    required this.name,
    required this.distance,
    required this.start,
    required this.status,
    required this.runners,
    this.state,
    this.raceClass,
    this.trackCondition,
    this.weather,
    this.rail,
    this.prize,
    this.positionsPaid,
    this.analysis,
    this.selections = const [],
    this.result,
    this.lastEventId = 0,
  });

  final String id;
  final String meetingId;
  final String venue;
  final String? state;
  final String date;
  final int number;
  final String name;
  final int distance;
  final String? raceClass;
  final DateTime start;
  final RaceStatus status;
  final String? trackCondition;
  final String? weather;
  final String? rail;
  final int? prize;
  final int? positionsPaid;
  final List<Runner> runners;
  final Analysis? analysis;
  final List<Selection> selections;
  final RaceResult? result;

  /// The newest live event applied to this card; older ones are replays.
  final int lastEventId;

  Iterable<Runner> get active => runners.where((r) => !r.scratched);

  Runner? runner(String id) {
    for (final r in runners) {
      if (r.id == id) return r;
    }
    return null;
  }

  /// Some selection here is a teaser: the client has no subscription.
  bool get hasLockedSelection => selections.any((s) => s.locked);

  Selection? selectionFor(String runnerId) {
    for (final s in selections) {
      if (s.pick?.runnerId == runnerId) return s;
    }
    return null;
  }

  /// The bookmaker's overround on the current win prices, e.g. 1.18.
  double? get overround {
    var sum = 0.0;
    var n = 0;
    for (final r in active) {
      final w = r.price.win;
      if (w != null && w > 1) {
        sum += 1 / w;
        n++;
      }
    }
    return n < 2 ? null : sum;
  }

  RaceCard copyWith({
    List<Runner>? runners,
    RaceStatus? status,
    int? lastEventId,
  }) => RaceCard(
    id: id,
    meetingId: meetingId,
    venue: venue,
    state: state,
    date: date,
    number: number,
    name: name,
    distance: distance,
    raceClass: raceClass,
    start: start,
    status: status ?? this.status,
    trackCondition: trackCondition,
    weather: weather,
    rail: rail,
    prize: prize,
    positionsPaid: positionsPaid,
    runners: runners ?? this.runners,
    analysis: analysis,
    selections: selections,
    result: result,
    lastEventId: lastEventId ?? this.lastEventId,
  );
}
