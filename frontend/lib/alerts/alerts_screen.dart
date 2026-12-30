import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../common/format.dart' as fmt;
import '../common/widgets.dart';
import '../domain/client.dart';
import '../state/providers.dart';
import '../navigation.dart';
import '../style/tokens.dart';

class AlertsScreen extends ConsumerWidget {
  const AlertsScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final value = ref.watch(alertsProvider);
    final unread = ref.watch(unreadProvider);
    return NotificationListener<ScrollNotification>(
      onNotification: (n) {
        if (n.metrics.extentAfter < 400) {
          ref.read(alertsProvider.notifier).loadMore().catchError((Object e) {
            if (context.mounted) showError(context, e);
          });
        }
        return false;
      },
      child: CustomScrollView(
        slivers: [
          SliverToBoxAdapter(
            child: Padding(
              padding: const EdgeInsets.fromLTRB(
                Space.l,
                Space.xl,
                Space.l,
                Space.l,
              ),
              child: PageWidth(
                child: Row(
                  children: [
                    Expanded(child: Text('Alerts', style: Typo.display)),
                    if (unread > 0)
                      TextButton.icon(
                        onPressed: () async {
                          try {
                            await ref
                                .read(alertsProvider.notifier)
                                .markAllRead();
                          } on Object catch (e) {
                            if (context.mounted) showError(context, e);
                          }
                        },
                        icon: const Icon(Icons.done_all, size: 18),
                        label: Text('Mark $unread read'),
                      ),
                  ],
                ),
              ),
            ),
          ),
          ...value.when(
            skipLoadingOnRefresh: true,
            loading: () => [const SliverToBoxAdapter(child: LoadingNotice())],
            error: (e, _) => [
              SliverToBoxAdapter(
                child: ErrorNotice(
                  error: e,
                  onRetry: () => ref.invalidate(alertsProvider),
                ),
              ),
            ],
            data: (s) => s.items.isEmpty
                ? [
                    const SliverToBoxAdapter(
                      child: EmptyNotice(
                        icon: Icons.notifications_none,
                        title: 'No alerts yet',
                        body:
                            'Follow runners in your blackbook, or turn on '
                            'selection alerts in Account.',
                      ),
                    ),
                  ]
                : [
                    SliverPadding(
                      padding: const EdgeInsets.fromLTRB(
                        Space.l,
                        0,
                        Space.l,
                        Space.xxl,
                      ),
                      sliver: SliverList.builder(
                        itemCount: s.items.length + (s.loadingMore ? 1 : 0),
                        itemBuilder: (_, i) => i == s.items.length
                            ? const LoadingNotice()
                            : PageWidth(
                                child: AlertTile(
                                  key: ValueKey(s.items[i].id),
                                  alert: s.items[i],
                                ),
                              ),
                      ),
                    ),
                  ],
          ),
        ],
      ),
    );
  }
}

class AlertTile extends ConsumerWidget {
  const AlertTile({super.key, required this.alert});
  final AlertItem alert;

  static IconData icon(String kind) => switch (kind) {
    'entry' => Icons.how_to_reg_outlined,
    'scratch' => Icons.block,
    'firming' => Icons.trending_down,
    'jump' => Icons.timer_outlined,
    'result' => Icons.flag_outlined,
    'selection' => Icons.auto_awesome,
    _ => Icons.notifications_none,
  };

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final a = alert;
    final now = DateTime.now();
    return Container(
      decoration: const BoxDecoration(
        border: Border(bottom: BorderSide(color: Palette.line)),
      ),
      child: ListTile(
        contentPadding: const EdgeInsets.symmetric(
          horizontal: Space.s,
          vertical: Space.xs,
        ),
        leading: Icon(
          icon(a.kind),
          color: a.read ? Palette.faint : Palette.amber,
        ),
        title: Text(
          a.title,
          style: a.read
              ? Typo.body.copyWith(color: Palette.muted)
              : Typo.heading,
        ),
        subtitle: Text(a.body, style: Typo.small),
        trailing: Column(
          mainAxisAlignment: MainAxisAlignment.center,
          crossAxisAlignment: CrossAxisAlignment.end,
          children: [
            Text(fmt.ago(a.createdAt, now), style: Typo.small),
            if (!a.read) ...[
              const SizedBox(height: Space.xs),
              const DecoratedBox(
                decoration: BoxDecoration(
                  color: Palette.amber,
                  shape: BoxShape.circle,
                ),
                child: SizedBox.square(dimension: 8),
              ),
            ],
          ],
        ),
        onTap: () {
          ref.read(alertsProvider.notifier).markRead(a).ignore();
          if (a.raceId != null) openRace(context, a.raceId!);
        },
      ),
    );
  }
}
