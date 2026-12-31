import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../common/format.dart' as fmt;
import '../common/widgets.dart';
import '../account/membership.dart';
import '../domain/racing.dart';
import '../state/providers.dart';
import '../style/tokens.dart';
import 'selection_card.dart';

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
