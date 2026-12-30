import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../domain/live.dart';
import 'core.dart';
import 'session.dart';

/// Every live event, from whichever connection is open.
final liveBusProvider = Provider<StreamController<LiveEvent>>((ref) {
  final bus = StreamController<LiveEvent>.broadcast();
  ref.onDispose(bus.close);
  return bus;
});

/// The races on screen. Changes settle for a moment before the connection is
/// replaced, so moving from one race to the next reconnects once.
final liveRacesProvider = NotifierProvider<LiveRaces, Set<String>>(
  LiveRaces.new,
);

class LiveRaces extends Notifier<Set<String>> {
  static const settle = Duration(milliseconds: 300);
  final _counts = <String, int>{};
  Timer? _timer;

  @override
  Set<String> build() {
    ref.onDispose(() => _timer?.cancel());
    return const {};
  }

  void add(String raceId) {
    _counts.update(raceId, (n) => n + 1, ifAbsent: () => 1);
    _schedule();
  }

  void remove(String raceId) {
    final n = (_counts[raceId] ?? 0) - 1;
    if (n <= 0) {
      _counts.remove(raceId);
    } else {
      _counts[raceId] = n;
    }
    _schedule();
  }

  void _schedule() {
    _timer?.cancel();
    _timer = Timer(settle, () {
      final next = Set<String>.unmodifiable(_counts.keys.take(24));
      if (next.length != state.length || !next.containsAll(state)) {
        state = next;
      }
    });
  }
}

/// Whether the live connection is up (null before the first answer).
final liveConnectedProvider = StateProvider<bool?>((ref) => null);

/// The one live connection, open while signed in: alerts always, plus the
/// races on screen. Watched by the app shell, which keeps it alive.
final liveConnectionProvider = Provider<void>((ref) {
  final signedIn = ref.watch(
    sessionProvider.select((s) => s.valueOrNull != null),
  );
  if (!signedIn) return;
  // The server fixes what a stream may carry when it opens (selection
  // teasers or the full pick), so a change of membership reconnects.
  ref.watch(isPremiumProvider);
  final races = ref.watch(liveRacesProvider);
  final live = ref.read(liveRepositoryProvider).open(races);
  final bus = ref.read(liveBusProvider);
  final connected = ref.read(liveConnectedProvider.notifier);
  final subs = [
    live.events.listen(bus.add),
    live.connected.listen((up) => connected.state = up),
  ];
  ref.onDispose(() {
    for (final s in subs) {
      s.cancel();
    }
    live.close();
  });
});
