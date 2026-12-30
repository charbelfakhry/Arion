import 'package:arion/domain/racing.dart';
import 'package:arion/race/speed_map.dart';
import 'package:flutter_test/flutter_test.dart';

Settling s(int n, double? lengths, {int? barrier, int? order}) => Settling(
  runnerId: 'r$n',
  number: n,
  horse: 'Horse $n',
  barrier: barrier ?? n,
  lengths: lengths,
  order: order,
);

SpeedMap map(List<Settling> runners) =>
    SpeedMap(raceId: 'x', distance: 1200, pace: Pace.genuine, runners: runners);

void main() {
  test('runners tuck in on the fence when clear of the one ahead', () {
    final l = layoutSpeedMap(
      map([
        s(1, 0, order: 1),
        s(2, 0.5, order: 2), // alongside the leader: outside it
        s(3, 2, order: 3), // clear of the leader: back on the fence
        s(4, 2.4, order: 4), // alongside #3, clear of #2: second lane
        s(5, null),
      ]),
    );
    final lanes = {for (final r in l.runners) r.settling.number: r.lane};
    expect(lanes, {1: 0, 2: 1, 3: 0, 4: 1});
    expect(l.lanes, 2);
    expect(l.unplaced.single.number, 5);
  });

  test('no more than four lanes, crowding into the roomiest', () {
    final l = layoutSpeedMap(
      map([for (var i = 1; i <= 6; i++) s(i, i * 0.1, order: i)]),
    );
    expect(l.lanes, maxLanes);
    expect(l.runners.map((r) => r.lane).every((x) => x < maxLanes), isTrue);
    // The overflow sits behind, never on top of, the runner in its lane.
    final spots = {for (final r in l.runners) (r.lane, r.drawnAt)};
    expect(spots, hasLength(6));
    expect(l.runners.last.lengths, closeTo(0.6, 1e-9));
    expect(l.runners.last.drawnAt, greaterThan(l.runners.last.lengths));
  });

  test('gates follow the barrier and roles follow the lengths', () {
    final l = layoutSpeedMap(
      map([
        s(1, 0, barrier: 8, order: 1),
        s(2, 1.5, barrier: 2, order: 2),
        s(3, 4, barrier: 5, order: 3),
        s(4, 8, barrier: 1, order: 4),
      ]),
    );
    final by = {for (final r in l.runners) r.settling.number: r};
    expect(by[4]!.gate, 0);
    expect(by[1]!.gate, 3);
    expect(
      [for (var n = 1; n <= 4; n++) by[n]!.role],
      [RunRole.leader, RunRole.onPace, RunRole.midfield, RunRole.back],
    );
    expect(l.span, 9.5);
  });

  test('an empty map still has a sensible scale', () {
    final l = layoutSpeedMap(map([s(1, null)]));
    expect(l.runners, isEmpty);
    expect(l.lanes, 1);
    expect(l.span, 6);
  });
}
