import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../common/format.dart' as fmt;
import '../common/widgets.dart';
import '../domain/client.dart';
import '../state/providers.dart';
import '../style/tokens.dart';

/// Operational health for administrators: the feed, races, jobs, the event
/// stream, the model and push delivery.
class AdminScreen extends ConsumerWidget {
  const AdminScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    if (!ref.watch(isAdminProvider)) {
      return const EmptyNotice(
        icon: Icons.lock_outline,
        title: 'Administrators only',
      );
    }
    final health = ref.watch(healthProvider);
    Future<void> refresh() => ref.refresh(healthProvider.future);
    return RefreshIndicator(
      onRefresh: refresh,
      child: ListView(
        padding: const EdgeInsets.fromLTRB(
          Space.l,
          Space.xl,
          Space.l,
          Space.xxl,
        ),
        children: [
          PageWidth(
            child: Row(
              children: [
                Expanded(child: Text('Health', style: Typo.display)),
                IconButton(
                  tooltip: 'Refresh',
                  onPressed: refresh,
                  icon: const Icon(Icons.refresh, color: Palette.muted),
                ),
              ],
            ),
          ),
          const SizedBox(height: Space.l),
          PageWidth(
            child: AsyncBody(
              value: health,
              onRetry: refresh,
              data: (h) => _HealthView(health: h),
            ),
          ),
        ],
      ),
    );
  }
}

class _HealthView extends StatelessWidget {
  const _HealthView({required this.health});
  final Health health;

  @override
  Widget build(BuildContext context) {
    final h = health;
    final now = DateTime.now();
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Panel(
          child: Row(
            children: [
              Icon(
                h.ok ? Icons.check_circle : Icons.error_outline,
                color: h.ok ? Palette.turf : Palette.amber,
                size: 32,
              ),
              const SizedBox(width: Space.m),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      h.ok ? 'All systems normal' : 'Degraded',
                      style: Typo.title,
                    ),
                    Text(
                      'Checked ${fmt.clock(h.checkedAt)}',
                      style: Typo.small,
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: Space.m),
        Wrap(
          spacing: Space.m,
          runSpacing: Space.m,
          children: [
            _Metric('Races next 24h', '${h.upcoming24h}'),
            _Metric(
              'Stalled races',
              '${h.stalledRaces}',
              bad: h.stalledRaces > 0,
            ),
            _Metric('Event lag', '${h.eventLag}', bad: h.eventLag > 1000),
            _Metric('Selections 24h', '${h.selections24h}'),
            _Metric('Live clients', '${h.liveSubscribers}'),
            _Metric(
              'Push',
              h.pushEnabled ? '${h.pushSubscriptions} subs' : 'Off',
              bad: h.pushBacklog > 0,
            ),
            _Metric('Clients', '${h.clients}'),
          ],
        ),
        const SizedBox(height: Space.m),
        Panel(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const SectionLabel('Feed, last hour'),
              if (h.feed.isEmpty)
                Text('No calls in the last hour.', style: Typo.bodyMuted),
              for (final f in h.feed)
                Padding(
                  padding: const EdgeInsets.symmetric(vertical: Space.xs),
                  child: Row(
                    children: [
                      Expanded(child: Text(f.source, style: Typo.body)),
                      Text(
                        '${f.calls} calls  ·  p50 ${f.p50 ?? fmt.missing}ms'
                        '  ·  p95 ${f.p95 ?? fmt.missing}ms  ·  ',
                        style: Typo.small,
                      ),
                      Text(
                        '${fmt.percent(f.failureRate, digits: 1)} failed',
                        style: Typo.small.copyWith(
                          color: f.failureRate > 0.2
                              ? Palette.coral
                              : Palette.muted,
                        ),
                      ),
                    ],
                  ),
                ),
            ],
          ),
        ),
        const SizedBox(height: Space.m),
        Panel(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const SectionLabel('Model'),
              if (h.models.isEmpty)
                Text('No model trained yet.', style: Typo.bodyMuted),
              for (final m in h.models)
                Padding(
                  padding: const EdgeInsets.symmetric(vertical: Space.xs),
                  child: Row(
                    children: [
                      Expanded(child: Text(m.version, style: Typo.body)),
                      if (m.races != null)
                        Text('${m.races} races  ·  ', style: Typo.small),
                      Tag(
                        m.status,
                        tone: m.status == 'active' ? Palette.turf : Palette.sky,
                      ),
                    ],
                  ),
                ),
            ],
          ),
        ),
        const SizedBox(height: Space.m),
        Panel(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const SectionLabel('Jobs'),
              if (h.jobs.isEmpty)
                Text('No recent jobs.', style: Typo.bodyMuted),
              for (final j in h.jobs)
                Padding(
                  padding: const EdgeInsets.symmetric(vertical: Space.xs),
                  child: Row(
                    children: [
                      Expanded(
                        child: Text(
                          '${j.job}  ${j.key}',
                          style: Typo.body,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                        ),
                      ),
                      Text(fmt.ago(j.updatedAt, now), style: Typo.small),
                      const SizedBox(width: Space.s),
                      Tag(
                        j.status,
                        tone: switch (j.status) {
                          'done' => Palette.turf,
                          'failed' => Palette.coral,
                          _ => Palette.sky,
                        },
                      ),
                    ],
                  ),
                ),
            ],
          ),
        ),
      ],
    );
  }
}

class _Metric extends StatelessWidget {
  const _Metric(this.label, this.value, {this.bad = false});
  final String label;
  final String value;
  final bool bad;

  @override
  Widget build(BuildContext context) => SizedBox(
    width: 168,
    child: Panel(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(label.toUpperCase(), style: Typo.label),
          const SizedBox(height: Space.xs),
          Text(
            value,
            style: Typo.figureLarge.copyWith(
              color: bad ? Palette.amber : Palette.ink,
            ),
          ),
        ],
      ),
    ),
  );
}
