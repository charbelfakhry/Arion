import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../data/repositories.dart';
import '../domain/client.dart';
import 'core.dart';
import 'session.dart';

/// The client's membership, and the way to start or manage it.
final membershipProvider =
    AsyncNotifierProvider.autoDispose<MembershipNotifier, Membership>(
      MembershipNotifier.new,
    );

class MembershipNotifier extends AutoDisposeAsyncNotifier<Membership> {
  /// After Checkout, Stripe's webhook usually lands within seconds; the app
  /// asks a bounded number of times rather than waiting forever.
  static const confirmTries = 15;
  static const confirmEvery = Duration(seconds: 2);

  BillingRepository get _repo => ref.read(billingRepositoryProvider);
  bool _gone = false;
  bool _confirming = false;

  @override
  Future<Membership> build() async {
    _gone = false;
    ref.onDispose(() => _gone = true);
    final m = await _repo.status();
    if (m.premium) {
      _settled(m);
    } else if (ref.read(checkoutReturnProvider) && !_confirming) {
      unawaited(_confirm());
    }
    return m;
  }

  /// Sends the client to Stripe's Checkout.
  Future<void> upgrade() => _repo.checkout();

  /// Sends the client to Stripe's billing portal.
  Future<void> manage() => _repo.portal();

  Future<void> _confirm() async {
    _confirming = true;
    try {
      for (var i = 0; i < confirmTries; i++) {
        await Future<void>.delayed(confirmEvery);
        if (_gone) return;
        final Membership m;
        try {
          m = await _repo.status();
        } on Object {
          continue; // a dropped request is just one try
        }
        if (_gone) return;
        if (m.premium) {
          state = AsyncData(m);
          _settled(m);
          return;
        }
      }
      // Not confirmed yet: stop saying so; the status shown is the server's.
      ref.read(checkoutReturnProvider.notifier).state = false;
    } finally {
      _confirming = false;
    }
  }

  /// Paid: the return from Checkout is done, and the profile (which every
  /// paid screen watches) learns of it.
  void _settled(Membership m) {
    if (!ref.read(checkoutReturnProvider)) {
      if (!(ref.read(sessionProvider).valueOrNull?.premium ?? true)) {
        unawaited(ref.read(sessionProvider.notifier).refresh());
      }
      return;
    }
    // Not during build: a provider may not change another while building.
    scheduleMicrotask(() {
      ref.read(checkoutReturnProvider.notifier).state = false;
      _repo.forgetCheckoutReturn();
      unawaited(ref.read(sessionProvider.notifier).refresh());
    });
  }
}
