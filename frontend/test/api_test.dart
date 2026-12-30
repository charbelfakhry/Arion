import 'dart:async';

import 'package:arion/data/api.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

void main() {
  test(
    'fetches the CSRF cookie before the first unsafe call and echoes it',
    () async {
      String? cookie;
      final seen = <String, String?>{};
      final api = Api(
        MockClient((req) async {
          if (req.url.path == '/api/v1/auth/csrf') {
            cookie = 'tok-1';
            return http.Response('', 204);
          }
          seen[req.url.path] = req.headers['X-XSRF-TOKEN'];
          expect(req.headers['Content-Type'], startsWith('application/json'));
          return http.Response('{}', 200);
        }),
        csrfToken: () => cookie,
      );
      await api.post('/blackbook', {'type': 'horse'});
      expect(seen['/api/v1/blackbook'], 'tok-1');
    },
  );

  test(
    'a 401 reports the session ended and carries the server message',
    () async {
      var ended = 0;
      final api = Api(
        MockClient(
          (_) async => http.Response('{"detail":"session expired"}', 401),
        ),
        csrfToken: () => 't',
        onSignedOut: () => ended++,
      );
      await expectLater(
        api.get('/me'),
        throwsA(
          isA<ApiException>()
              .having((e) => e.signedOut, 'signedOut', isTrue)
              .having((e) => e.message, 'message', 'Session expired'),
        ),
      );
      expect(ended, 1);
    },
  );

  test('429 carries Retry-After and a plain message', () async {
    final api = Api(
      MockClient(
        (_) async => http.Response('', 429, headers: {'retry-after': '120'}),
      ),
      csrfToken: () => 't',
    );
    await expectLater(
      api.post('/auth/login', {}),
      throwsA(
        isA<ApiException>()
            .having(
              (e) => e.retryAfter,
              'retryAfter',
              const Duration(minutes: 2),
            )
            .having((e) => e.message, 'message', contains('Too many attempts')),
      ),
    );
  });

  test('every call is bounded by the timeout', () async {
    final api = Api(
      MockClient((_) => Completer<http.Response>().future),
      csrfToken: () => 't',
      timeout: const Duration(milliseconds: 20),
    );
    await expectLater(
      api.get('/meetings'),
      throwsA(isA<ApiException>().having((e) => e.status, 'status', 0)),
    );
  });

  test('query parameters are encoded', () async {
    Uri? got;
    final api = Api(
      MockClient((req) async {
        got = req.url;
        return http.Response('[]', 200);
      }),
      csrfToken: () => null,
    );
    await api.get(
      '/blackbook/search',
      query: {'type': 'horse', 'q': "o'reilly & co"},
    );
    expect(got!.queryParameters['q'], "o'reilly & co");
  });
}
