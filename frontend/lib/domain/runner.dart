/// A runner on a race card: its prices, form and Arion's assessment.
library;

import 'racing_terms.dart';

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
