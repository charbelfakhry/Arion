import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../domain/live.dart';
import '../domain/racing.dart';
import 'core.dart';
import 'live.dart';
import 'session.dart';

final meetingsProvider = FutureProvider.autoDispose
    .family<List<Meeting>, DateTime>(
      (ref, day) => ref.watch(racingRepositoryProvider).meetings(day),
    );

/// Watches [isPremiumProvider]: a new subscription reloads the teasers whole.
final selectionsProvider = FutureProvider.autoDispose
    .family<SelectionDay, DateTime>((ref, day) {
      ref.watch(isPremiumProvider);
      return ref.watch(racingRepositoryProvider).selections(day);
    });

final resultsProvider = FutureProvider.autoDispose
    .family<List<DayResult>, DateTime>(
      (ref, day) => ref.watch(racingRepositoryProvider).results(day),
    );

final speedMapProvider = FutureProvider.autoDispose.family<SpeedMap, String>(
  (ref, raceId) => ref.watch(racingRepositoryProvider).speedMap(raceId),
);

final raceCardProvider = AsyncNotifierProvider.autoDispose
    .family<RaceCardNotifier, RaceCard, String>(RaceCardNotifier.new);

/// A race card kept current by the live stream: events are buffered for
/// short windows and applied as one state change.
class RaceCardNotifier
    extends AutoDisposeFamilyAsyncNotifier<RaceCard, String> {
  static const batch = Duration(milliseconds: 120);

  final _pending = <RaceEvent>[];
  Timer? _timer;
  bool _reloading = false;
  bool _gone = false;

  @override
  Future<RaceCard> build(String raceId) async {
    ref.watch(isPremiumProvider); // a new subscription reloads the card whole
    _gone = false;
    final watched = ref.read(liveRacesProvider.notifier);
    final sub = ref.read(liveBusProvider).stream.listen(_onEvent);
    // Not during build: a provider may not change another while building.
    scheduleMicrotask(() => watched.add(raceId));
    ref.onDispose(() {
      _gone = true;
      sub.cancel();
      _timer?.cancel();
      watched.remove(raceId);
    });
    final card = await ref.read(racingRepositoryProvider).card(raceId);
    // Events that arrived while loading; re-applying one the snapshot already
    // includes is harmless, because each sets an absolute value.
    final patched = applyEvents(card, List.of(_pending));
    _pending.clear();
    return patched.card;
  }

  void _onEvent(LiveEvent e) {
    if (e is Resync) {
      _reload();
    } else if (e is RaceEvent && e.raceId == arg) {
      _pending.add(e);
      _timer ??= Timer(batch, _flush);
    }
  }

  void _flush() {
    _timer = null;
    final card = state.valueOrNull;
    if (card == null || _gone) return; // build() applies them on load
    final patched = applyEvents(card, _pending);
    _pending.clear();
    state = AsyncData(patched.card);
    if (patched.scratched) ref.invalidate(speedMapProvider(arg));
    if (patched.reload) _reload();
  }

  /// Fetches a fresh card without showing a loading state.
  Future<void> _reload() async {
    if (_reloading || _gone) return;
    _reloading = true;
    try {
      final fresh = await ref.read(racingRepositoryProvider).card(arg);
      if (_gone) return;
      final seen = state.valueOrNull?.lastEventId ?? 0;
      state = AsyncData(fresh.copyWith(lastEventId: seen));
      ref.invalidate(speedMapProvider(arg));
    } on Object {
      // Keep showing the last good card; the next event or visit retries.
    } finally {
      _reloading = false;
    }
  }
}
