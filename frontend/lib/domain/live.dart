/// What the live stream says, as typed events, and the pure reducer that
/// applies them to a race card. No JSON here; `data/live_mapper.dart` parses
/// the stream's frames.
library;

import 'client.dart';
import 'racing.dart';

/// The most flucs a card keeps per runner, matching what the server sends.
const maxFlucs = 24;

sealed class LiveEvent {
  const LiveEvent();
}

/// More was missed than the server will replay: reload from snapshots.
final class Resync extends LiveEvent {
  const Resync();
}

final class AlertArrived extends LiveEvent {
  const AlertArrived(this.alert);
  final AlertItem alert;
}

/// A change to one race. [id] orders events and makes replays harmless.
sealed class RaceEvent extends LiveEvent {
  const RaceEvent({required this.id, required this.raceId, this.runnerId});
  final int id;
  final String raceId;
  final String? runnerId;
}

/// The race opened, closed, jumped to a result or was abandoned.
final class StatusChanged extends RaceEvent {
  const StatusChanged({
    required super.id,
    required super.raceId,
    required this.to,
  });
  final RaceStatus to;
}

/// A runner's fixed prices moved; null means the market is off.
final class PriceMoved extends RaceEvent {
  const PriceMoved({
    required super.id,
    required super.raceId,
    super.runnerId,
    this.win,
    this.place,
  });
  final double? win;
  final double? place;
}

final class RunnerScratched extends RaceEvent {
  const RunnerScratched({
    required super.id,
    required super.raceId,
    super.runnerId,
  });
}

/// A runner was added or reinstated.
final class RunnerAccepted extends RaceEvent {
  const RunnerAccepted({
    required super.id,
    required super.raceId,
    super.runnerId,
  });
}

final class ResultPosted extends RaceEvent {
  const ResultPosted({required super.id, required super.raceId});
}

final class SelectionPublished extends RaceEvent {
  const SelectionPublished({
    required super.id,
    required super.raceId,
    super.runnerId,
  });
}

/// The result of applying a batch of events to a card.
class Patched {
  const Patched(this.card, {this.reload = false, this.scratched = false});
  final RaceCard card;

  /// Something changed that the events cannot describe (a new runner, a
  /// result, a selection): fetch a fresh card.
  final bool reload;

  /// A runner was scratched, so the speed map is out of date.
  final bool scratched;
}

/// Applies [events] in order to [card] and returns one new card. Events for
/// other races, and replays at or below the card's last event, are skipped.
/// Pure: the same inputs always give the same card.
Patched applyEvents(RaceCard card, Iterable<RaceEvent> events) {
  final runners = {for (final r in card.runners) r.id: r};
  var status = card.status;
  var last = card.lastEventId;
  var reload = false, scratched = false, changed = false;

  for (final e in events) {
    if (e.raceId != card.id || e.id <= last) continue;
    last = e.id;
    changed = true;
    final runner = e.runnerId == null ? null : runners[e.runnerId];
    switch (e) {
      case PriceMoved(:final win, :final place):
        if (runner == null) {
          reload = true;
          break;
        }
        runners[runner.id] = runner.copyWith(
          price: runner.price.withWin(win, place),
          flucs: win == null ? runner.flucs : _append(runner.flucs, win),
        );
      case RunnerScratched():
        if (runner == null) {
          reload = true;
          break;
        }
        runners[runner.id] = runner.copyWith(scratched: true);
        scratched = true;
      case RunnerAccepted():
        // A new or reinstated runner brings fields the event does not carry.
        if (runner == null || runner.scratched) reload = true;
      case StatusChanged(:final to):
        status = to;
      case ResultPosted() || SelectionPublished():
        reload = true;
    }
  }
  if (!changed) return Patched(card);
  return Patched(
    card.copyWith(
      runners: List.unmodifiable(card.runners.map((r) => runners[r.id]!)),
      status: status,
      lastEventId: last,
    ),
    reload: reload,
    scratched: scratched,
  );
}

List<double> _append(List<double> flucs, double price) {
  if (flucs.isNotEmpty && flucs.last == price) return flucs;
  final out = [...flucs, price];
  return List.unmodifiable(
    out.length > maxFlucs ? out.sublist(out.length - maxFlucs) : out,
  );
}
