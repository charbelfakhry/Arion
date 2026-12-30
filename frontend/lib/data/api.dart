import 'dart:async';
import 'dart:convert';

import 'package:http/http.dart' as http;

import '../domain/errors.dart';
import 'json.dart';

export '../domain/errors.dart';

/// The one HTTP client of the app: same-origin JSON under `/api/v1`, an 8 s
/// timeout on every call, and the CSRF token echoed on unsafe requests.
class Api {
  Api(
    this._http, {
    required this.csrfToken,
    this.base = '',
    this.timeout = const Duration(seconds: 8),
    this.onSignedOut,
  });

  final http.Client _http;
  final String base;
  final Duration timeout;

  /// Reads the XSRF-TOKEN cookie the server set.
  final String? Function() csrfToken;

  /// Called when the server says the session is gone.
  void Function()? onSignedOut;

  static const _json = {'Content-Type': 'application/json'};

  Uri _uri(String path, [Map<String, String>? query]) {
    final u = Uri.parse('$base/api/v1$path');
    return query == null || query.isEmpty
        ? u
        : u.replace(queryParameters: query);
  }

  Future<String> get(String path, {Map<String, String>? query}) =>
      _send(() => _http.get(_uri(path, query)));

  Future<String> post(String path, [Object? body]) =>
      _unsafe((h) => _http.post(_uri(path), headers: h, body: _encode(body)));

  Future<String> patch(String path, Object body) =>
      _unsafe((h) => _http.patch(_uri(path), headers: h, body: _encode(body)));

  Future<String> delete(String path, [Object? body]) =>
      _unsafe((h) => _http.delete(_uri(path), headers: h, body: _encode(body)));

  static String? _encode(Object? body) =>
      body == null ? null : jsonEncode(body);

  Future<String> _unsafe(
    Future<http.Response> Function(Map<String, String>) send,
  ) async {
    var token = csrfToken();
    if (token == null) {
      // The first unsafe call of a visit: have the server set the cookie.
      await get('/auth/csrf');
      token = csrfToken();
    }
    return _send(() => send({..._json, 'X-XSRF-TOKEN': ?token}));
  }

  Future<String> _send(Future<http.Response> Function() call) async {
    final http.Response res;
    try {
      res = await call().timeout(timeout);
    } on TimeoutException {
      throw const ApiException(0, 'Arion took too long to answer. Try again.');
    } on http.ClientException {
      throw const ApiException(
        0,
        'Arion could not be reached. Check your connection.',
      );
    }
    if (res.statusCode >= 200 && res.statusCode < 300) return res.body;
    if (res.statusCode == 401) onSignedOut?.call();
    throw ApiException(
      res.statusCode,
      _message(res),
      retryAfter: switch (int.tryParse(res.headers['retry-after'] ?? '')) {
        final int s => Duration(seconds: s),
        null => null,
      },
    );
  }

  static String _message(http.Response res) {
    try {
      final detail = J.decode(res.body).strOr('detail');
      if (detail != null && detail.isNotEmpty) {
        return detail[0].toUpperCase() + detail.substring(1);
      }
    } on FormatException {
      // Not a problem document; fall through to a generic message.
    }
    return switch (res.statusCode) {
      401 => 'Please sign in.',
      403 => 'You don’t have access to that.',
      404 => 'That could not be found.',
      429 => 'Too many attempts. Wait a few minutes and try again.',
      >= 500 => 'Arion had a problem. Try again shortly.',
      _ => 'That request was not accepted.',
    };
  }
}
