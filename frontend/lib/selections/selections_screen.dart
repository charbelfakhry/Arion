import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../common/format.dart' as fmt;
import '../common/race_bits.dart';
import '../account/membership.dart';
import '../common/widgets.dart';
import '../state/providers.dart';
import '../domain/racing.dart';
import '../navigation.dart';
import '../race/runner_row.dart';
import '../style/tokens.dart';

class SelectionsScreen extends ConsumerWidget {
  const SelectionsScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final day = ref.watch(dayProvider);
    final value = ref.watch(selectionsProvider(day));
    Future<void> refresh() => ref.refresh(selectionsProvider(day).future);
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
                    Text('Selections', style: Typo.display),
                    const SizedBox(height: Space.m),
                    const DayPicker(),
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
                child: ErrorNotice(error: e, onRetry: refresh),
              ),
            ],
            data: (d) => d.selections.isEmpty
                ? [
                    const SliverToBoxAdapter(
                      child: EmptyNotice(
                        icon: Icons.auto_awesome_outlined,
                        title: 'No selections on this day yet',
                        body: 'Each one is published an hour before its race.',
                      ),
                    ),
                  ]
                : [
                    SliverToBoxAdapter(
                      child: Padding(
                        padding: const EdgeInsets.symmetric(
                          horizontal: Space.l,
                        ),
                        child: PageWidth(child: SummaryStrip(day: d)),
                      ),
                    ),
                    if (d.hasLocked)
                      const SliverToBoxAdapter(
                        child: Padding(
                          padding: EdgeInsets.fromLTRB(
                            Space.l,
                            Space.l,
                            Space.l,
                            0,
                          ),
                          child: PageWidth(
                            child: UnlockNotice(
                              title: 'See today’s runners',
                              body:
                                  'Members see the runner, price and reasons '
                                  'for every selection, and get an alert '
                                  'when a high-confidence one is published.',
                            ),
                          ),
                        ),
                      ),
                    SliverPadding(
                      padding: const EdgeInsets.fromLTRB(
                        Space.l,
                        Space.l,
                        Space.l,
                        Space.xxl,
                      ),
                      sliver: SliverList.builder(
                        itemCount: d.selections.length,
                        itemBuilder: (_, i) => PageWidth(
                          child: Padding(
                            padding: const EdgeInsets.only(bottom: Space.s),
                            child: SelectionTile(
                              key: ValueKey(d.selections[i].id),
                              selection: d.selections[i],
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

/// The day so far: how many, settled, strike rate and level-stakes units.
class SummaryStrip extends StatelessWidget {
  const SummaryStrip({super.key, required this.day});
  final SelectionDay day;

  @override
  Widget build(BuildContext context) => Panel(
    child: Wrap(
      spacing: Space.xxl,
      runSpacing: Space.m,
      children: [
        _Stat('Selections', '${day.count}'),
        _Stat('Settled', '${day.settled}'),
        _Stat('Won', '${day.won}'),
        _Stat('Placed', '${day.placed}'),
        _Stat('Strike rate', fmt.percent(day.strikeRate)),
        _Stat(
          'Units',
          fmt.units(day.units),
          tone: day.units > 0
              ? Palette.turf
              : day.units < 0
              ? Palette.coral
              : Palette.ink,
        ),
      ],
    ),
  );
}

class _Stat extends StatelessWidget {
  const _Stat(this.label, this.value, {this.tone = Palette.ink});
  final String label;
  final String value;
  final Color tone;

  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Text(label.toUpperCase(), style: Typo.label),
      const SizedBox(height: 2),
      Text(value, style: Typo.figureLarge.copyWith(color: tone)),
    ],
  );
}

class SelectionTile extends StatelessWidget {
  const SelectionTile({super.key, required this.selection});
  final DaySelection selection;

  @override
  Widget build(BuildContext context) {
    final s = selection;
    final tone = selectionTone(s.kind);
    return Material(
      color: Palette.surface,
      shape: const RoundedRectangleBorder(
        borderRadius: Radii.cardAll,
        side: BorderSide(color: Palette.line),
      ),
      clipBehavior: Clip.antiAlias,
      child: InkWell(
        onTap: () => openRace(context, s.raceId),
        child: Container(
          decoration: BoxDecoration(
            border: Border(left: BorderSide(color: tone, width: 3)),
          ),
          padding: const EdgeInsets.all(Space.l),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Flexible(
                    child: Text(
                      '${s.venue}  R${s.raceNumber}',
                      style: Typo.small.copyWith(color: Palette.ink),
                      overflow: TextOverflow.ellipsis,
                    ),
                  ),
                  const SizedBox(width: Space.s),
                  Text(fmt.clock(s.start), style: Typo.small),
                  const Spacer(),
                  if (s.outcome != null)
                    Tag(
                      '${s.outcome!.label} ${fmt.units(s.units)}',
                      tone: outcomeTone(s.outcome),
                      filled: s.outcome == Outcome.won,
                    )
                  else
                    Countdown(start: s.start, status: s.status),
                ],
              ),
              const SizedBox(height: Space.m),
              if (s.pick case final p?)
                _PickLine(selection: s, pick: p, tone: tone)
              else
                _LockedLine(selection: s, tone: tone),
            ],
          ),
        ),
      ),
    );
  }
}

class _PickLine extends StatelessWidget {
  const _PickLine({
    required this.selection,
    required this.pick,
    required this.tone,
  });
  final DaySelection selection;
  final DayPick pick;
  final Color tone;

  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Row(
        children: [
          Saddlecloth(pick.number, tone: tone, ink: Palette.night),
          const SizedBox(width: Space.m),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(pick.horse, style: Typo.heading),
                _KindLine(selection: selection, tone: tone),
              ],
            ),
          ),
          Column(
            crossAxisAlignment: CrossAxisAlignment.end,
            children: [
              Text(fmt.price(pick.price), style: Typo.figure),
              if (pick.moved)
                Text(
                  'now ${fmt.price(pick.currentPrice)}',
                  style: Typo.small.copyWith(
                    color: pick.firmed ? Palette.turf : Palette.amber,
                  ),
                ),
            ],
          ),
        ],
      ),
      const SizedBox(height: Space.s),
      Text(
        pick.rationale,
        style: Typo.bodyMuted,
        maxLines: 2,
        overflow: TextOverflow.ellipsis,
      ),
    ],
  );
}

class _LockedLine extends StatelessWidget {
  const _LockedLine({required this.selection, required this.tone});
  final DaySelection selection;
  final Color tone;

  @override
  Widget build(BuildContext context) => Row(
    children: [
      const SizedBox.square(
        dimension: 30,
        child: DecoratedBox(
          decoration: BoxDecoration(
            color: Palette.raised,
            borderRadius: Radii.chipAll,
          ),
          child: Icon(Icons.lock_outline, size: 16, color: Palette.amber),
        ),
      ),
      const SizedBox(width: Space.m),
      Expanded(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text('Runner for members', style: Typo.heading),
            _KindLine(selection: selection, tone: tone),
          ],
        ),
      ),
    ],
  );
}

class _KindLine extends StatelessWidget {
  const _KindLine({required this.selection, required this.tone});
  final DaySelection selection;
  final Color tone;

  @override
  Widget build(BuildContext context) => Row(
    children: [
      Flexible(
        child: Text(
          selection.kind.label,
          style: Typo.small.copyWith(color: tone),
          overflow: TextOverflow.ellipsis,
        ),
      ),
      Flexible(
        child: Text(
          '  ·  ${selection.confidence.label} confidence',
          style: Typo.small,
          overflow: TextOverflow.ellipsis,
        ),
      ),
    ],
  );
}
