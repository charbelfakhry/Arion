import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../common/format.dart' as fmt;
import '../common/race_bits.dart';
import '../common/widgets.dart';
import '../state/providers.dart';
import '../style/tokens.dart';
import 'analysis_panel.dart';
import 'result_panel.dart';
import 'follow_sheet.dart';
import 'runner_row.dart';
import 'speed_map.dart';

/// One race: the live field, the speed map, Arion's analysis and the result.
/// Each part selects only the slice of the card it shows, so a price tick
/// rebuilds one runner's row and nothing else.
class RaceScreen extends ConsumerWidget {
  const RaceScreen({super.key, required this.raceId});
  final String raceId;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final provider = raceCardProvider(raceId);
    final shape = ref.watch(
      provider.select(
        (v) => (
          ready: v.hasValue,
          error: v.hasValue ? null : v.error,
          runners: v.valueOrNull?.runners.length ?? 0,
        ),
      ),
    );
    final Widget body;
    if (shape.ready) {
      body = Layout.isWide(context)
          ? _WideRace(raceId: raceId, runners: shape.runners)
          : _NarrowRace(raceId: raceId, runners: shape.runners);
    } else if (shape.error != null) {
      body = ErrorNotice(
        error: shape.error!,
        onRetry: () => ref.invalidate(provider),
      );
    } else {
      body = const LoadingNotice();
    }
    return Scaffold(
      appBar: AppBar(
        backgroundColor: Palette.night,
        surfaceTintColor: Palette.transparent,
        titleSpacing: 0,
        title: shape.ready ? _Title(raceId: raceId) : null,
        actions: const [
          _LiveDot(),
          SizedBox(width: Space.l),
        ],
      ),
      body: body,
    );
  }
}

class _Title extends ConsumerWidget {
  const _Title({required this.raceId});
  final String raceId;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final t = ref.watch(
      raceCardProvider(raceId).select((v) {
        final c = v.requireValue;
        return (venue: c.venue, number: c.number, name: c.name);
      }),
    );
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text('${t.venue}  R${t.number}', style: Typo.title),
        Text(
          t.name,
          style: Typo.small,
          maxLines: 1,
          overflow: TextOverflow.ellipsis,
        ),
      ],
    );
  }
}

class _LiveDot extends ConsumerWidget {
  const _LiveDot();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final up = ref.watch(liveConnectedProvider);
    final (tone, label) = switch (up) {
      true => (Palette.turf, 'Live'),
      false => (Palette.amber, 'Reconnecting'),
      null => (Palette.faint, 'Connecting'),
    };
    return Tooltip(
      message: up == true
          ? 'Prices and results update as they happen'
          : 'Updates will resume when the connection returns',
      child: Row(
        children: [
          DecoratedBox(
            decoration: BoxDecoration(color: tone, shape: BoxShape.circle),
            child: const SizedBox.square(dimension: 8),
          ),
          const SizedBox(width: Space.xs),
          Text(label, style: Typo.small.copyWith(color: tone)),
        ],
      ),
    );
  }
}

/// Distance, class, track, prize and the countdown.
class _Facts extends ConsumerWidget {
  const _Facts({required this.raceId});
  final String raceId;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final f = ref.watch(
      raceCardProvider(raceId).select((v) {
        final c = v.requireValue;
        return (
          start: c.start,
          status: c.status,
          distance: c.distance,
          raceClass: c.raceClass,
          track: c.trackCondition,
          rail: c.rail,
          prize: c.prize,
        );
      }),
    );
    return Padding(
      padding: const EdgeInsets.fromLTRB(Space.l, Space.s, Space.l, Space.m),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.end,
        children: [
          Expanded(
            child: Wrap(
              spacing: Space.s,
              runSpacing: Space.xs,
              children: [
                Tag(fmt.metres(f.distance), tone: Palette.ink),
                if (f.raceClass != null) Tag(f.raceClass!),
                if (f.track != null) Tag(f.track!, tone: Palette.turf),
                if (f.rail != null) Tag('Rail ${f.rail}'),
                if (f.prize != null) Tag(fmt.money(f.prize)),
              ],
            ),
          ),
          const SizedBox(width: Space.m),
          Column(
            crossAxisAlignment: CrossAxisAlignment.end,
            children: [
              Countdown(start: f.start, status: f.status, large: true),
              Text(fmt.clock(f.start), style: Typo.small),
            ],
          ),
        ],
      ),
    );
  }
}

class _Field extends StatelessWidget {
  const _Field({required this.raceId, required this.runners, this.header});
  final String raceId;
  final int runners;
  final Widget? header;

  @override
  Widget build(BuildContext context) {
    final extra = header == null ? 0 : 1;
    return ListView.builder(
      padding: const EdgeInsets.only(bottom: Space.xxl),
      itemCount: runners + extra,
      itemBuilder: (_, i) => i < extra
          ? header!
          : _RunnerSlot(
              key: ValueKey('$raceId/${i - extra}'),
              raceId: raceId,
              index: i - extra,
            ),
    );
  }
}

/// Watches one runner (plus its selection and placing) by position in the
/// field; the server sends the field in saddlecloth order, which never
/// changes during a race.
class _RunnerSlot extends ConsumerWidget {
  const _RunnerSlot({super.key, required this.raceId, required this.index});
  final String raceId;
  final int index;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final s = ref.watch(
      raceCardProvider(raceId).select((v) {
        final c = v.requireValue;
        if (index >= c.runners.length) return null;
        final r = c.runners[index];
        return (
          runner: r,
          selection: c.selectionFor(r.id),
          position: c.result?.positionOf(r.id),
        );
      }),
    );
    if (s == null) return const SizedBox.shrink();
    return RunnerRow(
      runner: s.runner,
      selection: s.selection,
      position: s.position,
      compact: MediaQuery.sizeOf(context).width < 420,
      onTap: () => showFollowSheet(context, raceId: raceId, runner: s.runner),
    );
  }
}

class _Analysis extends ConsumerWidget {
  const _Analysis({required this.raceId});
  final String raceId;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final card = ref.watch(
      raceCardProvider(raceId).select((v) => v.requireValue),
    );
    return AnalysisPanel(card: card);
  }
}

class _Result extends ConsumerWidget {
  const _Result({required this.raceId});
  final String raceId;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final card = ref.watch(
      raceCardProvider(raceId).select((v) => v.requireValue),
    );
    return ResultPanel(card: card);
  }
}

class _WideRace extends StatelessWidget {
  const _WideRace({required this.raceId, required this.runners});
  final String raceId;
  final int runners;

  @override
  Widget build(BuildContext context) => PageWidth(
    child: Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Expanded(
          flex: 11,
          child: _Field(
            raceId: raceId,
            runners: runners,
            header: _Facts(raceId: raceId),
          ),
        ),
        const VerticalDivider(width: 1),
        Expanded(
          flex: 9,
          child: ListView(
            padding: const EdgeInsets.all(Space.l),
            children: [
              SpeedMapPanel(raceId: raceId),
              const SizedBox(height: Space.l),
              _Result(raceId: raceId),
              const SizedBox(height: Space.l),
              _Analysis(raceId: raceId),
            ],
          ),
        ),
      ],
    ),
  );
}

class _NarrowRace extends StatelessWidget {
  const _NarrowRace({required this.raceId, required this.runners});
  final String raceId;
  final int runners;

  static const _tabs = ['Field', 'Map', 'Analysis', 'Result'];

  @override
  Widget build(BuildContext context) => DefaultTabController(
    length: _tabs.length,
    child: Column(
      children: [
        _Facts(raceId: raceId),
        TabBar(
          tabs: [for (final t in _tabs) Tab(text: t)],
          labelStyle: Typo.chip.copyWith(fontSize: 13),
          labelColor: Palette.turf,
          unselectedLabelColor: Palette.muted,
          indicatorColor: Palette.turf,
          dividerColor: Palette.line,
        ),
        Expanded(
          child: TabBarView(
            children: [
              _Field(raceId: raceId, runners: runners),
              ListView(
                padding: const EdgeInsets.all(Space.l),
                children: [SpeedMapPanel(raceId: raceId)],
              ),
              ListView(
                padding: const EdgeInsets.all(Space.l),
                children: [_Analysis(raceId: raceId)],
              ),
              ListView(
                padding: const EdgeInsets.all(Space.l),
                children: [_Result(raceId: raceId)],
              ),
            ],
          ),
        ),
      ],
    ),
  );
}
