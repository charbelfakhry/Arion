import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../data/repositories.dart';
import '../data/requests.dart';
import '../domain/client.dart';
import '../domain/live.dart';
import 'core.dart';
import 'live.dart';
import 'session.dart';

final alertsProvider = AsyncNotifierProvider<Alerts, AlertsState>(Alerts.new);

class AlertsState {
  const AlertsState({
    required this.unread,
    required this.items,
    this.next,
    this.loadingMore = false,
  });
  final int unread;
  final List<AlertItem> items;
  final int? next;
  final bool loadingMore;

  AlertsState copyWith({
    int? unread,
    List<AlertItem>? items,
    int? Function()? next,
    bool? loadingMore,
  }) => AlertsState(
    unread: unread ?? this.unread,
    items: items ?? this.items,
    next: next == null ? this.next : next(),
    loadingMore: loadingMore ?? this.loadingMore,
  );
}

/// The inbox: the first page, older pages on demand, and live arrivals.
class Alerts extends AsyncNotifier<AlertsState> {
  AlertRepository get _repo => ref.read(alertRepositoryProvider);

  /// Alerts that arrive live, for the shell to announce.
  final _arrivals = StreamController<AlertItem>.broadcast();
  Stream<AlertItem> get arrivals => _arrivals.stream;

  @override
  Future<AlertsState> build() async {
    final signedIn = ref.watch(
      sessionProvider.select((s) => s.valueOrNull?.id),
    );
    if (signedIn == null) return const AlertsState(unread: 0, items: []);
    final sub = ref.read(liveBusProvider).stream.listen((e) {
      if (e is AlertArrived) _arrived(e.alert);
    });
    ref.onDispose(sub.cancel);
    final page = await _repo.page();
    return AlertsState(
      unread: page.unread,
      items: page.alerts,
      next: page.next,
    );
  }

  void _arrived(AlertItem alert) {
    final s = state.valueOrNull;
    if (s == null || s.items.any((a) => a.id == alert.id)) return;
    state = AsyncData(
      s.copyWith(unread: s.unread + 1, items: [alert, ...s.items]),
    );
    _arrivals.add(alert);
  }

  Future<void> loadMore() async {
    final s = state.valueOrNull;
    final before = s?.next;
    if (s == null || before == null || s.loadingMore) return;
    state = AsyncData(s.copyWith(loadingMore: true));
    try {
      final page = await _repo.page(before: before);
      final now = state.valueOrNull ?? s;
      state = AsyncData(
        now.copyWith(
          items: [...now.items, ...page.alerts],
          next: () => page.next,
          loadingMore: false,
        ),
      );
    } on Object {
      state = AsyncData((state.valueOrNull ?? s).copyWith(loadingMore: false));
      rethrow;
    }
  }

  Future<void> markAllRead() async {
    final s = state.valueOrNull;
    if (s == null || s.items.isEmpty) return;
    final unread = await _repo.markRead(MarkRead.upTo(s.items.first.id));
    state = AsyncData(
      s.copyWith(
        unread: unread,
        items: [for (final a in s.items) a.read ? a : a.markedRead()],
      ),
    );
  }

  Future<void> markRead(AlertItem alert) async {
    if (alert.read) return;
    final unread = await _repo.markRead(MarkRead.ids([alert.id]));
    final s = state.valueOrNull;
    if (s == null) return;
    state = AsyncData(
      s.copyWith(
        unread: unread,
        items: [for (final a in s.items) a.id == alert.id ? a.markedRead() : a],
      ),
    );
  }
}

final unreadProvider = Provider<int>(
  (ref) => ref.watch(alertsProvider.select((s) => s.valueOrNull?.unread)) ?? 0,
);
