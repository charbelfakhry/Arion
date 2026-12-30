import 'package:flutter/widgets.dart';

/// The app's sections, in navigation order, with their URL paths.
enum Section {
  today('/', 'Today'),
  selections('/selections', 'Selections'),
  results('/results', 'Results'),
  blackbook('/blackbook', 'Blackbook'),
  alerts('/alerts', 'Alerts'),
  account('/account', 'Account'),
  admin('/admin', 'Admin');

  const Section(this.path, this.label);
  final String path;
  final String label;

  static Section? byPath(String path) {
    for (final s in values) {
      if (s.path == path) return s;
    }
    return null;
  }
}

const racePrefix = '/races/';

/// The race id in a path such as `/races/<id>`, or null.
String? raceIdIn(String path) {
  if (!path.startsWith(racePrefix)) return null;
  final id = path.substring(racePrefix.length);
  return RegExp(r'^[0-9a-fA-F-]{36}$').hasMatch(id) ? id : null;
}

void openRace(BuildContext context, String raceId) =>
    Navigator.of(context).pushNamed('$racePrefix$raceId');
