import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../domain/errors.dart';
import '../style/tokens.dart';

/// The Arion mark: a rail curving into the home straight, with the leader's
/// dot on the line. Drawn, so it is sharp at any size and costs no asset.
class ArionMark extends StatelessWidget {
  const ArionMark({super.key, this.size = 28});
  final double size;

  @override
  Widget build(BuildContext context) => SizedBox.square(
    dimension: size,
    child: const CustomPaint(painter: _MarkPainter()),
  );
}

class _MarkPainter extends CustomPainter {
  const _MarkPainter();

  @override
  void paint(Canvas canvas, Size size) {
    final s = size.width;
    final stroke = s * 0.11;
    final outer = Paint()
      ..color = Palette.turf
      ..style = PaintingStyle.stroke
      ..strokeWidth = stroke
      ..strokeCap = StrokeCap.round;
    final inner = Paint()
      ..color = Palette.ink.withValues(alpha: 0.55)
      ..style = PaintingStyle.stroke
      ..strokeWidth = stroke * 0.55
      ..strokeCap = StrokeCap.round;
    // Two rails: a turn that straightens to the right.
    Path rail(double inset) => Path()
      ..moveTo(s * 0.14 + inset, s * 0.86)
      ..cubicTo(
        s * 0.14 + inset,
        s * 0.34 + inset * 0.6,
        s * 0.34 + inset * 0.6,
        s * 0.14 + inset,
        s * 0.86,
        s * 0.14 + inset,
      );
    canvas.drawPath(rail(0), outer);
    canvas.drawPath(rail(s * 0.24), inner);
    canvas.drawCircle(
      Offset(s * 0.86, s * 0.86),
      s * 0.1,
      Paint()..color = Palette.amber,
    );
  }

  @override
  bool shouldRepaint(_MarkPainter old) => false;
}

class Wordmark extends StatelessWidget {
  const Wordmark({super.key});

  @override
  Widget build(BuildContext context) => Row(
    mainAxisSize: MainAxisSize.min,
    children: [
      const ArionMark(),
      const SizedBox(width: Space.s),
      Text('ARION', style: Typo.heading.copyWith(letterSpacing: 3.2)),
    ],
  );
}

/// A small uppercase label above a section.
class SectionLabel extends StatelessWidget {
  const SectionLabel(this.text, {super.key, this.trailing});
  final String text;
  final Widget? trailing;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(bottom: Space.s),
    child: Row(
      children: [
        Expanded(child: Text(text.toUpperCase(), style: Typo.label)),
        ?trailing,
      ],
    ),
  );
}

/// A rounded tag; [tone] colours it.
class Tag extends StatelessWidget {
  const Tag(this.text, {super.key, this.tone = Palette.muted, this.filled});
  final String text;
  final Color tone;
  final bool? filled;

  @override
  Widget build(BuildContext context) {
    final solid = filled ?? false;
    return DecoratedBox(
      decoration: BoxDecoration(
        color: solid ? tone : tone.withValues(alpha: 0.12),
        borderRadius: Radii.chipAll,
        border: Border.all(color: tone.withValues(alpha: solid ? 1 : 0.35)),
      ),
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 2),
        child: Text(
          text,
          style: Typo.chip.copyWith(
            fontSize: 11,
            color: solid ? Palette.night : tone,
          ),
        ),
      ),
    );
  }
}

/// A raised panel with the standard border and padding. A [Material], so
/// list tiles and buttons inside it show their ink.
class Panel extends StatelessWidget {
  const Panel({
    super.key,
    required this.child,
    this.padding = const EdgeInsets.all(Space.l),
  });
  final Widget child;
  final EdgeInsets padding;

  @override
  Widget build(BuildContext context) => Material(
    color: Palette.surface,
    shape: const RoundedRectangleBorder(
      borderRadius: Radii.cardAll,
      side: BorderSide(color: Palette.line),
    ),
    child: Padding(padding: padding, child: child),
  );
}

/// Win prices over time; green when the latest is shorter than the first.
class Sparkline extends StatelessWidget {
  const Sparkline(this.values, {super.key, this.width = 64, this.height = 22});
  final List<double> values;
  final double width;
  final double height;

  @override
  Widget build(BuildContext context) => RepaintBoundary(
    child: SizedBox(
      width: width,
      height: height,
      child: CustomPaint(painter: _SparkPainter(values)),
    ),
  );
}

class _SparkPainter extends CustomPainter {
  _SparkPainter(this.values);
  final List<double> values;

  @override
  void paint(Canvas canvas, Size size) {
    if (values.length < 2) {
      final p = Paint()
        ..color = Palette.faint
        ..strokeWidth = 1;
      canvas.drawLine(
        Offset(0, size.height / 2),
        Offset(size.width, size.height / 2),
        p,
      );
      return;
    }
    // Plot implied probability, so firming rises, which reads naturally.
    final probs = [for (final v in values) v > 0 ? 1 / v : 0.0];
    var lo = probs.first, hi = probs.first;
    for (final p in probs) {
      if (p < lo) lo = p;
      if (p > hi) hi = p;
    }
    final span = (hi - lo).abs() < 1e-9 ? 1.0 : hi - lo;
    final dx = size.width / (probs.length - 1);
    final path = Path();
    for (var i = 0; i < probs.length; i++) {
      final y = size.height - 2 - (probs[i] - lo) / span * (size.height - 4);
      i == 0 ? path.moveTo(0, y) : path.lineTo(i * dx, y);
    }
    final firming = values.last < values.first;
    final drifting = values.last > values.first;
    final colour = firming
        ? Palette.turf
        : drifting
        ? Palette.amber
        : Palette.muted;
    canvas.drawPath(
      path,
      Paint()
        ..color = colour
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.6
        ..strokeJoin = StrokeJoin.round
        ..strokeCap = StrokeCap.round,
    );
    final lastY =
        size.height - 2 - (probs.last - lo) / span * (size.height - 4);
    canvas.drawCircle(Offset(size.width, lastY), 2.2, Paint()..color = colour);
  }

  @override
  bool shouldRepaint(_SparkPainter old) => !identical(old.values, values);
}

/// A horizontal bar for a probability in 0..1.
class ProbabilityBar extends StatelessWidget {
  const ProbabilityBar({
    super.key,
    required this.value,
    this.tone = Palette.turf,
    this.height = 6,
  });
  final double value;
  final Color tone;
  final double height;

  @override
  Widget build(BuildContext context) => ClipRRect(
    borderRadius: BorderRadius.circular(height),
    child: SizedBox(
      height: height,
      child: Stack(
        fit: StackFit.expand,
        children: [
          const ColoredBox(color: Palette.raised),
          FractionallySizedBox(
            alignment: Alignment.centerLeft,
            widthFactor: value.clamp(0.0, 1.0),
            child: ColoredBox(color: tone),
          ),
        ],
      ),
    ),
  );
}

/// The standard loading, error and data handling for an [AsyncValue].
class AsyncBody<T> extends StatelessWidget {
  const AsyncBody({
    super.key,
    required this.value,
    required this.data,
    required this.onRetry,
  });
  final AsyncValue<T> value;
  final Widget Function(T) data;
  final VoidCallback onRetry;

  @override
  Widget build(BuildContext context) => value.when(
    skipLoadingOnRefresh: true,
    skipLoadingOnReload: true,
    data: data,
    loading: () => const LoadingNotice(),
    error: (e, _) => ErrorNotice(error: e, onRetry: onRetry),
  );
}

class LoadingNotice extends StatelessWidget {
  const LoadingNotice({super.key});

  @override
  Widget build(BuildContext context) => const Center(
    child: Padding(
      padding: EdgeInsets.all(Space.xxl),
      child: SizedBox.square(
        dimension: 28,
        child: CircularProgressIndicator(strokeWidth: 2.5),
      ),
    ),
  );
}

class ErrorNotice extends StatelessWidget {
  const ErrorNotice({super.key, required this.error, required this.onRetry});
  final Object error;
  final VoidCallback onRetry;

  static String describe(Object e) => switch (e) {
    ApiException() => e.message,
    FormatException() => 'Arion sent something this app could not read.',
    _ => 'Something went wrong.',
  };

  @override
  Widget build(BuildContext context) => Center(
    child: Padding(
      padding: const EdgeInsets.all(Space.xxl),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          const Icon(Icons.wifi_tethering_error, color: Palette.amber),
          const SizedBox(height: Space.m),
          Text(
            describe(error),
            style: Typo.bodyMuted,
            textAlign: TextAlign.center,
          ),
          const SizedBox(height: Space.l),
          OutlinedButton(onPressed: onRetry, child: const Text('Try again')),
        ],
      ),
    ),
  );
}

class EmptyNotice extends StatelessWidget {
  const EmptyNotice({
    super.key,
    required this.icon,
    required this.title,
    this.body,
  });
  final IconData icon;
  final String title;
  final String? body;

  @override
  Widget build(BuildContext context) => Center(
    child: Padding(
      padding: const EdgeInsets.all(Space.xxl),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(icon, color: Palette.faint, size: 36),
          const SizedBox(height: Space.m),
          Text(title, style: Typo.heading, textAlign: TextAlign.center),
          if (body != null) ...[
            const SizedBox(height: Space.xs),
            Text(body!, style: Typo.bodyMuted, textAlign: TextAlign.center),
          ],
        ],
      ),
    ),
  );
}

/// Centres page content and caps its width on large screens.
class PageWidth extends StatelessWidget {
  const PageWidth({super.key, required this.child});
  final Widget child;

  @override
  Widget build(BuildContext context) => Align(
    alignment: Alignment.topCenter,
    child: ConstrainedBox(
      constraints: const BoxConstraints(maxWidth: Layout.maxContent),
      // Full width up to the cap, so every block on a page shares one edge.
      child: SizedBox(width: double.infinity, child: child),
    ),
  );
}

/// Shows an error from an action (not a load) as a snack bar.
void showError(BuildContext context, Object error) {
  ScaffoldMessenger.of(
    context,
  ).showSnackBar(SnackBar(content: Text(ErrorNotice.describe(error))));
}

void showMessage(BuildContext context, String message) {
  ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(message)));
}
