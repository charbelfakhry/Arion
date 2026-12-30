import 'package:flutter/material.dart';

import '../common/format.dart' as fmt;
import '../common/race_bits.dart';
import '../common/widgets.dart';
import '../domain/racing.dart';
import '../style/tokens.dart';

Color selectionTone(SelectionKind k) => switch (k) {
  SelectionKind.top => Palette.turf,
  SelectionKind.value => Palette.amber,
  SelectionKind.eachWay => Palette.sky,
};

/// One runner in the field. Rebuilt only when its runner (or its selection
/// or placing) changes, because the list is keyed by runner id.
class RunnerRow extends StatelessWidget {
  const RunnerRow({
    super.key,
    required this.runner,
    required this.onTap,
    this.selection,
    this.position,
    this.compact = false,
  });
  final Runner runner;
  final Selection? selection;
  final int? position;
  final bool compact;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final r = runner;
    final a = r.assessment;
    final sel = selection;
    final accent = sel == null ? Palette.transparent : selectionTone(sel.kind);
    final details = [
      if (r.jockey != null) 'J ${r.jockey}',
      if (r.trainer != null) 'T ${r.trainer}',
      if (r.weight != null) fmt.weight(r.weight),
      if (r.barrier != null) 'Bar ${r.barrier}',
    ].join('  ·  ');
    return Opacity(
      opacity: r.scratched ? 0.42 : 1,
      child: Material(
        color: Palette.transparent,
        child: InkWell(
          onTap: onTap,
          child: Container(
            decoration: BoxDecoration(
              border: Border(
                left: BorderSide(color: accent, width: 3),
                bottom: const BorderSide(color: Palette.line),
              ),
            ),
            padding: const EdgeInsets.fromLTRB(
              Space.m,
              Space.m,
              Space.m,
              Space.m,
            ),
            child: Row(
              children: [
                Saddlecloth(
                  r.number,
                  tone: position == 1 ? Palette.turf : Palette.raised,
                  ink: position == 1 ? Palette.night : Palette.ink,
                ),
                const SizedBox(width: Space.m),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        children: [
                          Flexible(
                            child: Text(
                              r.horse,
                              style: Typo.heading.copyWith(
                                decoration: r.scratched
                                    ? TextDecoration.lineThrough
                                    : null,
                              ),
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                            ),
                          ),
                          if (r.isFollowed) ...[
                            const SizedBox(width: Space.xs),
                            const Icon(
                              Icons.bookmark,
                              size: 15,
                              color: Palette.amber,
                              semanticLabel: 'In your blackbook',
                            ),
                          ],
                          if (sel != null) ...[
                            const SizedBox(width: Space.s),
                            Tag(sel.kind.label, tone: accent),
                          ],
                          if (position != null && position! <= 4) ...[
                            const SizedBox(width: Space.s),
                            Tag(
                              fmt.ordinal(position!),
                              tone: Palette.turf,
                              filled: position == 1,
                            ),
                          ],
                        ],
                      ),
                      const SizedBox(height: 2),
                      Text(
                        details.isEmpty ? fmt.missing : details,
                        style: Typo.small,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                      ),
                      if (a != null && !r.scratched) ...[
                        const SizedBox(height: Space.s),
                        Row(
                          children: [
                            SizedBox(
                              width: compact ? 56 : 90,
                              child: ProbabilityBar(
                                value: a.finalProb,
                                tone: accent == Palette.transparent
                                    ? Palette.faint
                                    : accent,
                                height: 5,
                              ),
                            ),
                            const SizedBox(width: Space.s),
                            Flexible(
                              child: Text(
                                'Arion ${fmt.percent(a.finalProb)}',
                                style: Typo.small,
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                              ),
                            ),
                          ],
                        ),
                      ],
                    ],
                  ),
                ),
                if (!compact && !r.scratched) ...[
                  const SizedBox(width: Space.m),
                  Sparkline(r.flucs),
                ],
                const SizedBox(width: Space.m),
                SizedBox(
                  width: 80,
                  child: r.scratched
                      ? Text(
                          'Scr',
                          style: Typo.figure.copyWith(color: Palette.muted),
                          textAlign: TextAlign.right,
                        )
                      : PriceFlash(price: r.price.win),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

/// The win price, which flashes turf when it shortens and amber when it
/// drifts, then fades back. Honours the platform's reduced-motion setting.
class PriceFlash extends StatefulWidget {
  const PriceFlash({super.key, required this.price});
  final double? price;

  @override
  State<PriceFlash> createState() => _PriceFlashState();
}

class _PriceFlashState extends State<PriceFlash>
    with SingleTickerProviderStateMixin {
  late final AnimationController _flash = AnimationController(
    vsync: this,
    duration: Motion.flash,
    value: 1,
  );
  Color _tone = Palette.turf;
  bool? _shortened;

  @override
  void didUpdateWidget(PriceFlash old) {
    super.didUpdateWidget(old);
    final before = old.price, now = widget.price;
    if (before == null || now == null || before == now) return;
    _shortened = now < before;
    _tone = _shortened! ? Palette.turf : Palette.amber;
    if (MediaQuery.of(context).disableAnimations) {
      _flash.value = 1;
    } else {
      _flash.forward(from: 0);
    }
  }

  @override
  void dispose() {
    _flash.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final text = Text(
      fmt.price(widget.price),
      style: Typo.figure,
      textAlign: TextAlign.right,
    );
    return RepaintBoundary(
      child: AnimatedBuilder(
        animation: _flash,
        builder: (_, child) {
          final t = Curves.easeOut.transform(_flash.value);
          final fade = 1 - t;
          return DecoratedBox(
            decoration: BoxDecoration(
              color: _tone.withValues(alpha: 0.28 * fade),
              borderRadius: Radii.chipAll,
            ),
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 4),
              child: Row(
                mainAxisAlignment: MainAxisAlignment.end,
                children: [
                  if (_shortened != null && fade > 0.02)
                    Opacity(
                      opacity: fade,
                      child: Icon(
                        _shortened! ? Icons.arrow_downward : Icons.arrow_upward,
                        size: 13,
                        color: _tone,
                      ),
                    ),
                  Flexible(
                    child: FittedBox(
                      fit: BoxFit.scaleDown,
                      alignment: Alignment.centerRight,
                      child: child,
                    ),
                  ),
                ],
              ),
            ),
          );
        },
        child: text,
      ),
    );
  }
}
