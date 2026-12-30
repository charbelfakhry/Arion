import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

/// The layering rules, checked on the sources:
///
/// * `domain/` is plain Dart: no Flutter, no JSON, no other layer.
/// * `data/` (API, mappers, repositories, the browser) never reaches up into
///   state or screens.
/// * `state/` reaches the network only through repositories.
/// * Screens use `domain/` and `state/` only: never `data/`, HTTP or JSON,
///   and they act through notifiers, never a repository.
void main() {
  final files = Directory('lib')
      .listSync(recursive: true)
      .whereType<File>()
      .where((f) => f.path.endsWith('.dart'))
      .map(
        (f) => (path: f.path.replaceAll(r'\', '/'), text: f.readAsStringSync()),
      )
      .toList();

  Iterable<String> imports(String text) => RegExp(
    r"^(?:import|export) '([^']+)'",
    multiLine: true,
  ).allMatches(text).map((m) => m.group(1)!);

  List<String> offenders(
    bool Function(String path) inLayer,
    bool Function(String import) forbidden,
  ) => [
    for (final f in files)
      if (inLayer(f.path))
        for (final i in imports(f.text))
          if (forbidden(i)) '${f.path} imports $i',
  ];

  bool layer(String path, String name) => path.startsWith('lib/$name/');
  bool screen(String path) =>
      !layer(path, 'domain') && !layer(path, 'data') && !layer(path, 'state');

  test('the domain is plain Dart', () {
    expect(
      offenders(
        (p) => layer(p, 'domain'),
        (i) =>
            i.startsWith('package:') ||
            i == 'dart:convert' ||
            i.contains('data/') ||
            i.contains('state/'),
      ),
      isEmpty,
    );
  });

  test('data never reaches up into state or screens', () {
    expect(
      offenders(
        (p) => layer(p, 'data'),
        (i) =>
            i.contains('state/') ||
            (i.startsWith('../') && !i.startsWith('../domain/')),
      ),
      isEmpty,
    );
  });

  test('state reaches the network only through repositories', () {
    // core.dart is the composition root: it builds the API and the browser
    // plumbing the repositories are made from.
    expect(
      offenders(
        (p) => layer(p, 'state') && !p.endsWith('/core.dart'),
        (i) =>
            i.startsWith('package:http') ||
            (i.contains('data/') &&
                !i.endsWith('data/repositories.dart') &&
                !i.endsWith('data/requests.dart')),
      ),
      isEmpty,
    );
  });

  test('screens use only domain and state', () {
    expect(
      offenders(
        screen,
        (i) =>
            i.contains('data/') ||
            i.startsWith('package:http') ||
            i == 'dart:convert',
      ),
      isEmpty,
    );
  });

  test('screens act through notifiers, never repositories', () {
    expect([
      for (final f in files)
        if (screen(f.path) && f.text.contains('RepositoryProvider')) f.path,
    ], isEmpty);
  });
}
