import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../common/format.dart' as fmt;
import '../common/race_bits.dart';
import '../common/widgets.dart';
import '../account/membership.dart';
import '../domain/racing.dart';
import '../state/providers.dart';
import '../style/tokens.dart';
import 'runner_row.dart';

/// Arion's selections for the race, each with the factors behind it, then
/// every rule's verdict. Without a subscription: teasers and the way in.
class AnalysisPanel extends ConsumerWidget {
  const AnalysisPanel({super.key, required this.card});
  final RaceCard card;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    if (!ref.watch(isPremiumProvider) || card.hasLockedSelection) {
      return _Teasers(card: card);
    }
    final analysis = card.analysis;
    if (analysis == null) {
      return const Panel(
        child: EmptyNotice(
          icon: Icons.insights_outlined,
          title: 'Not analysed yet',
          body: 'Arion analyses each race an hour before the start.',
        ),
      );
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (card.selections.isEmpty)
          const Panel(
            child: EmptyNotice(
              icon: Icons.do_not_disturb_on_outlined,
              title: 'No selection in this race',
              body: 'Nothing cleared Arion’s bar for confidence or value.',
            ),
          )
        else
          for (final s in card.selections) ...[
            if (s.pick case final p?)
              if (card.runner(p.runnerId) case final r?)
                SelectionCard(selection: s, pick: p, runner: r),
            const SizedBox(height: Space.m),
          ],
        const SizedBox(height: Space.m),
        Panel(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              SectionLabel(
                'Rules',
                trailing: Text(
                  analysis.modelBlended
                      ? 'Model blended'
                      : 'Model ${analysis.modelMode}',
                  style: Typo.small,
                ),
              ),
              for (final rule in analysis.rules)
                _RuleLine(rule: rule, runner: _runner(rule.runnerId)),
              const SizedBox(height: Space.s),
              Text(
                'Market overround ${fmt.percent(_over(card.overround))}  ·  '
                'Engine ${analysis.engine}',
                style: Typo.small,
              ),
            ],
          ),
        ),
      ],
    );
  }

  Runner? _runner(String? id) => id == null ? null : card.runner(id);

  static double? _over(double? o) => o == null ? null : o - 1;
}

class _Teasers extends StatelessWidget {
  const _Teasers({required this.card});
  final RaceCard card;

  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: [
      for (final s in card.selections) ...[
        LockedSelectionCard(selection: s),
        const SizedBox(height: Space.m),
      ],
      UnlockNotice(
        title: card.selections.isEmpty
            ? 'Arion’s analysis is for members'
            : 'See the runner, and why',
        body:
            'Members see each selection’s runner and price, the reasons '
            'behind it, every rule’s verdict and the model’s view.',
      ),
    ],
  );
}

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

class _RuleLine extends StatelessWidget {
  const _RuleLine({required this.rule, required this.runner});
  final RuleOutcome rule;
  final Runner? runner;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.symmetric(vertical: Space.s),
    child: Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Padding(
          padding: const EdgeInsets.only(top: 3),
          child: Icon(
            rule.fired ? Icons.check_circle : Icons.radio_button_unchecked,
            size: 16,
            color: rule.fired ? Palette.turf : Palette.faint,
          ),
        ),
        const SizedBox(width: Space.s),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                runner == null
                    ? rule.title
                    : '${rule.title}  ·  #${runner!.number} ${runner!.horse}',
                style: Typo.chip.copyWith(fontSize: 13),
              ),
              Text(rule.reason, style: Typo.small),
            ],
          ),
        ),
      ],
    ),
  );
}

class ResultPanel extends StatelessWidget {
  const ResultPanel({super.key, required this.card});
  final RaceCard card;

  @override
  Widget build(BuildContext context) {
    final result = card.result;
    if (result == null) {
      return const Panel(
        child: EmptyNotice(
          icon: Icons.flag_outlined,
          title: 'No result yet',
          body: 'Results appear here moments after the finish.',
        ),
      );
    }
    final win = [
      for (final d in result.dividends)
        if (d.isWin) d,
    ];
    final place = [
      for (final d in result.dividends)
        if (d.isPlace) d,
    ];
    final exotics = [
      for (final d in result.dividends)
        if (!d.isWin && !d.isPlace) d,
    ];
    return Panel(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SectionLabel(
            'Result',
            trailing: Tag(
              result.isFinal ? 'Final' : result.status,
              tone: result.isFinal ? Palette.turf : Palette.amber,
            ),
          ),
          if (result.protest != null)
            Padding(
              padding: const EdgeInsets.only(bottom: Space.s),
              child: Text(
                'Protest: ${result.protest}',
                style: Typo.body.copyWith(color: Palette.amber),
              ),
            ),
          for (final p in result.places)
            if (card.runner(p.runnerId) case final r?)
              Padding(
                padding: const EdgeInsets.symmetric(vertical: Space.xs),
                child: Row(
                  children: [
                    SizedBox(
                      width: 40,
                      child: Text(fmt.ordinal(p.position), style: Typo.figure),
                    ),
                    Saddlecloth(
                      r.number,
                      size: 26,
                      tone: p.position == 1 ? Palette.turf : Palette.raised,
                      ink: p.position == 1 ? Palette.night : Palette.ink,
                    ),
                    const SizedBox(width: Space.s),
                    Expanded(child: Text(r.horse, style: Typo.body)),
                    if (p.margin != null && p.position > 1)
                      Text(fmt.lengths(p.margin), style: Typo.small),
                  ],
                ),
              ),
          if (result.dividends.isNotEmpty) ...[
            const SizedBox(height: Space.m),
            const SectionLabel('Dividends'),
            for (final d in [...win, ...place, ...exotics])
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 2),
                child: Row(
                  children: [
                    Expanded(
                      child: Text(
                        '${_product(d.product)} ${d.positions}',
                        style: Typo.small,
                      ),
                    ),
                    Text(d.tote, style: Typo.small),
                    const SizedBox(width: Space.m),
                    SizedBox(
                      width: 72,
                      child: Text(
                        fmt.price(d.dividend),
                        style: Typo.chip,
                        textAlign: TextAlign.right,
                      ),
                    ),
                  ],
                ),
              ),
          ],
        ],
      ),
    );
  }

  static String _product(String p) =>
      p.isEmpty ? p : p[0].toUpperCase() + p.substring(1).replaceAll('_', ' ');
}
