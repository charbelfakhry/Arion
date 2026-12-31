import 'package:flutter/material.dart';

import '../common/format.dart' as fmt;
import '../common/race_bits.dart';
import '../common/widgets.dart';
import '../domain/racing.dart';
import '../style/tokens.dart';
import 'runner_row.dart';

/// A selection without its pick: the kind, confidence and outcome only.
class LockedSelectionCard extends StatelessWidget {
  const LockedSelectionCard({super.key, required this.selection});
  final Selection selection;

  @override
  Widget build(BuildContext context) {
    final s = selection;
    final tone = selectionTone(s.kind);
    return DecoratedBox(
      decoration: BoxDecoration(
        color: Palette.surface,
        borderRadius: Radii.cardAll,
        border: Border.all(color: tone.withValues(alpha: 0.35)),
      ),
      child: Padding(
        padding: const EdgeInsets.all(Space.l),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            _SelectionTags(selection: s, tone: tone),
            const SizedBox(height: Space.m),
            Row(
              children: [
                const _LockBadge(),
                const SizedBox(width: Space.m),
                Expanded(
                  child: Text(
                    'Runner and reasons for members',
                    style: Typo.bodyMuted,
                  ),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _LockBadge extends StatelessWidget {
  const _LockBadge();

  @override
  Widget build(BuildContext context) => const DecoratedBox(
    decoration: BoxDecoration(
      color: Palette.raised,
      borderRadius: Radii.chipAll,
    ),
    child: SizedBox.square(
      dimension: 36,
      child: Icon(Icons.lock_outline, size: 18, color: Palette.amber),
    ),
  );
}

class _SelectionTags extends StatelessWidget {
  const _SelectionTags({required this.selection, required this.tone});
  final Selection selection;
  final Color tone;

  @override
  Widget build(BuildContext context) {
    final s = selection;
    return Wrap(
      spacing: Space.s,
      runSpacing: Space.xs,
      crossAxisAlignment: WrapCrossAlignment.center,
      children: [
        Text(
          s.kind.label.toUpperCase(),
          style: Typo.label.copyWith(color: tone),
        ),
        Tag(
          '${s.confidence.label} confidence',
          tone: confidenceTone(s.confidence),
        ),
        if (s.outcome != null)
          Tag(
            '${s.outcome!.label} ${fmt.units(s.units)}',
            tone: outcomeTone(s.outcome),
            filled: s.outcome == Outcome.won,
          ),
      ],
    );
  }
}

/// A selection with its pick: the runner, the price taken, the reasons and
/// how each source rated it.
class SelectionCard extends StatelessWidget {
  const SelectionCard({
    super.key,
    required this.selection,
    required this.pick,
    required this.runner,
  });
  final Selection selection;
  final Pick pick;
  final Runner runner;

  @override
  Widget build(BuildContext context) {
    final s = selection;
    final a = runner.assessment;
    final tone = selectionTone(s.kind);
    return DecoratedBox(
      decoration: BoxDecoration(
        color: Palette.surface,
        borderRadius: Radii.cardAll,
        border: Border.all(color: tone.withValues(alpha: 0.55)),
        gradient: LinearGradient(
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
          colors: [tone.withValues(alpha: 0.10), Palette.surface],
          stops: const [0, 0.6],
        ),
      ),
      child: Padding(
        padding: const EdgeInsets.all(Space.l),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            _SelectionTags(selection: s, tone: tone),
            const SizedBox(height: Space.m),
            Row(
              children: [
                Saddlecloth(
                  runner.number,
                  tone: tone,
                  ink: Palette.night,
                  size: 36,
                ),
                const SizedBox(width: Space.m),
                Expanded(child: Text(runner.horse, style: Typo.title)),
                Column(
                  crossAxisAlignment: CrossAxisAlignment.end,
                  children: [
                    Text(fmt.price(pick.price), style: Typo.figureLarge),
                    Text('at selection', style: Typo.small),
                  ],
                ),
              ],
            ),
            const SizedBox(height: Space.m),
            Text(pick.rationale, style: Typo.body),
            if (a != null) ...[
              const SizedBox(height: Space.l),
              _Factor('Rules', a.rulesProb, Palette.sky),
              if (a.mlProb != null) _Factor('Model', a.mlProb!, Palette.sky),
              if (a.marketProb != null)
                _Factor('Market', a.marketProb!, Palette.muted),
              _Factor('Arion', a.finalProb, tone),
              const SizedBox(height: Space.s),
              Text(
                'Fair price ${fmt.price(a.fairPrice.isFinite ? a.fairPrice : null)}'
                '  ·  Edge ${fmt.signedPercent(a.edge)}'
                '  ·  ${a.consensus} rule${a.consensus == 1 ? '' : 's'} agree',
                style: Typo.small,
              ),
            ],
          ],
        ),
      ),
    );
  }
}

class _Factor extends StatelessWidget {
  const _Factor(this.label, this.value, this.tone);
  final String label;
  final double value;
  final Color tone;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.symmetric(vertical: 3),
    child: Row(
      children: [
        SizedBox(width: 64, child: Text(label, style: Typo.small)),
        Expanded(
          child: ProbabilityBar(value: value, tone: tone),
        ),
        SizedBox(
          width: 48,
          child: Text(
            fmt.percent(value),
            style: Typo.chip,
            textAlign: TextAlign.right,
          ),
        ),
      ],
    ),
  );
}
