import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../common/format.dart' as fmt;
import '../common/widgets.dart';
import '../domain/client.dart';
import '../state/providers.dart';
import '../style/tokens.dart';

/// Starts Checkout. Leaving for Stripe takes a moment, so it shows progress
/// and reports a failure instead of doing nothing.
class UnlockButton extends ConsumerStatefulWidget {
  const UnlockButton({super.key, this.label = 'Unlock selections'});
  final String label;

  @override
  ConsumerState<UnlockButton> createState() => _UnlockButtonState();
}

class _UnlockButtonState extends ConsumerState<UnlockButton> {
  bool _busy = false;

  Future<void> _go() async {
    setState(() => _busy = true);
    try {
      await ref.read(membershipProvider.notifier).upgrade();
    } on Object catch (e) {
      if (mounted) showError(context, e);
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) => FilledButton.icon(
    onPressed: _busy ? null : _go,
    icon: _busy
        ? const SizedBox.square(
            dimension: 16,
            child: CircularProgressIndicator(strokeWidth: 2),
          )
        : const Icon(Icons.lock_open, size: 18),
    label: Text(widget.label),
  );
}

/// Shown where paid analysis would be: what a member sees, and the way in.
class UnlockNotice extends StatelessWidget {
  const UnlockNotice({super.key, required this.title, required this.body});
  final String title;
  final String body;

  @override
  Widget build(BuildContext context) => Panel(
    child: Padding(
      padding: const EdgeInsets.symmetric(vertical: Space.s),
      child: Column(
        children: [
          const Icon(Icons.lock_outline, color: Palette.amber, size: 28),
          const SizedBox(height: Space.m),
          Text(title, style: Typo.heading, textAlign: TextAlign.center),
          const SizedBox(height: Space.xs),
          Text(body, style: Typo.bodyMuted, textAlign: TextAlign.center),
          const SizedBox(height: Space.l),
          const UnlockButton(),
        ],
      ),
    ),
  );
}

/// The account's membership: the plan, its state, and the way to start or
/// manage it. Hidden when Arion takes no payments.
class MembershipPanel extends ConsumerWidget {
  const MembershipPanel({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final membership = ref.watch(membershipProvider);
    final confirming = ref.watch(checkoutReturnProvider);
    return membership.when(
      loading: () => const SizedBox.shrink(),
      error: (e, _) => Panel(
        child: ErrorNotice(
          error: e,
          onRetry: () => ref.invalidate(membershipProvider),
        ),
      ),
      data: (m) => !m.enabled
          ? const SizedBox.shrink()
          : Panel(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  SectionLabel(
                    'Membership',
                    trailing: Tag(
                      m.premium ? 'Member' : m.statusLabel,
                      tone: m.paymentDue
                          ? Palette.coral
                          : m.premium
                          ? Palette.turf
                          : Palette.muted,
                    ),
                  ),
                  Text(_summary(m, confirming), style: Typo.body),
                  if (m.plan != null && m.canUpgrade) ...[
                    const SizedBox(height: Space.xs),
                    Text(
                      '${m.plan!.label}. Cancel any time.',
                      style: Typo.small,
                    ),
                  ],
                  const SizedBox(height: Space.l),
                  Wrap(
                    spacing: Space.m,
                    runSpacing: Space.s,
                    children: [
                      if (m.canUpgrade && !confirming)
                        const UnlockButton(label: 'Become a member'),
                      if (m.canManage) const _ManageButton(),
                    ],
                  ),
                ],
              ),
            ),
    );
  }

  static String _summary(Membership m, bool confirming) {
    if (!m.premium && confirming) {
      return 'Thanks! Confirming your payment with Stripe…';
    }
    if (m.paymentDue) {
      return 'Your last payment did not go through. Update your card to keep '
          'your selections.';
    }
    if (m.premium && m.status == 'none') {
      return 'Your account includes every selection and its analysis.';
    }
    if (m.premium) {
      final end = fmt.date(m.renewsAt);
      return m.cancelAtPeriodEnd
          ? 'Your membership ends on $end.'
          : 'Every selection with its runner, reasons and analysis. '
                'Renews on $end.';
    }
    return 'Members see each selection’s runner, the reasons behind it, '
        'every rule’s verdict and the model’s view, and get selection '
        'alerts. Speed maps, live prices and your blackbook stay free.';
  }
}

class _ManageButton extends ConsumerStatefulWidget {
  const _ManageButton();

  @override
  ConsumerState<_ManageButton> createState() => _ManageButtonState();
}

class _ManageButtonState extends ConsumerState<_ManageButton> {
  bool _busy = false;

  Future<void> _go() async {
    setState(() => _busy = true);
    try {
      await ref.read(membershipProvider.notifier).manage();
    } on Object catch (e) {
      if (mounted) showError(context, e);
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) => OutlinedButton(
    onPressed: _busy ? null : _go,
    child: const Text('Manage billing'),
  );
}
