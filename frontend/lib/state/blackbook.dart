import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../data/repositories.dart';
import '../data/requests.dart';
import '../domain/client.dart';
import '../domain/racing.dart';
import 'core.dart';
import 'race_day.dart';

final blackbookProvider =
    AsyncNotifierProvider.autoDispose<Blackbook, List<BlackbookEntry>>(
      Blackbook.new,
    );

class Blackbook extends AutoDisposeAsyncNotifier<List<BlackbookEntry>> {
  BlackbookRepository get _repo => ref.read(blackbookRepositoryProvider);

  @override
  Future<List<BlackbookEntry>> build() => _repo.list();

  Future<void> follow(SubjectType type, int subjectId) =>
      ref.read(blackbookActionsProvider).follow(type, subjectId);

  Future<void> unfollow(int id) async {
    final before = state.valueOrNull;
    if (before != null) {
      state = AsyncData([
        for (final e in before)
          if (e.id != id) e,
      ]);
    }
    try {
      await _repo.unfollow(id);
    } on Object {
      if (before != null) state = AsyncData(before);
      rethrow;
    }
    ref.invalidate(searchProvider);
  }

  Future<void> save(int id, {String? note, AlertPrefs? alerts}) async {
    final updated = await _repo.update(
      id,
      EntryChange(note: note, alerts: alerts),
    );
    final list = state.valueOrNull;
    if (list == null) return;
    state = AsyncData([for (final e in list) e.id == id ? updated : e]);
  }
}

typedef SearchQuery = ({SubjectType type, String q});

final searchProvider = FutureProvider.autoDispose
    .family<List<SearchHit>, SearchQuery>(
      (ref, query) =>
          ref.watch(blackbookRepositoryProvider).search(query.type, query.q),
    );

/// Following from outside the blackbook screen (a race card's follow sheet):
/// not tied to the blackbook list being on screen, and refreshes every view
/// that shows the follow.
final blackbookActionsProvider = Provider(BlackbookActions.new);

class BlackbookActions {
  const BlackbookActions(this._ref);
  final Ref _ref;

  /// Follows a horse, jockey or trainer; [raceId] is the card it was followed
  /// from, which reloads to show the mark.
  Future<void> follow(SubjectType type, int subjectId, {String? raceId}) async {
    await _ref
        .read(blackbookRepositoryProvider)
        .follow(FollowRequest(type, subjectId));
    _ref.invalidate(blackbookProvider);
    _ref.invalidate(searchProvider);
    if (raceId != null) _ref.invalidate(raceCardProvider(raceId));
  }
}
