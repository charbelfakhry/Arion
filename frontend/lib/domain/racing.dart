/// Race-day domain models: immutable, with display rules as getters. No JSON
/// here; `data/racing_mapper.dart` builds them from the API.
library;

enum RaceStatus {
  open('Open'),
  closed('Closed'),
  interim('Interim'),
  finalised('Final'),
  abandoned('Abandoned');

  const RaceStatus(this.label);
  final String label;

  String get wire => this == finalised ? 'final' : name;

  bool get isOpen => this == open;
  bool get hasResult => this == interim || this == finalised;
}

enum SelectionKind {
  top('Top pick'),
  value('Value'),
  eachWay('Each way');

  const SelectionKind(this.label);
  final String label;

  String get wire => this == eachWay ? 'each_way' : name;
}

enum Confidence {
  high('High'),
  medium('Medium'),
  low('Low');

  const Confidence(this.label);
  final String label;
}

enum Outcome {
  won('Won'),
  placed('Placed'),
  lost('Lost'),
  voided('Void');

  const Outcome(this.label);
  final String label;

  String get wire => this == voided ? 'void' : name;
}

enum SubjectType {
  horse('Horse', 'Horses'),
  jockey('Jockey', 'Jockeys'),
  trainer('Trainer', 'Trainers');

  const SubjectType(this.label, this.plural);
  final String label;
  final String plural;
}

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

class Price {
  const Price({this.win, this.place, this.open, this.high, this.low});
  final double? win;
  final double? place;
  final double? open;
  final double? high;
  final double? low;

  /// The fractional change from the opening price: negative is firming.
  double? get movement {
    final w = win, o = open;
    if (w == null || o == null || o <= 1) return null;
    return (w - o) / o;
  }

  Price withWin(double? win, double? place) => Price(
    win: win,
    place: place ?? this.place,
    open: open ?? win,
    high: _max(high, win),
    low: _min(low, win),
  );

  static double? _max(double? a, double? b) =>
      a == null ? b : (b == null || a >= b ? a : b);
  static double? _min(double? a, double? b) =>
      a == null ? b : (b == null || a <= b ? a : b);
}

class Assessment {
  const Assessment({
    required this.rating,
    required this.rulesProb,
    required this.finalProb,
    this.mlProb,
    this.marketProb,
    this.edge,
    this.consensus = 0,
  });

  final double rating;
  final double rulesProb;
  final double? mlProb;
  final double? marketProb;
  final double finalProb;
  final double? edge;
  final int consensus;

  /// The price that matches Arion's probability.
  double get fairPrice => finalProb > 0 ? 1 / finalProb : double.infinity;
}

class JockeyForm {
  const JockeyForm({this.starts, this.wins, this.places});
  final int? starts;
  final int? wins;
  final int? places;

  double? get winRate {
    final s = starts, w = wins;
    return s == null || w == null || s == 0 ? null : w / s;
  }
}

class Runner {
  const Runner({
    required this.id,
    required this.number,
    required this.horseId,
    required this.horse,
    required this.price,
    this.barrier,
    this.jockeyId,
    this.jockey,
    this.trainerId,
    this.trainer,
    this.weight,
    this.claim,
    this.gear,
    this.emergency = false,
    this.scratched = false,
    this.lastStarts,
    this.rating,
    this.jockeyForm = const JockeyForm(),
    this.flucs = const [],
    this.assessment,
    this.followed = const {},
  });

  final String id;
  final int number;
  final int? barrier;
  final int horseId;
  final String horse;
  final int? jockeyId;
  final String? jockey;
  final int? trainerId;
  final String? trainer;
  final double? weight;
  final double? claim;
  final String? gear;
  final bool emergency;
  final bool scratched;
  final String? lastStarts;
  final int? rating;
  final JockeyForm jockeyForm;
  final Price price;

  /// Recent win prices, oldest first.
  final List<double> flucs;
  final Assessment? assessment;
  final Set<SubjectType> followed;

  bool get isFollowed => followed.isNotEmpty;

  Runner copyWith({Price? price, List<double>? flucs, bool? scratched}) =>
      Runner(
        id: id,
        number: number,
        barrier: barrier,
        horseId: horseId,
        horse: horse,
        jockeyId: jockeyId,
        jockey: jockey,
        trainerId: trainerId,
        trainer: trainer,
        weight: weight,
        claim: claim,
        gear: gear,
        emergency: emergency,
        scratched: scratched ?? this.scratched,
        lastStarts: lastStarts,
        rating: rating,
        jockeyForm: jockeyForm,
        price: price ?? this.price,
        flucs: flucs ?? this.flucs,
        assessment: assessment,
        followed: followed,
      );
}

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

class Dividend {
  const Dividend({
    required this.product,
    required this.tote,
    required this.positions,
    required this.dividend,
  });
  final String product;
  final String tote;
  final String positions;
  final double dividend;

  bool get isWin => product.toLowerCase() == 'win';
  bool get isPlace => product.toLowerCase() == 'place';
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

enum Pace {
  slow('Slow'),
  moderate('Moderate'),
  genuine('Genuine');

  const Pace(this.label);
  final String label;
}

/// Where a runner is expected to settle, as the engine estimates it.
class Settling {
  const Settling({
    required this.runnerId,
    required this.number,
    required this.horse,
    this.barrier,
    this.lengths,
    this.source,
    this.order,
  });
  final String runnerId;
  final int number;
  final String horse;
  final int? barrier;

  /// Lengths behind the leader; null when there is no estimate.
  final double? lengths;
  final String? source;
  final int? order;

  bool get placed => lengths != null && order != null;
}

class SpeedMap {
  const SpeedMap({
    required this.raceId,
    required this.distance,
    required this.pace,
    required this.runners,
  });
  final String raceId;
  final int distance;
  final Pace pace;
  final List<Settling> runners;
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
