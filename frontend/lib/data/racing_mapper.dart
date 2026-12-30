import '../domain/racing.dart';
import 'json.dart';

/// JSON from the race-day API (`RacingDto` on the server) to domain models.
/// Every reader checks its shape and throws [FormatException] naming the path,
/// so a bad payload fails here instead of half-rendering.
abstract final class RacingMapper {
  static RaceStatus status(J j, String key) =>
      j.pick(key, RaceStatus.values, (s) => s.wire);

  static Winner winner(J j) =>
      Winner(number: j.integer('number'), horse: j.str('horse'));

  static RaceSummary raceSummary(J j) => RaceSummary(
    id: j.str('id'),
    number: j.integer('number'),
    name: j.str('name'),
    start: j.time('start'),
    status: status(j, 'status'),
    distance: j.integer('distance'),
    raceClass: j.strOr('class'),
    selections: j.integer('selections'),
    winner: j.objOr('winner')?.let(winner),
  );

  static Meeting meeting(J j) {
    final races = j.list('races', raceSummary);
    if (races.isEmpty) throw FormatException('${j.path}: meeting has no races');
    return Meeting(
      id: j.str('id'),
      venue: j.str('venue'),
      state: j.strOr('state'),
      date: j.str('date'),
      category: j.strOr('category'),
      trackCondition: j.strOr('trackCondition'),
      weather: j.strOr('weather'),
      races: races,
    );
  }

  static Price price(J j) => Price(
    win: j.numOr('win'),
    place: j.numOr('place'),
    open: j.numOr('open'),
    high: j.numOr('high'),
    low: j.numOr('low'),
  );

  static Assessment assessment(J j) => Assessment(
    rating: j.number('rating'),
    rulesProb: j.number('rulesProb'),
    mlProb: j.numOr('mlProb'),
    marketProb: j.numOr('marketProb'),
    finalProb: j.number('finalProb'),
    edge: j.numOr('edge'),
    consensus: j.intOr('consensus') ?? 0,
  );

  static JockeyForm jockeyForm(J j) => JockeyForm(
    starts: j.intOr('starts'),
    wins: j.intOr('wins'),
    places: j.intOr('places'),
  );

  static Runner runner(J j) => Runner(
    id: j.str('id'),
    number: j.integer('number'),
    barrier: j.intOr('barrier'),
    horseId: j.integer('horseId'),
    horse: j.str('horse'),
    jockeyId: j.intOr('jockeyId'),
    jockey: j.strOr('jockey'),
    trainerId: j.intOr('trainerId'),
    trainer: j.strOr('trainer'),
    weight: j.numOr('weight'),
    claim: j.numOr('claim'),
    gear: j.strOr('gear'),
    emergency: j.flagOr('emergency') ?? false,
    scratched: j.flag('scratched'),
    lastStarts: j.strOr('lastStarts'),
    rating: j.intOr('rating'),
    jockeyForm: j.objOr('jockeyForm')?.let(jockeyForm) ?? const JockeyForm(),
    price: price(j.obj('price')),
    flucs: j.numbers('flucs'),
    assessment: j.objOr('assessment')?.let(assessment),
    followed: {
      for (final s in j.strings('followed')) SubjectType.values.byName(s),
    },
  );

  static RuleOutcome ruleOutcome(J j) => RuleOutcome(
    rule: j.str('rule'),
    runnerId: j.strOr('runnerId'),
    score: j.numOr('score'),
    reason: j.str('reason'),
  );

  static Analysis analysis(J j) => Analysis(
    createdAt: j.time('createdAt'),
    engine: j.str('engine'),
    model: j.strOr('model'),
    modelMode: j.str('modelMode'),
    rules: j.list('rules', ruleOutcome),
  );

  static Selection selection(J j) => Selection(
    kind: j.pick('kind', SelectionKind.values, (k) => k.wire),
    confidence: j.pick('confidence', Confidence.values, (c) => c.name),
    publishedAt: j.time('publishedAt'),
    pick: _locked(j)
        ? null
        : Pick(
            runnerId: j.str('runnerId'),
            price: j.numOr('price'),
            probability: j.number('probability'),
            rationale: j.str('rationale'),
          ),
    outcome: j.pickOr('outcome', Outcome.values, (o) => o.wire),
    units: j.numOr('units'),
  );

  /// A teaser must carry nothing of the pick: if it did, the server and app
  /// disagree about what is paid, and the screen must not guess.
  static bool _locked(J j) {
    if (!j.flag('locked')) return false;
    for (final k in const ['runnerId', 'number', 'horse', 'rationale']) {
      if (j.has(k)) throw FormatException('${j.path}.$k: present on a teaser');
    }
    return true;
  }

  static Place place(J j) => Place(
    runnerId: j.str('runnerId'),
    position: j.integer('position'),
    margin: j.numOr('margin'),
  );

  static Dividend dividend(J j) => Dividend(
    product: j.str('product'),
    tote: j.str('tote'),
    positions: j.str('positions'),
    dividend: j.number('dividend'),
  );

  static RaceResult raceResult(J j) => RaceResult(
    status: j.str('status'),
    revision: j.integer('revision'),
    protest: j.strOr('protest'),
    places: j.list('places', place),
    dividends: j.list('dividends', dividend),
  );

  static RaceCard raceCard(J j) {
    final runners = j.list('runners', runner);
    final ids = {for (final r in runners) r.id};
    final selections = j.list('selections', selection);
    for (final s in selections) {
      if (s.pick case final p? when !ids.contains(p.runnerId)) {
        throw FormatException('${j.path}: selection for an unknown runner');
      }
    }
    return RaceCard(
      id: j.str('id'),
      meetingId: j.str('meetingId'),
      venue: j.str('venue'),
      state: j.strOr('state'),
      date: j.str('date'),
      number: j.integer('number'),
      name: j.str('name'),
      distance: j.integer('distance'),
      raceClass: j.strOr('class'),
      start: j.time('start'),
      status: status(j, 'status'),
      trackCondition: j.strOr('trackCondition'),
      weather: j.strOr('weather'),
      rail: j.strOr('rail'),
      prize: j.intOr('prize'),
      positionsPaid: j.intOr('positionsPaid'),
      runners: runners,
      analysis: j.objOr('analysis')?.let(analysis),
      selections: selections,
      result: j.objOr('result')?.let(raceResult),
    );
  }

  static Settling settling(J j) => Settling(
    runnerId: j.str('runnerId'),
    number: j.integer('number'),
    horse: j.str('horse'),
    barrier: j.intOr('barrier'),
    lengths: j.numOr('lengths'),
    source: j.strOr('source'),
    order: j.intOr('order'),
  );

  static SpeedMap speedMap(J j) {
    final runners = j.list('runners', settling);
    for (final r in runners) {
      if ((r.lengths == null) != (r.order == null) ||
          (r.lengths != null && r.lengths! < 0)) {
        throw FormatException(
          '${j.path}: inconsistent settling for ${r.number}',
        );
      }
    }
    return SpeedMap(
      raceId: j.str('raceId'),
      distance: j.integer('distance'),
      pace: j.pick('pace', Pace.values, (p) => p.name),
      runners: runners,
    );
  }

  static DaySelection daySelection(J j) => DaySelection(
    id: j.integer('id'),
    raceId: j.str('raceId'),
    venue: j.str('venue'),
    raceNumber: j.integer('raceNumber'),
    start: j.time('start'),
    status: status(j, 'status'),
    kind: j.pick('kind', SelectionKind.values, (k) => k.wire),
    confidence: j.pick('confidence', Confidence.values, (c) => c.name),
    pick: _locked(j)
        ? null
        : DayPick(
            number: j.integer('number'),
            horse: j.str('horse'),
            price: j.numOr('price'),
            currentPrice: j.numOr('currentPrice'),
            probability: j.number('probability'),
            rationale: j.str('rationale'),
          ),
    outcome: j.pickOr('outcome', Outcome.values, (o) => o.wire),
    units: j.numOr('units'),
  );

  static SelectionDay selectionDay(J j) {
    final s = j.obj('summary');
    return SelectionDay(
      count: s.integer('count'),
      settled: s.integer('settled'),
      won: s.integer('won'),
      placed: s.integer('placed'),
      units: s.number('units'),
      selections: j.list('selections', daySelection),
    );
  }

  static ResultPlace resultPlace(J j) => ResultPlace(
    position: j.integer('position'),
    number: j.integer('number'),
    horse: j.str('horse'),
    margin: j.numOr('margin'),
    jockey: j.strOr('jockey'),
    price: j.numOr('price'),
  );

  static DayResult dayResult(J j) => DayResult(
    raceId: j.str('raceId'),
    venue: j.str('venue'),
    raceNumber: j.integer('raceNumber'),
    name: j.str('name'),
    start: j.time('start'),
    status: j.str('status'),
    places: j.list('places', resultPlace),
    dividends: j.list('dividends', dividend),
  );
}
