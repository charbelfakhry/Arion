import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../common/format.dart' as fmt;
import '../common/race_bits.dart';
import '../common/widgets.dart';
import '../state/providers.dart';
import '../domain/racing.dart';
import '../navigation.dart';
import '../style/tokens.dart';

class ResultsScreen extends ConsumerWidget {
  const ResultsScreen({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final day = ref.watch(dayProvider);
    final value = ref.watch(resultsProvider(day));
    Future<void> refresh() => ref.refresh(resultsProvider(day).future);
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
                    Text('Results', style: Typo.display),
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
            data: (list) => list.isEmpty
                ? [
                    const SliverToBoxAdapter(
                      child: EmptyNotice(
                        icon: Icons.flag_outlined,
                        title: 'No results on this day yet',
                      ),
                    ),
                  ]
                : [
                    SliverLayoutBuilder(
                      builder: (_, box) => SliverPadding(
                        padding: EdgeInsets.fromLTRB(
                          Layout.inset(box.crossAxisExtent),
                          0,
                          Layout.inset(box.crossAxisExtent),
                          Space.xxl,
                        ),
                        sliver: SliverGrid.builder(
                          gridDelegate:
                              const SliverGridDelegateWithMaxCrossAxisExtent(
                                maxCrossAxisExtent: 420,
                                mainAxisExtent: 212,
                                crossAxisSpacing: Space.m,
                                mainAxisSpacing: Space.m,
                              ),
                          itemCount: list.length,
                          itemBuilder: (_, i) => ResultCard(
                            key: ValueKey(list[i].raceId),
                            result: list[i],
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

class ResultCard extends StatelessWidget {
  const ResultCard({super.key, required this.result});
  final DayResult result;

  @override
  Widget build(BuildContext context) {
    final r = result;
    final win = r.dividends.where((d) => d.isWin).firstOrNull;
    return Material(
      color: Palette.surface,
      shape: const RoundedRectangleBorder(
        borderRadius: Radii.cardAll,
        side: BorderSide(color: Palette.line),
      ),
      child: InkWell(
        borderRadius: Radii.cardAll,
        onTap: () => openRace(context, r.raceId),
        child: Padding(
          padding: const EdgeInsets.all(Space.l),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Expanded(
                    child: Text(
                      '${r.venue}  R${r.raceNumber}',
                      style: Typo.heading,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                  ),
                  Tag(
                    r.status == 'final' ? 'Final' : r.status,
                    tone: r.status == 'final' ? Palette.turf : Palette.amber,
                  ),
                ],
              ),
              Text(
                '${fmt.clock(r.start)}  ·  ${r.name}',
                style: Typo.small,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
              ),
              const SizedBox(height: Space.m),
              for (final p in r.places.take(4))
                Padding(
                  padding: const EdgeInsets.symmetric(vertical: 2),
                  child: Row(
                    children: [
                      SizedBox(
                        width: 34,
                        child: Text(fmt.ordinal(p.position), style: Typo.chip),
                      ),
                      Saddlecloth(
                        p.number,
                        size: 22,
                        tone: p.position == 1 ? Palette.turf : Palette.raised,
                        ink: p.position == 1 ? Palette.night : Palette.ink,
                      ),
                      const SizedBox(width: Space.s),
                      Expanded(
                        child: Text(
                          p.horse,
                          style: Typo.body,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                        ),
                      ),
                      Text(fmt.price(p.price), style: Typo.small),
                    ],
                  ),
                ),
              const Spacer(),
              if (win != null)
                Text(
                  'Win ${win.tote} ${fmt.price(win.dividend)}',
                  style: Typo.small.copyWith(color: Palette.turf),
                ),
            ],
          ),
        ),
      ),
    );
  }
}
