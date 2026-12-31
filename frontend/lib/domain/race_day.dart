/// A race day across meetings: the meeting list, the day's selections and
/// its results.
library;

import 'racing_terms.dart';

class Winner {
  const Winner({required this.number, required this.horse});
  final int number;
  final String horse;
}

class RaceSummary {
  const RaceSummary({
    required this.id,
    required this.number,
    required this.name,
    required this.start,
    required this.status,
    required this.distance,
    this.raceClass,
    this.selections = 0,
    this.winner,
  });

  final String id;
  final int number;
  final String name;
  final DateTime start;
  final RaceStatus status;
  final int distance;
  final String? raceClass;
  final int selections;
  final Winner? winner;
}

class Meeting {
  const Meeting({
    required this.id,
    required this.venue,
    required this.date,
    required this.races,
    this.state,
    this.category,
    this.trackCondition,
    this.weather,
  });

  final String id;
  final String venue;
  final String? state;
  final String date;
  final String? category;
  final String? trackCondition;
  final String? weather;
  final List<RaceSummary> races;

  /// The next race still open at [now], or null when the meeting is done.
  RaceSummary? nextAt(DateTime now) {
    for (final r in races) {
      if (r.status.isOpen && r.start.isAfter(now)) return r;
    }
    return null;
  }
}

/// The runner a day's selection picked, its prices and why. Paid: absent
/// from a teaser.
class DayPick {
  const DayPick({
    required this.number,
    required this.horse,
    required this.probability,
    required this.rationale,
    this.price,
    this.currentPrice,
  });
  final int number;
  final String horse;
  final double? price;
  final double? currentPrice;
  final double probability;
  final String rationale;

  /// The price has shortened since the selection (the market agrees).
  bool get firmed =>
      price != null && currentPrice != null && currentPrice! < price!;

  bool get moved =>
      price != null && currentPrice != null && currentPrice != price;
}

/// One of the day's selections; a teaser ([pick] null) without a
/// subscription, which still shows the race, confidence and outcome.
class DaySelection {
  const DaySelection({
    required this.id,
    required this.raceId,
    required this.venue,
    required this.raceNumber,
    required this.start,
    required this.status,
    required this.kind,
    required this.confidence,
    this.pick,
    this.outcome,
    this.units,
  });
  final int id;
  final String raceId;
  final String venue;
  final int raceNumber;
  final DateTime start;
  final RaceStatus status;
  final SelectionKind kind;
  final Confidence confidence;
  final DayPick? pick;
  final Outcome? outcome;
  final double? units;

  bool get locked => pick == null;
}

class SelectionDay {
  const SelectionDay({
    required this.count,
    required this.settled,
    required this.won,
    required this.placed,
    required this.units,
    required this.selections,
  });
  final int count;
  final int settled;
  final int won;
  final int placed;
  final double units;
  final List<DaySelection> selections;

  double? get strikeRate => settled == 0 ? null : won / settled;

  /// Some selection here is a teaser: the client has no subscription.
  bool get hasLocked => selections.any((s) => s.locked);
}

class ResultPlace {
  const ResultPlace({
    required this.position,
    required this.number,
    required this.horse,
    this.margin,
    this.jockey,
    this.price,
  });
  final int position;
  final int number;
  final String horse;
  final double? margin;
  final String? jockey;
  final double? price;
}

class DayResult {
  const DayResult({
    required this.raceId,
    required this.venue,
    required this.raceNumber,
    required this.name,
    required this.start,
    required this.status,
    required this.places,
    required this.dividends,
  });
  final String raceId;
  final String venue;
  final int raceNumber;
  final String name;
  final DateTime start;
  final String status;
  final List<ResultPlace> places;
  final List<Dividend> dividends;
}
