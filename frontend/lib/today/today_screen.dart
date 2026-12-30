import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../common/format.dart' as fmt;
import '../common/race_bits.dart';
import '../common/widgets.dart';
import '../state/providers.dart';
import '../domain/racing.dart';
import '../navigation.dart';
import '../style/tokens.dart';

typedef NextRace = ({Meeting meeting, RaceSummary race});

/// The open races starting soonest, across all meetings. Races up to five
/// minutes overdue stay in, because the jump is often a little late.
List<NextRace> nextToJump(
  List<Meeting> meetings,
  DateTime now, {
  int count = 8,
}) {
  final cutoff = now.subtract(const Duration(minutes: 5));
  final out = <NextRace>[
    for (final m in meetings)
      for (final r in m.races)
        if (r.status.isOpen && r.start.isAfter(cutoff)) (meeting: m, race: r),
  ]..sort((a, b) => a.race.start.compareTo(b.race.start));
  return out.length > count ? out.sublist(0, count) : out;
}

class TodayScreen extends ConsumerWidget {
  const TodayScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final day = ref.watch(dayProvider);
    final meetings = ref.watch(meetingsProvider(day));
    Future<void> refresh() => ref.refresh(meetingsProvider(day).future);
    return RefreshIndicator(
      onRefresh: refresh,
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
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text('Race day', style: Typo.display),
                    const SizedBox(height: Space.m),
                    const DayPicker(),
                  ],
                ),
              ),
            ),
          ),
          ...meetings.when(
            skipLoadingOnRefresh: true,
            loading: () => [const SliverToBoxAdapter(child: LoadingNotice())],
            error: (e, _) => [
              SliverToBoxAdapter(
                child: ErrorNotice(error: e, onRetry: refresh),
              ),
            ],
            data: (list) => list.isEmpty
                ? [
                    const SliverToBoxAdapter(
                      child: EmptyNotice(
                        icon: Icons.event_busy_outlined,
                        title: 'No meetings on this day',
                        body: 'Fields are loaded each morning.',
                      ),
                    ),
                  ]
                : [
                    SliverToBoxAdapter(child: _NextToJump(meetings: list)),
                    SliverPadding(
                      padding: const EdgeInsets.fromLTRB(
                        Space.l,
                        0,
                        Space.l,
                        Space.xxl,
                      ),
                      sliver: SliverList.builder(
                        itemCount: list.length,
                        itemBuilder: (_, i) => PageWidth(
                          child: Padding(
                            padding: const EdgeInsets.only(bottom: Space.m),
                            child: MeetingCard(
                              key: ValueKey(list[i].id),
                              meeting: list[i],
                            ),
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

class _NextToJump extends StatelessWidget {
  const _NextToJump({required this.meetings});
  final List<Meeting> meetings;

  @override
  Widget build(BuildContext context) {
    final next = nextToJump(meetings, DateTime.now());
    if (next.isEmpty) return const SizedBox.shrink();
    final inset = Layout.inset(MediaQuery.sizeOf(context).width);
    return Padding(
      padding: const EdgeInsets.only(bottom: Space.l),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Padding(
            padding: EdgeInsets.symmetric(horizontal: inset),
            child: const SectionLabel('Next to jump'),
          ),
          SizedBox(
            height: 96,
            child: ListView.separated(
              padding: EdgeInsets.symmetric(horizontal: inset),
              scrollDirection: Axis.horizontal,
              itemCount: next.length,
              separatorBuilder: (_, _) => const SizedBox(width: Space.s),
              itemBuilder: (_, i) =>
                  _NextCard(key: ValueKey(next[i].race.id), next: next[i]),
            ),
          ),
        ],
      ),
    );
  }
}

class _NextCard extends StatelessWidget {
  const _NextCard({super.key, required this.next});
  final NextRace next;

  @override
  Widget build(BuildContext context) {
    final r = next.race;
    return SizedBox(
      width: 176,
      child: Material(
        color: Palette.surface,
        shape: const RoundedRectangleBorder(
          borderRadius: Radii.cardAll,
          side: BorderSide(color: Palette.line),
        ),
        child: InkWell(
          borderRadius: Radii.cardAll,
          onTap: () => openRace(context, r.id),
          child: Padding(
            padding: const EdgeInsets.all(Space.m),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisAlignment: MainAxisAlignment.spaceBetween,
              children: [
                Text(
                  next.meeting.venue,
                  style: Typo.heading,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
                Text(
                  'R${r.number} · ${fmt.metres(r.distance)}',
                  style: Typo.small,
                ),
                Row(
                  children: [
                    Countdown(start: r.start, status: r.status),
                    const Spacer(),
                    if (r.selections > 0)
                      const Icon(
                        Icons.auto_awesome,
                        size: 16,
                        color: Palette.amber,
                      ),
                  ],
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

class MeetingCard extends StatelessWidget {
  const MeetingCard({super.key, required this.meeting});
  final Meeting meeting;

  @override
  Widget build(BuildContext context) => Panel(
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Wrap(
          spacing: Space.s,
          runSpacing: Space.xs,
          crossAxisAlignment: WrapCrossAlignment.center,
          children: [
            Text(meeting.venue, style: Typo.title),
            if (meeting.state != null) Tag(meeting.state!),
            if (meeting.trackCondition != null)
              Tag(meeting.trackCondition!, tone: Palette.turf),
            if (meeting.weather != null)
              Tag(meeting.weather!, tone: Palette.sky),
          ],
        ),
        const SizedBox(height: Space.m),
        Wrap(
          spacing: Space.s,
          runSpacing: Space.s,
          children: [
            for (final r in meeting.races)
              _RaceChip(key: ValueKey(r.id), race: r),
          ],
        ),
      ],
    ),
  );
}

class _RaceChip extends StatelessWidget {
  const _RaceChip({super.key, required this.race});
  final RaceSummary race;

  @override
  Widget build(BuildContext context) {
    final winner = race.winner;
    return Material(
      color: race.status.isOpen ? Palette.raised : Palette.night,
      shape: RoundedRectangleBorder(
        borderRadius: Radii.chipAll,
        side: BorderSide(
          color: race.selections > 0 ? Palette.amberDeep : Palette.line,
        ),
      ),
      child: InkWell(
        borderRadius: Radii.chipAll,
        onTap: () => openRace(context, race.id),
        child: Padding(
          padding: const EdgeInsets.symmetric(
            horizontal: Space.m,
            vertical: Space.s,
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Text('R${race.number}', style: Typo.chip),
                  if (race.selections > 0) ...[
                    const SizedBox(width: Space.xs),
                    const Icon(
                      Icons.auto_awesome,
                      size: 12,
                      color: Palette.amber,
                    ),
                  ],
                ],
              ),
              const SizedBox(height: 2),
              if (winner != null)
                Text(
                  '1st #${winner.number}',
                  style: Typo.small.copyWith(color: Palette.turf),
                )
              else if (race.status.isOpen)
                Countdown(start: race.start, status: race.status)
              else
                Text(race.status.label, style: Typo.small),
            ],
          ),
        ),
      ),
    );
  }
}
