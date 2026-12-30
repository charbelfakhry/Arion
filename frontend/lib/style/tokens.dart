import 'package:flutter/material.dart';

/// "Night Meet": Arion's design language. A deep slate night, turf green for
/// what is going right (firming, winners, the leader's line) and signal amber
/// for what needs attention (drifting, close to the jump). This file is the
/// only place colours, type, spacing and motion are defined.
abstract final class Palette {
  static const night = Color(0xFF0A101C);
  static const surface = Color(0xFF111A2A);
  static const raised = Color(0xFF182338);
  static const line = Color(0xFF243249);
  static const ink = Color(0xFFE9EEF6);
  static const muted = Color(0xFF93A0B7);
  static const faint = Color(0xFF5A6781);
  static const turf = Color(0xFF34D399);
  static const turfDeep = Color(0xFF0F5C43);
  static const amber = Color(0xFFFFB648);
  static const amberDeep = Color(0xFF5E4214);
  static const sky = Color(0xFF6CB8FF);
  static const coral = Color(0xFFFF7A6B);

  /// The track surface in the speed map.
  static const track = Color(0xFF0E2A22);
  static const trackEdge = Color(0xFF1D4A3B);
  static const rail = Color(0xFFDDE6F2);

  static const transparent = Color(0x00000000);
}

abstract final class Space {
  static const xs = 4.0;
  static const s = 8.0;
  static const m = 12.0;
  static const l = 16.0;
  static const xl = 24.0;
  static const xxl = 32.0;
}

abstract final class Radii {
  static const chip = Radius.circular(8);
  static const card = Radius.circular(14);
  static const cardAll = BorderRadius.all(card);
  static const chipAll = BorderRadius.all(chip);
}

abstract final class Motion {
  static const quick = Duration(milliseconds: 180);
  static const flash = Duration(milliseconds: 1100);
  static const settle = Duration(milliseconds: 1600);
  static const stagger = Duration(milliseconds: 55);
  static const debounce = Duration(milliseconds: 300);
  static const liveBatch = Duration(milliseconds: 120);
}

abstract final class Layout {
  /// At and above this width screens use side-by-side panes and a nav rail.
  static const wide = 850.0;
  static const maxContent = 1240.0;

  /// The left and right inset that lines a full-bleed block (a grid, a
  /// horizontal strip) up with page content capped at [maxContent].
  static double inset(double width) =>
      width - 2 * Space.l > maxContent ? (width - maxContent) / 2 : Space.l;

  static bool isWide(BuildContext context) =>
      MediaQuery.sizeOf(context).width >= wide;
}

abstract final class Typo {
  static const family = 'SpaceGrotesk';
  static const _tabular = [FontFeature.tabularFigures()];

  static TextStyle _w(
    double size,
    double weight,
    Color color, {
    double? spacing,
    double height = 1.3,
  }) => TextStyle(
    fontFamily: family,
    fontSize: size,
    fontWeight: _weight(weight),
    fontVariations: [FontVariation.weight(weight)],
    fontFeatures: _tabular,
    letterSpacing: spacing,
    height: height,
    color: color,
  );

  static FontWeight _weight(double w) => w >= 650
      ? FontWeight.w700
      : w >= 550
      ? FontWeight.w600
      : w >= 450
      ? FontWeight.w500
      : FontWeight.w400;

  static final display = _w(30, 680, Palette.ink, spacing: -0.6, height: 1.1);
  static final title = _w(20, 640, Palette.ink, spacing: -0.2);
  static final heading = _w(16, 600, Palette.ink);
  static final body = _w(14, 420, Palette.ink);
  static final bodyMuted = _w(14, 420, Palette.muted);
  static final small = _w(12.5, 420, Palette.muted);
  static final label = _w(11, 600, Palette.muted, spacing: 1.1);
  static final figure = _w(15, 600, Palette.ink);
  static final figureLarge = _w(22, 660, Palette.ink, spacing: -0.3);
  static final chip = _w(12, 620, Palette.ink);
}

/// The Material theme, derived from the tokens above.
ThemeData nightMeetTheme() {
  const scheme = ColorScheme.dark(
    primary: Palette.turf,
    onPrimary: Palette.night,
    secondary: Palette.amber,
    onSecondary: Palette.night,
    surface: Palette.surface,
    onSurface: Palette.ink,
    error: Palette.coral,
    onError: Palette.night,
    outline: Palette.line,
  );
  final base = ThemeData(
    useMaterial3: true,
    colorScheme: scheme,
    scaffoldBackgroundColor: Palette.night,
    fontFamily: Typo.family,
    splashFactory: InkSparkle.splashFactory,
  );
  return base.copyWith(
    textTheme: base.textTheme.apply(
      bodyColor: Palette.ink,
      displayColor: Palette.ink,
      fontFamily: Typo.family,
    ),
    dividerTheme: const DividerThemeData(color: Palette.line, space: 1),
    cardTheme: const CardThemeData(
      color: Palette.surface,
      elevation: 0,
      margin: EdgeInsets.zero,
      shape: RoundedRectangleBorder(
        borderRadius: Radii.cardAll,
        side: BorderSide(color: Palette.line),
      ),
    ),
    inputDecorationTheme: InputDecorationTheme(
      filled: true,
      fillColor: Palette.raised,
      labelStyle: Typo.bodyMuted,
      hintStyle: Typo.bodyMuted,
      border: const OutlineInputBorder(
        borderRadius: Radii.chipAll,
        borderSide: BorderSide(color: Palette.line),
      ),
      enabledBorder: const OutlineInputBorder(
        borderRadius: Radii.chipAll,
        borderSide: BorderSide(color: Palette.line),
      ),
      focusedBorder: const OutlineInputBorder(
        borderRadius: Radii.chipAll,
        borderSide: BorderSide(color: Palette.turf, width: 1.5),
      ),
    ),
    filledButtonTheme: FilledButtonThemeData(
      style: FilledButton.styleFrom(
        backgroundColor: Palette.turf,
        foregroundColor: Palette.night,
        textStyle: Typo.chip.copyWith(fontSize: 14),
        padding: const EdgeInsets.symmetric(
          horizontal: Space.xl,
          vertical: Space.m,
        ),
        shape: const RoundedRectangleBorder(borderRadius: Radii.chipAll),
      ),
    ),
    outlinedButtonTheme: OutlinedButtonThemeData(
      style: OutlinedButton.styleFrom(
        foregroundColor: Palette.ink,
        side: const BorderSide(color: Palette.line),
        textStyle: Typo.chip.copyWith(fontSize: 14),
        shape: const RoundedRectangleBorder(borderRadius: Radii.chipAll),
      ),
    ),
    textButtonTheme: TextButtonThemeData(
      style: TextButton.styleFrom(
        foregroundColor: Palette.turf,
        textStyle: Typo.chip.copyWith(fontSize: 14),
      ),
    ),
    switchTheme: SwitchThemeData(
      thumbColor: WidgetStateProperty.resolveWith(
        (s) => s.contains(WidgetState.selected) ? Palette.night : Palette.muted,
      ),
      trackColor: WidgetStateProperty.resolveWith(
        (s) => s.contains(WidgetState.selected) ? Palette.turf : Palette.raised,
      ),
      trackOutlineColor: const WidgetStatePropertyAll(Palette.line),
    ),
    snackBarTheme: SnackBarThemeData(
      backgroundColor: Palette.raised,
      contentTextStyle: Typo.body,
      behavior: SnackBarBehavior.floating,
    ),
    navigationRailTheme: NavigationRailThemeData(
      backgroundColor: Palette.night,
      indicatorColor: Palette.turfDeep,
      selectedIconTheme: const IconThemeData(color: Palette.turf),
      unselectedIconTheme: const IconThemeData(color: Palette.muted),
      selectedLabelTextStyle: Typo.chip.copyWith(color: Palette.turf),
      unselectedLabelTextStyle: Typo.chip.copyWith(color: Palette.muted),
    ),
    navigationBarTheme: NavigationBarThemeData(
      backgroundColor: Palette.surface,
      indicatorColor: Palette.turfDeep,
      labelTextStyle: WidgetStatePropertyAll(Typo.chip.copyWith(fontSize: 11)),
      iconTheme: WidgetStateProperty.resolveWith(
        (s) => IconThemeData(
          color: s.contains(WidgetState.selected)
              ? Palette.turf
              : Palette.muted,
        ),
      ),
    ),
    progressIndicatorTheme: const ProgressIndicatorThemeData(
      color: Palette.turf,
    ),
  );
}
