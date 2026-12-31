import 'package:flutter/material.dart';

import '../common/format.dart' as fmt;
import '../common/race_bits.dart';
import '../common/widgets.dart';
import '../domain/racing.dart';
import '../style/tokens.dart';

/// The race's latest result: placings with margins, any protest, and the
/// dividends (win, then place, then exotics).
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
