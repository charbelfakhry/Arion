import 'dart:convert';

/// A typed reader over one decoded JSON object. Every getter checks the shape
/// and throws [FormatException] naming the path, so a bad payload fails at the
/// boundary instead of half-rendering.
final class J {
  J(Object? value, [this.path = r'$'])
    : _m = value is Map<String, Object?>
          ? value
          : throw FormatException('$path: expected an object');

  /// Decodes a response body that must be one JSON object.
  factory J.decode(String body) => J(jsonDecode(body));

  final Map<String, Object?> _m;
  final String path;

  bool has(String key) => _m[key] != null;

  Never _bad(String key, String want) =>
      throw FormatException('$path.$key: expected $want, got ${_m[key]}');

  String str(String key) {
    final v = _m[key];
    return v is String ? v : _bad(key, 'a string');
  }

  String? strOr(String key) {
    final v = _m[key];
    if (v == null) return null;
    return v is String ? v : _bad(key, 'a string');
  }

  int integer(String key) {
    final v = _m[key];
    return v is int ? v : _bad(key, 'an integer');
  }

  int? intOr(String key) {
    final v = _m[key];
    if (v == null) return null;
    return v is int ? v : _bad(key, 'an integer');
  }

  double number(String key) {
    final v = _m[key];
    return v is num ? v.toDouble() : _bad(key, 'a number');
  }

  double? numOr(String key) {
    final v = _m[key];
    if (v == null) return null;
    return v is num ? v.toDouble() : _bad(key, 'a number');
  }

  bool flag(String key) {
    final v = _m[key];
    return v is bool ? v : _bad(key, 'a boolean');
  }

  bool? flagOr(String key) {
    final v = _m[key];
    if (v == null) return null;
    return v is bool ? v : _bad(key, 'a boolean');
  }

  DateTime time(String key) {
    final t = DateTime.tryParse(str(key));
    return t ?? _bad(key, 'a timestamp');
  }

  DateTime? timeOr(String key) {
    final s = strOr(key);
    if (s == null) return null;
    return DateTime.tryParse(s) ?? _bad(key, 'a timestamp');
  }

  J obj(String key) => J(_m[key], '$path.$key');

  J? objOr(String key) => _m[key] == null ? null : obj(key);

  List<T> list<T>(String key, T Function(J) parse) {
    final v = _m[key];
    if (v is! List) _bad(key, 'a list');
    return List<T>.unmodifiable([
      for (var i = 0; i < v.length; i++) parse(J(v[i], '$path.$key[$i]')),
    ]);
  }

  List<double> numbers(String key) {
    final v = _m[key];
    if (v is! List) _bad(key, 'a list');
    return List<double>.unmodifiable([
      for (final x in v)
        if (x is num) x.toDouble() else _bad(key, 'a list of numbers'),
    ]);
  }

  List<String> strings(String key) {
    final v = _m[key];
    if (v is! List) _bad(key, 'a list');
    return List<String>.unmodifiable([
      for (final x in v)
        if (x is String) x else _bad(key, 'a list of strings'),
    ]);
  }

  /// One of [values] by its wire name.
  T pick<T extends Enum>(String key, List<T> values, String Function(T) wire) {
    final s = str(key);
    for (final v in values) {
      if (wire(v) == s) return v;
    }
    return _bad(key, 'one of ${values.map(wire).join('|')}');
  }

  T? pickOr<T extends Enum>(
    String key,
    List<T> values,
    String Function(T) wire,
  ) => _m[key] == null ? null : pick(key, values, wire);
}

/// Decodes a body that must be a JSON array of objects.
List<T> decodeList<T>(String body, T Function(J) parse) {
  final v = jsonDecode(body);
  if (v is! List) throw const FormatException(r'$: expected a list');
  return List<T>.unmodifiable([
    for (var i = 0; i < v.length; i++) parse(J(v[i], '\$[$i]')),
  ]);
}

/// `value?.let(parse)` parses an optional nested object.
extension Let<T> on T {
  R let<R>(R Function(T) f) => f(this);
}
