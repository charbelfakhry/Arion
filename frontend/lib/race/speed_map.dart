import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../common/format.dart' as fmt;
import '../common/widgets.dart';
import '../state/providers.dart';
import '../domain/racing.dart';
import '../style/tokens.dart';

/// Where a runner is expected to run in the early part of the race.
enum RunRole {
  leader('Leader', Palette.amber),
  onPace('On pace', Palette.turf),
  midfield('Midfield', Palette.sky),
  back('Back', Palette.muted);

  const RunRole(this.label, this.tone);
  final String label;
  final Color tone;

  static RunRole of(double lengths, int order) => order == 1
      ? leader
      : lengths <= 2
      ? onPace
      : lengths <= 5.5
      ? midfield
      : back;
}

/// One runner placed on the map. [lane] 0 is the rail; [gate] is the
/// runner's rank by barrier, for the start of the animation.
class MapRunner {
  const MapRunner({
    required this.settling,
    required this.lengths,
    required this.drawnAt,
    required this.lane,
    required this.gate,
    required this.role,
  });
  final Settling settling;

  /// The engine's estimate, lengths behind the leader.
  final double lengths;

  /// Where the chip is drawn: [lengths], unless every lane was crowded and it
  /// had to sit behind another runner to stay visible.
  final double drawnAt;
  final int lane;
  final int gate;
  final RunRole role;
}

class MapLayout {
  const MapLayout(this.runners, this.lanes, this.span, this.unplaced);
  final List<MapRunner> runners;
  final int lanes;

  /// Lengths from the leader to the last runner, at least 6 for scale.
  final double span;
  final List<Settling> unplaced;
}

/// How far behind a runner must be to tuck in on the same line.
const tuckIn = 1.2;
const maxLanes = 4;

/// Places each runner with an estimate in a lane: in running order, each one
/// takes the innermost lane where it is clear of the runner ahead, as horses
/// do when they find the fence. Pure, so it is tested directly.
MapLayout layoutSpeedMap(SpeedMap map) {
  final placed = [
    for (final s in map.runners)
      if (s.placed) s,
  ]..sort((a, b) => a.order!.compareTo(b.order!));
  final unplaced = [
    for (final s in map.runners)
      if (!s.placed) s,
  ];
  final byBarrier = [...placed]
    ..sort((a, b) => (a.barrier ?? 99).compareTo(b.barrier ?? 99));
  final gate = {
    for (var i = 0; i < byBarrier.length; i++) byBarrier[i].runnerId: i,
  };

  final laneTail = <double>[]; // the last lengths placed in each lane
  final out = <MapRunner>[];
  for (final s in placed) {
    final l = s.lengths!;
    var at = l;
    var lane = -1;
    for (var i = 0; i < laneTail.length; i++) {
      if (l - laneTail[i] >= tuckIn) {
        lane = i;
        break;
      }
    }
    if (lane < 0) {
      if (laneTail.length < maxLanes) {
        laneTail.add(l);
        lane = laneTail.length - 1;
      } else {
        // Every lane is crowded: take the one with the most room.
        var best = 0;
        for (var i = 1; i < laneTail.length; i++) {
          if (laneTail[i] < laneTail[best]) best = i;
        }
        lane = best;
        at = math.max(l, laneTail[best] + tuckIn);
      }
    }
    laneTail[lane] = at;
    out.add(
      MapRunner(
        settling: s,
        lengths: l,
        drawnAt: at,
        lane: lane,
        gate: gate[s.runnerId]!,
        role: RunRole.of(l, s.order!),
      ),
    );
  }
  final last = out.isEmpty ? 0.0 : out.map((r) => r.drawnAt).reduce(math.max);
  return MapLayout(
    List.unmodifiable(out),
    math.max(laneTail.length, 1),
    math.max(last + 1.5, 6),
    List.unmodifiable(unplaced),
  );
}

class SpeedMapPanel extends ConsumerWidget {
  const SpeedMapPanel({super.key, required this.raceId});
  final String raceId;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final map = ref.watch(speedMapProvider(raceId));
    return Panel(
      child: AsyncBody(
        value: map,
        onRetry: () => ref.invalidate(speedMapProvider(raceId)),
        data: (m) => SpeedMapView(map: m),
      ),
    );
  }
}

/// The animated map: runners leave the gates and settle where the engine
/// expects them, staggered from the leader back.
class SpeedMapView extends StatefulWidget {
  const SpeedMapView({super.key, required this.map});
  final SpeedMap map;

  @override
  State<SpeedMapView> createState() => _SpeedMapViewState();
}

class _SpeedMapViewState extends State<SpeedMapView>
    with SingleTickerProviderStateMixin {
  late final AnimationController _run = AnimationController(
    vsync: this,
    duration: Motion.settle,
  );
  late MapLayout _layout = layoutSpeedMap(widget.map);

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (_run.status == AnimationStatus.dismissed) _play();
  }

  @override
  void didUpdateWidget(SpeedMapView old) {
    super.didUpdateWidget(old);
    if (!identical(old.map, widget.map)) {
      _layout = layoutSpeedMap(widget.map);
      _play();
    }
  }

  void _play() {
    if (MediaQuery.of(context).disableAnimations) {
      _run.value = 1;
    } else {
      _run.forward(from: 0);
    }
  }

  @override
  void dispose() {
    _run.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final layout = _layout;
    final map = widget.map;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            Expanded(child: Text('Speed map', style: Typo.heading)),
            Tag('${map.pace.label} pace', tone: _paceTone(map.pace)),
            IconButton(
              tooltip: 'Replay',
              icon: const Icon(Icons.replay, size: 20),
              color: Palette.muted,
              onPressed: _play,
            ),
          ],
        ),
        const SizedBox(height: Space.s),
        if (layout.runners.isEmpty)
          const EmptyNotice(
            icon: Icons.blur_on,
            title: 'No settling estimates yet',
            body: 'They arrive with the speed map and form guide.',
          )
        else
          LayoutBuilder(
            builder: (context, box) {
              final height = 56.0 + layout.lanes * 34.0;
              return RepaintBoundary(
                child: SizedBox(
                  width: box.maxWidth,
                  height: height,
                  child: Semantics(
                    label: _describe(layout),
                    child: CustomPaint(
                      painter: SpeedMapPainter(layout: layout, progress: _run),
                    ),
                  ),
                ),
              );
            },
          ),
        const SizedBox(height: Space.m),
        Wrap(
          spacing: Space.m,
          runSpacing: Space.xs,
          children: [for (final role in RunRole.values) _Legend(role: role)],
        ),
        if (layout.unplaced.isNotEmpty) ...[
          const SizedBox(height: Space.s),
          Text(
            'No estimate: ${layout.unplaced.map((s) => '#${s.number}').join(', ')}',
            style: Typo.small,
          ),
        ],
      ],
    );
  }

  static Color _paceTone(Pace p) => switch (p) {
    Pace.genuine => Palette.amber,
    Pace.moderate => Palette.sky,
    Pace.slow => Palette.muted,
  };

  static String _describe(MapLayout l) => [
    for (final r in l.runners)
      '${r.settling.number} ${r.settling.horse}, ${r.role.label.toLowerCase()}, '
          '${fmt.lengths(r.lengths)}',
  ].join('; ');
}

class _Legend extends StatelessWidget {
  const _Legend({required this.role});
  final RunRole role;

  @override
  Widget build(BuildContext context) => Row(
    mainAxisSize: MainAxisSize.min,
    children: [
      DecoratedBox(
        decoration: BoxDecoration(color: role.tone, shape: BoxShape.circle),
        child: const SizedBox.square(dimension: 9),
      ),
      const SizedBox(width: Space.xs),
      Text(role.label, style: Typo.small),
    ],
  );
}

/// Paints the straight, the rail and the runners. Repaints from [progress]
/// directly, so the animation never rebuilds widgets.
class SpeedMapPainter extends CustomPainter {
  SpeedMapPainter({required this.layout, required this.progress})
    : super(repaint: progress);
  final MapLayout layout;
  final Animation<double> progress;

  static const _pad = 22.0;
  static const _railGap = 26.0;
  static const _lane = 34.0;
  static const _chip = 13.0;

  @override
  void paint(Canvas canvas, Size size) {
    final track = RRect.fromRectAndRadius(
      Offset.zero & size,
      const Radius.circular(12),
    );
    canvas.drawRRect(track, Paint()..color = Palette.track);
    canvas.drawRRect(
      track,
      Paint()
        ..color = Palette.trackEdge
        ..style = PaintingStyle.stroke,
    );

    final right = size.width - _pad - _chip;
    final left = _pad + _chip;
    final scale = (right - left) / layout.span;

    // Lengths markers behind the leader.
    final marker = Paint()
      ..color = Palette.trackEdge
      ..strokeWidth = 1;
    for (var l = 2; l < layout.span; l += 2) {
      final x = right - l * scale;
      canvas.drawLine(Offset(x, 14), Offset(x, size.height - 8), marker);
      _label(canvas, '${l}L', Offset(x, size.height - 4), Palette.faint, 9);
    }
    // The running rail, with posts.
    final rail = Paint()
      ..color = Palette.rail
      ..strokeWidth = 2;
    canvas.drawLine(const Offset(8, 10), Offset(size.width - 8, 10), rail);
    final post = Paint()
      ..color = Palette.rail.withValues(alpha: 0.5)
      ..strokeWidth = 1.2;
    for (var x = 20.0; x < size.width - 8; x += 28) {
      canvas.drawLine(Offset(x, 10), Offset(x, 15), post);
    }
    // Direction of running.
    _label(canvas, 'RUNNING →', Offset(size.width - 52, 24), Palette.faint, 9);

    final t = progress.value;
    final n = layout.runners.length;
    final gateSpacing = n <= 1 ? 0.0 : (layout.lanes * _lane - _lane) / (n - 1);
    final staggerSpan = math.min(0.4, n * 0.035);
    for (final r in layout.runners) {
      final order = r.settling.order! - 1;
      final local = n <= 1
          ? t
          : ((t - staggerSpan * order / (n - 1)) / (1 - staggerSpan)).clamp(
              0.0,
              1.0,
            );
      final e = Curves.easeInOutCubic.transform(local);
      final from = Offset(left, _railGap + r.gate * gateSpacing + _chip);
      final to = Offset(
        right - r.drawnAt * scale,
        _railGap + r.lane * _lane + _chip,
      );
      final at = Offset.lerp(from, to, e)!;
      canvas.drawCircle(
        at + const Offset(0, 1.5),
        _chip,
        Paint()..color = Palette.night.withValues(alpha: 0.5),
      );
      canvas.drawCircle(at, _chip, Paint()..color = r.role.tone);
      _label(
        canvas,
        '${r.settling.number}',
        at + const Offset(0, 6),
        Palette.night,
        12,
      );
    }
  }

  void _label(
    Canvas c,
    String text,
    Offset bottomCentre,
    Color colour,
    double size,
  ) {
    final p = TextPainter(
      text: TextSpan(
        text: text,
        style: Typo.chip.copyWith(fontSize: size, color: colour),
      ),
      textDirection: TextDirection.ltr,
    )..layout();
    p.paint(c, bottomCentre - Offset(p.width / 2, p.height));
    p.dispose();
  }

  @override
  bool shouldRepaint(SpeedMapPainter old) =>
      !identical(old.layout, layout) || old.progress != progress;
}
