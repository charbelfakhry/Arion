import '../domain/live.dart';
import 'browser_types.dart';
import 'client_mapper.dart';
import 'json.dart';
import 'racing_mapper.dart';

/// Stream frames (`/api/v1/stream`) to typed live events.
abstract final class LiveMapper {
  /// The race event kinds the stream carries.
  static const raceKinds = [
    'race_status',
    'runner_scratched',
    'runner_accepted',
    'price_moved',
    'result_posted',
    'selection_published',
  ];

  /// Every event name to listen for: race events, the client's alerts and
  /// the server's request to reload everything.
  static const streamKinds = [...raceKinds, 'alert', 'resync'];

  /// Parses one frame; throws [FormatException] on a bad payload.
  static LiveEvent event(LiveFrame f) => switch (f.event) {
    'resync' => const Resync(),
    'alert' => AlertArrived(ClientMapper.alertItem(J.decode(f.data))),
    _ => raceEvent(J.decode(f.data)),
  };

  /// One race event: `{id, kind, raceId, runnerId?, data}`.
  static RaceEvent raceEvent(J j) {
    final id = j.integer('id');
    final raceId = j.str('raceId');
    final runnerId = j.strOr('runnerId');
    final data = j.obj('data');
    // A runner event without a runner reaches the reducer as unknown, which
    // reloads the card: the safe way to recover.
    return switch (j.str('kind')) {
      'race_status' => StatusChanged(
        id: id,
        raceId: raceId,
        to: RacingMapper.status(data, 'to'),
      ),
      'price_moved' => PriceMoved(
        id: id,
        raceId: raceId,
        runnerId: runnerId,
        win: data.numOr('to'),
        place: data.numOr('place'),
      ),
      'runner_scratched' => RunnerScratched(
        id: id,
        raceId: raceId,
        runnerId: runnerId,
      ),
      'runner_accepted' => RunnerAccepted(
        id: id,
        raceId: raceId,
        runnerId: runnerId,
      ),
      'result_posted' => ResultPosted(id: id, raceId: raceId),
      'selection_published' => SelectionPublished(
        id: id,
        raceId: raceId,
        runnerId: runnerId,
      ),
      final kind => throw FormatException(
        '${j.path}.kind: unknown event $kind',
      ),
    };
  }
}
