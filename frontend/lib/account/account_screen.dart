import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../common/widgets.dart';
import '../domain/client.dart';
import '../state/providers.dart';
import '../style/tokens.dart';
import 'membership.dart';

class AccountScreen extends ConsumerWidget {
  const AccountScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final profile = ref.watch(sessionProvider).valueOrNull;
    if (profile == null) return const SizedBox.shrink();
    return ListView(
      padding: const EdgeInsets.fromLTRB(Space.l, Space.xl, Space.l, Space.xxl),
      children: [
        PageWidth(
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 640),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Text('Account', style: Typo.display),
                const SizedBox(height: Space.l),
                _ProfilePanel(profile: profile),
                const SizedBox(height: Space.l),
                const MembershipPanel(),
                const SizedBox(height: Space.l),
                const _NotificationsPanel(),
                const SizedBox(height: Space.l),
                const _PasswordPanel(),
                const SizedBox(height: Space.l),
                const _ClosePanel(),
              ],
            ),
          ),
        ),
      ],
    );
  }
}

class _ProfilePanel extends ConsumerStatefulWidget {
  const _ProfilePanel({required this.profile});
  final Profile profile;

  @override
  ConsumerState<_ProfilePanel> createState() => _ProfilePanelState();
}

class _ProfilePanelState extends ConsumerState<_ProfilePanel> {
  late final _name = TextEditingController(text: widget.profile.displayName);

  @override
  void dispose() {
    _name.dispose();
    super.dispose();
  }

  Future<void> _save() async {
    final name = _name.text.trim();
    if (name.isEmpty || name == widget.profile.displayName) return;
    try {
      await ref.read(sessionProvider.notifier).updateProfile(displayName: name);
      if (mounted) showMessage(context, 'Name saved.');
    } on Object catch (e) {
      if (mounted) showError(context, e);
    }
  }

  @override
  Widget build(BuildContext context) {
    final p = widget.profile;
    return Panel(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              CircleAvatar(
                radius: 24,
                backgroundColor: Palette.turfDeep,
                child: Text(
                  p.initials,
                  style: Typo.heading.copyWith(color: Palette.turf),
                ),
              ),
              const SizedBox(width: Space.m),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(p.displayName, style: Typo.title),
                    Text(p.email, style: Typo.small),
                  ],
                ),
              ),
              if (p.isAdmin) const Tag('Admin', tone: Palette.amber),
            ],
          ),
          const SizedBox(height: Space.l),
          TextField(
            controller: _name,
            maxLength: 60,
            decoration: const InputDecoration(labelText: 'Display name'),
            onSubmitted: (_) => _save(),
          ),
          Wrap(
            alignment: WrapAlignment.spaceBetween,
            crossAxisAlignment: WrapCrossAlignment.center,
            spacing: Space.s,
            runSpacing: Space.s,
            children: [
              TextButton(onPressed: _save, child: const Text('Save name')),
              OutlinedButton.icon(
                onPressed: () async {
                  try {
                    await ref.read(sessionProvider.notifier).signOut();
                  } on Object catch (e) {
                    if (context.mounted) showError(context, e);
                  }
                },
                icon: const Icon(Icons.logout, size: 18),
                label: const Text('Sign out'),
              ),
            ],
          ),
        ],
      ),
    );
  }
}

class _NotificationsPanel extends ConsumerStatefulWidget {
  const _NotificationsPanel();

  @override
  ConsumerState<_NotificationsPanel> createState() =>
      _NotificationsPanelState();
}

class _NotificationsPanelState extends ConsumerState<_NotificationsPanel> {
  bool _busy = false;

  Future<void> _toggle(bool on) async {
    setState(() => _busy = true);
    final push = ref.read(pushStateProvider.notifier);
    try {
      if (on) {
        final state = await push.enable();
        if (mounted && state == PushState.blocked) {
          showMessage(
            context,
            'Notifications are blocked for this site. Allow them in your '
            'browser’s site settings, then try again.',
          );
        }
      } else {
        await push.disable();
      }
    } on Object catch (e) {
      if (mounted) showError(context, e);
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final notify = ref.watch(
      sessionProvider.select((s) => s.valueOrNull?.notifySelections ?? false),
    );
    final premium = ref.watch(isPremiumProvider);
    final push = ref.watch(pushStateProvider).valueOrNull;
    final (pushLabel, pushNote) = switch (push) {
      PushState.unsupported => (
        false,
        'This browser cannot receive push notifications. Alerts still '
            'appear here in the app.',
      ),
      PushState.blocked => (false, 'Blocked in your browser’s site settings.'),
      PushState.on => (true, 'This browser receives your alerts.'),
      PushState.off ||
      null => (false, 'Get alerts on this device even when Arion is closed.'),
    };
    final canToggle = !_busy && push != null && push != PushState.unsupported;
    return Panel(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const SectionLabel('Notifications'),
          SwitchListTile(
            contentPadding: EdgeInsets.zero,
            title: Text('Selection alerts', style: Typo.body),
            subtitle: Text(
              premium
                  ? 'An alert each time Arion publishes a high-confidence '
                        'selection.'
                  : 'For members: an alert each time Arion publishes a '
                        'high-confidence selection.',
              style: Typo.small,
            ),
            value: premium && notify,
            onChanged: !premium
                ? null
                : (on) async {
                    try {
                      await ref
                          .read(sessionProvider.notifier)
                          .updateProfile(notifySelections: on);
                    } on Object catch (e) {
                      if (context.mounted) showError(context, e);
                    }
                  },
          ),
          SwitchListTile(
            contentPadding: EdgeInsets.zero,
            title: Text('Push to this browser', style: Typo.body),
            subtitle: Text(pushNote, style: Typo.small),
            value: pushLabel,
            onChanged: canToggle ? _toggle : null,
          ),
        ],
      ),
    );
  }
}

class _PasswordPanel extends ConsumerStatefulWidget {
  const _PasswordPanel();

  @override
  ConsumerState<_PasswordPanel> createState() => _PasswordPanelState();
}

class _PasswordPanelState extends ConsumerState<_PasswordPanel> {
  final _current = TextEditingController();
  final _next = TextEditingController();
  bool _busy = false;

  @override
  void dispose() {
    _current.dispose();
    _next.dispose();
    super.dispose();
  }

  Future<void> _change() async {
    if (_next.text.length < 10) {
      showMessage(context, 'Use at least 10 characters.');
      return;
    }
    setState(() => _busy = true);
    try {
      await ref
          .read(sessionProvider.notifier)
          .changePassword(_current.text, _next.text);
      _current.clear();
      _next.clear();
      if (mounted) {
        showMessage(
          context,
          'Password changed. Other devices have been signed out.',
        );
      }
    } on Object catch (e) {
      if (mounted) showError(context, e);
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) => Panel(
    child: AutofillGroup(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const SectionLabel('Password'),
          TextField(
            controller: _current,
            obscureText: true,
            autofillHints: const [AutofillHints.password],
            decoration: const InputDecoration(labelText: 'Current password'),
          ),
          const SizedBox(height: Space.m),
          TextField(
            controller: _next,
            obscureText: true,
            autofillHints: const [AutofillHints.newPassword],
            decoration: const InputDecoration(
              labelText: 'New password',
              helperText: 'At least 10 characters',
            ),
          ),
          const SizedBox(height: Space.m),
          Align(
            alignment: Alignment.centerRight,
            child: FilledButton(
              onPressed: _busy ? null : _change,
              child: const Text('Change password'),
            ),
          ),
        ],
      ),
    ),
  );
}

class _ClosePanel extends ConsumerWidget {
  const _ClosePanel();

  Future<void> _confirm(BuildContext context, WidgetRef ref) async {
    final password = TextEditingController();
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: Palette.surface,
        title: Text('Close your account?', style: Typo.title),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              'Your blackbook, alerts and push subscriptions are deleted. '
              'This cannot be undone.',
              style: Typo.bodyMuted,
            ),
            const SizedBox(height: Space.l),
            TextField(
              controller: password,
              obscureText: true,
              decoration: const InputDecoration(labelText: 'Password'),
            ),
          ],
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('Keep account'),
          ),
          FilledButton(
            style: FilledButton.styleFrom(backgroundColor: Palette.coral),
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('Close account'),
          ),
        ],
      ),
    );
    final text = password.text;
    password.dispose();
    if (ok != true) return;
    try {
      await ref.read(sessionProvider.notifier).close(text);
    } on Object catch (e) {
      if (context.mounted) showError(context, e);
    }
  }

  @override
  Widget build(BuildContext context, WidgetRef ref) => Panel(
    child: Row(
      children: [
        Expanded(
          child: Text(
            'Close account and delete your data',
            style: Typo.bodyMuted,
          ),
        ),
        TextButton(
          style: TextButton.styleFrom(foregroundColor: Palette.coral),
          onPressed: () => _confirm(context, ref),
          child: const Text('Close account'),
        ),
      ],
    ),
  );
}
