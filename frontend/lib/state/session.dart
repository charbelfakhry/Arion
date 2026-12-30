import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../data/repositories.dart';
import '../data/requests.dart';
import '../domain/client.dart';
import 'core.dart';

/// The signed-in client; null when signed out.
final sessionProvider = AsyncNotifierProvider<Session, Profile?>(Session.new);

class Session extends AsyncNotifier<Profile?> {
  AccountRepository get _repo => ref.read(accountRepositoryProvider);

  @override
  Future<Profile?> build() => _repo.me();

  Future<void> signIn(String email, String password) async {
    state = AsyncData(await _repo.signIn(SignInRequest(email, password)));
  }

  Future<void> register(String email, String password, String name) async {
    state = AsyncData(
      await _repo.register(RegisterRequest(email, password, name)),
    );
  }

  Future<void> updateProfile({
    String? displayName,
    bool? notifySelections,
  }) async {
    state = AsyncData(
      await _repo.update(
        ProfileChange(
          displayName: displayName,
          notifySelections: notifySelections,
        ),
      ),
    );
  }

  /// Reads the profile again, e.g. after a payment changed what it may see.
  Future<void> refresh() async {
    final me = await _repo.me();
    if (state.valueOrNull != null) state = AsyncData(me);
  }

  /// Changes the password; the server signs every other session out.
  Future<void> changePassword(String current, String next) =>
      _repo.changePassword(PasswordChange(current, next));

  Future<void> signOut() async {
    try {
      // While still signed in, so the server forgets this browser too.
      await ref.read(pushRepositoryProvider).disable();
    } on Object {
      // Push is best effort; signing out must still happen.
    }
    try {
      await _repo.signOut();
    } finally {
      state = const AsyncData(null);
    }
  }

  Future<void> close(String password) async {
    await _repo.close(PasswordConfirm(password));
    try {
      // The server dropped its push subscriptions with the account; drop
      // this browser's too.
      await ref.read(pushRepositoryProvider).forgetBrowser();
    } on Object {
      // Best effort.
    }
    state = const AsyncData(null);
  }

  /// The server answered 401: the session expired or was ended elsewhere.
  void sessionEnded() {
    if (state.valueOrNull != null) state = const AsyncData(null);
  }
}

final isAdminProvider = Provider<bool>(
  (ref) =>
      ref.watch(sessionProvider.select((s) => s.valueOrNull?.isAdmin)) ?? false,
);

/// Sees selections and their analysis. Race cards, the selections list and
/// the live connection watch it, so a new subscription shows at once.
final isPremiumProvider = Provider<bool>(
  (ref) =>
      ref.watch(sessionProvider.select((s) => s.valueOrNull?.premium)) ?? false,
);
