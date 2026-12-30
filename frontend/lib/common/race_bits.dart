import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../state/providers.dart';
import '../domain/racing.dart';
import '../style/tokens.dart';
import 'format.dart' as fmt;

/// Time to the jump while a race is open, otherwise its status. Only this
/// widget rebuilds each second.
class Countdown extends ConsumerWidget {
  const Countdown({
    super.key,
    required this.start,
    required this.status,
    this.large = false,
  });
  final DateTime start;
  final RaceStatus status;
  final bool large;

  static Color tone(fmt.Urgency u) => switch (u) {
    fmt.Urgency.later => Palette.muted,
    fmt.Urgency.soon => Palette.ink,
    fmt.Urgency.imminent => Palette.amber,
    fmt.Urgency.overdue => Palette.coral,
  };

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final style = large ? Typo.figureLarge : Typo.figure;
    if (!status.isOpen) {
      return Text(
        status.label,
        style: style.copyWith(
          color: status.hasResult ? Palette.turf : Palette.muted,
        ),
      );
    }
    final now = ref.watch(nowProvider).valueOrNull ?? DateTime.now();
    return RepaintBoundary(
      child: Text(
        fmt.countdown(start, now),
        style: style.copyWith(color: tone(fmt.urgency(start, now))),
      ),
    );
  }
}

/// Yesterday, today and tomorrow, plus a calendar for any other day.
class DayPicker extends ConsumerWidget {
  const DayPicker({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final day = ref.watch(dayProvider);
    final now = DateTime.now();
    final today = DateTime(now.year, now.month, now.day);
    final days = [for (var i = -1; i <= 1; i++) today.add(Duration(days: i))];
    final custom = !days.contains(day);
    return Wrap(
      spacing: Space.s,
      runSpacing: Space.s,
      crossAxisAlignment: WrapCrossAlignment.center,
      children: [
        for (final d in days)
          _DayChip(
            label: fmt.dayLabel(d, today),
            selected: d == day,
            onTap: () => ref.read(dayProvider.notifier).state = d,
          ),
        _DayChip(
          label: custom ? fmt.dayLabel(day, today) : 'Pick a day',
          icon: Icons.calendar_month_outlined,
          selected: custom,
          onTap: () async {
            final picked = await showDatePicker(
              context: context,
              initialDate: day,
              firstDate: today.subtract(const Duration(days: 365)),
              lastDate: today.add(const Duration(days: 7)),
            );
            if (picked != null) {
              ref.read(dayProvider.notifier).state = DateTime(
                picked.year,
                picked.month,
                picked.day,
              );
            }
          },
        ),
      ],
    );
  }
}

class _DayChip extends StatelessWidget {
  const _DayChip({
    required this.label,
    required this.selected,
    required this.onTap,
    this.icon,
  });
  final String label;
  final bool selected;
  final VoidCallback onTap;
  final IconData? icon;

  @override
  Widget build(BuildContext context) => Material(
    color: selected ? Palette.turfDeep : Palette.surface,
    shape: RoundedRectangleBorder(
      borderRadius: Radii.chipAll,
      side: BorderSide(color: selected ? Palette.turf : Palette.line),
    ),
    child: InkWell(
      borderRadius: Radii.chipAll,
      onTap: onTap,
      child: Padding(
        padding: const EdgeInsets.symmetric(
          horizontal: Space.m,
          vertical: Space.s,
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            if (icon != null) ...[
              Icon(
                icon,
                size: 16,
                color: selected ? Palette.turf : Palette.muted,
              ),
              const SizedBox(width: Space.xs),
            ],
            Text(
              label,
              style: Typo.chip.copyWith(
                color: selected ? Palette.turf : Palette.ink,
              ),
            ),
          ],
        ),
      ),
    ),
  );
}

/// The runner's saddlecloth number in a rounded square.
class Saddlecloth extends StatelessWidget {
  const Saddlecloth(
    this.number, {
    super.key,
    this.tone = Palette.raised,
    this.ink = Palette.ink,
    this.size = 30,
  });
  final int number;
  final Color tone;
  final Color ink;
  final double size;

  @override
  Widget build(BuildContext context) => Container(
    width: size,
    height: size,
    alignment: Alignment.center,
    decoration: BoxDecoration(
      color: tone,
      borderRadius: BorderRadius.circular(size * 0.28),
      border: Border.all(color: Palette.line),
    ),
    child: Text(
      '$number',
      style: Typo.chip.copyWith(fontSize: size * 0.43, color: ink),
    ),
  );
}

Color confidenceTone(Confidence c) => switch (c) {
  Confidence.high => Palette.turf,
  Confidence.medium => Palette.sky,
  Confidence.low => Palette.muted,
};

Color outcomeTone(Outcome? o) => switch (o) {
  Outcome.won => Palette.turf,
  Outcome.placed => Palette.sky,
  Outcome.lost => Palette.coral,
  Outcome.voided || null => Palette.muted,
};
