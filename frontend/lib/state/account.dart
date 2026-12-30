import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../data/repositories.dart';
import '../domain/client.dart';
import 'core.dart';

/// This browser's push state, and turning it on or off.
final pushStateProvider =
    AsyncNotifierProvider.autoDispose<PushSettings, PushState>(
      PushSettings.new,
    );

class PushSettings extends AutoDisposeAsyncNotifier<PushState> {
  PushRepository get _repo => ref.read(pushRepositoryProvider);

  @override
  Future<PushState> build() => _repo.state();

  /// Returns the resulting state: [PushState.blocked] if the browser refused.
  Future<PushState> enable() async {
    try {
      final result = await _repo.enable();
      state = AsyncData(result);
      return result;
    } on Object {
      ref.invalidateSelf();
      rethrow;
    }
  }

  Future<void> disable() async {
    try {
      await _repo.disable();
    } finally {
      ref.invalidateSelf();
    }
  }
}

final healthProvider = FutureProvider.autoDispose<Health>(
  (ref) => ref.watch(adminRepositoryProvider).health(),
);
