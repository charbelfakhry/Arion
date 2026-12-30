import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'account/account_screen.dart';
import 'account/sign_in_screen.dart';
import 'admin/admin_screen.dart';
import 'alerts/alerts_screen.dart';
import 'blackbook/blackbook_screen.dart';
import 'common/widgets.dart';
import 'domain/client.dart';
import 'state/providers.dart';
import 'navigation.dart';
import 'race/race_screen.dart';
import 'results/results_screen.dart';
import 'selections/selections_screen.dart';
import 'style/tokens.dart';
import 'today/today_screen.dart';

final _navigator = GlobalKey<NavigatorState>();
final _messenger = GlobalKey<ScaffoldMessengerState>();

class ArionApp extends StatelessWidget {
  const ArionApp({super.key});

  @override
  Widget build(BuildContext context) => MaterialApp(
    title: 'Arion',
    debugShowCheckedModeBanner: false,
    theme: nightMeetTheme(),
    navigatorKey: _navigator,
    scaffoldMessengerKey: _messenger,
    onGenerateInitialRoutes: (initial) => [
      if (raceIdIn(initial) != null) _sectionRoute(Section.today),
      route(RouteSettings(name: initial)),
    ],
    onGenerateRoute: route,
    builder: (context, child) => _Gate(child: child!),
  );

  static Route<void> route(RouteSettings settings) {
    final name = settings.name ?? '/';
    final race = raceIdIn(name);
    if (race != null) {
      return MaterialPageRoute(
        settings: settings,
        builder: (_) => RaceScreen(raceId: race),
      );
    }
    return _sectionRoute(Section.byPath(name) ?? Section.today);
  }

  static Route<void> _sectionRoute(Section s) => PageRouteBuilder(
    settings: RouteSettings(name: s.path),
    pageBuilder: (_, _, _) => HomeShell(initial: s),
    transitionDuration: Duration.zero,
  );
}

/// Shows sign-in until there is a session; the navigator underneath keeps
/// any deep link, so a visitor lands on the race they followed after signing
/// in. While signed in it holds the live connection open.
class _Gate extends ConsumerWidget {
  const _Gate({required this.child});
  final Widget child;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final session = ref.watch(sessionProvider);
    return session.when(
      skipLoadingOnRefresh: true,
      skipLoadingOnReload: true,
      loading: () => const _Splash(),
      error: (e, _) => Scaffold(
        body: ErrorNotice(
          error: e,
          onRetry: () => ref.invalidate(sessionProvider),
        ),
      ),
      data: (profile) =>
          profile == null ? const _SignedOut() : _Live(child: child),
    );
  }
}

/// Sign-in in a navigator of its own: it sits in place of the app's
/// navigator, and text fields and dialogs need the overlay one provides.
class _SignedOut extends StatelessWidget {
  const _SignedOut();

  @override
  Widget build(BuildContext context) => Navigator(
    onGenerateRoute: (_) =>
        MaterialPageRoute<void>(builder: (_) => const SignInScreen()),
  );
}

class _Splash extends StatelessWidget {
  const _Splash();

  @override
  Widget build(BuildContext context) =>
      const Scaffold(body: Center(child: ArionMark(size: 56)));
}

/// Keeps the live connection open and announces alerts as they arrive.
class _Live extends ConsumerStatefulWidget {
  const _Live({required this.child});
  final Widget child;

  @override
  ConsumerState<_Live> createState() => _LiveState();
}

class _LiveState extends ConsumerState<_Live> {
  StreamSubscription<AlertItem>? _arrivals;

  @override
  void initState() {
    super.initState();
    _arrivals = ref.read(alertsProvider.notifier).arrivals.listen(_announce);
  }

  @override
  void dispose() {
    _arrivals?.cancel();
    super.dispose();
  }

  void _announce(AlertItem a) {
    final race = a.raceId;
    _messenger.currentState?.showSnackBar(
      SnackBar(
        content: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(a.title, style: Typo.heading),
            Text(a.body, style: Typo.small),
          ],
        ),
        action: race == null
            ? null
            : SnackBarAction(
                label: 'View',
                textColor: Palette.turf,
                onPressed: () =>
                    _navigator.currentState?.pushNamed('$racePrefix$race'),
              ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    ref.watch(liveConnectionProvider);
    return widget.child;
  }
}

/// The sections, with a bottom bar on phones and a rail on wide screens.
class HomeShell extends ConsumerStatefulWidget {
  const HomeShell({super.key, required this.initial});
  final Section initial;

  @override
  ConsumerState<HomeShell> createState() => _HomeShellState();
}

class _HomeShellState extends ConsumerState<HomeShell> {
  late Section _section = widget.initial;

  static const _bar = [
    Section.today,
    Section.selections,
    Section.results,
    Section.blackbook,
    Section.alerts,
  ];

  void _go(Section s) {
    if (s == _section) return;
    setState(() => _section = s);
    SystemNavigator.routeInformationUpdated(uri: Uri.parse(s.path));
  }

  static Widget _screen(Section s) => switch (s) {
    Section.today => const TodayScreen(),
    Section.selections => const SelectionsScreen(),
    Section.results => const ResultsScreen(),
    Section.blackbook => const BlackbookScreen(),
    Section.alerts => const AlertsScreen(),
    Section.account => const AccountScreen(),
    Section.admin => const AdminScreen(),
  };

  static IconData _icon(Section s, {bool on = false}) => switch (s) {
    Section.today => on ? Icons.today : Icons.today_outlined,
    Section.selections => on ? Icons.auto_awesome : Icons.auto_awesome_outlined,
    Section.results => on ? Icons.flag : Icons.flag_outlined,
    Section.blackbook => on ? Icons.bookmarks : Icons.bookmarks_outlined,
    Section.alerts => on ? Icons.notifications : Icons.notifications_none,
    Section.account => on ? Icons.person : Icons.person_outline,
    Section.admin => on ? Icons.monitor_heart : Icons.monitor_heart_outlined,
  };

  @override
  Widget build(BuildContext context) {
    final admin = ref.watch(isAdminProvider);
    final unread = ref.watch(unreadProvider);
    final body = AnimatedSwitcher(
      duration: Motion.quick,
      child: KeyedSubtree(key: ValueKey(_section), child: _screen(_section)),
    );
    Widget icon(Section s, {bool on = false}) {
      final i = Icon(_icon(s, on: on));
      return s == Section.alerts && unread > 0
          ? Badge(
              label: Text(unread > 99 ? '99+' : '$unread'),
              backgroundColor: Palette.amber,
              textColor: Palette.night,
              child: i,
            )
          : i;
    }

    if (Layout.isWide(context)) {
      final sections = [..._bar, Section.account, if (admin) Section.admin];
      final index = sections.indexOf(_section);
      return Scaffold(
        body: SafeArea(
          child: Row(
            children: [
              NavigationRail(
                selectedIndex: index < 0 ? null : index,
                onDestinationSelected: (i) => _go(sections[i]),
                labelType: NavigationRailLabelType.all,
                leading: const Padding(
                  padding: EdgeInsets.symmetric(vertical: Space.l),
                  child: ArionMark(size: 32),
                ),
                destinations: [
                  for (final s in sections)
                    NavigationRailDestination(
                      icon: icon(s),
                      selectedIcon: icon(s, on: true),
                      label: Text(s.label),
                    ),
                ],
              ),
              const VerticalDivider(width: 1),
              Expanded(child: body),
            ],
          ),
        ),
      );
    }

    final index = _bar.indexOf(_section);
    return Scaffold(
      appBar: AppBar(
        backgroundColor: Palette.night,
        surfaceTintColor: Palette.transparent,
        title: const Wordmark(),
        actions: [
          if (admin)
            IconButton(
              tooltip: 'Health',
              onPressed: () => _go(Section.admin),
              icon: Icon(
                _icon(Section.admin, on: _section == Section.admin),
                color: _section == Section.admin ? Palette.turf : Palette.muted,
              ),
            ),
          IconButton(
            tooltip: 'Account',
            onPressed: () => _go(Section.account),
            icon: Icon(
              _icon(Section.account, on: _section == Section.account),
              color: _section == Section.account ? Palette.turf : Palette.muted,
            ),
          ),
          const SizedBox(width: Space.s),
        ],
      ),
      body: body,
      bottomNavigationBar: NavigationBar(
        selectedIndex: index < 0 ? 0 : index,
        onDestinationSelected: (i) => _go(_bar[i]),
        labelBehavior: NavigationDestinationLabelBehavior.alwaysShow,
        height: 64,
        destinations: [
          for (final s in _bar)
            NavigationDestination(
              icon: icon(s),
              selectedIcon: icon(s, on: true),
              label: s.label,
            ),
        ],
      ),
    );
  }
}
