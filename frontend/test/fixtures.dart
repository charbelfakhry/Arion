import 'dart:async';
import 'dart:convert';

import 'package:arion/data/browser.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';

const raceId = '11111111-1111-1111-1111-111111111111';
const otherRaceId = '22222222-2222-2222-2222-222222222222';
const r1 = 'aaaaaaaa-0000-0000-0000-000000000001';
const r2 = 'aaaaaaaa-0000-0000-0000-000000000002';
const r3 = 'aaaaaaaa-0000-0000-0000-000000000003';

String iso(DateTime t) => t.toUtc().toIso8601String();

Map<String, Object?> profileJson({bool admin = false, bool premium = true}) => {
  'id': 7,
  'email': 'client@example.com',
  'displayName': 'Sam Client',
  'role': admin ? 'ADMIN' : 'USER',
  'notifySelections': true,
  'createdAt': '2026-12-01T00:00:00Z',
  'premium': premium,
};

/// `GET /billing`: a paying member, or a free client with the plan on offer.
Map<String, Object?> billingJson({bool premium = true}) => {
  'enabled': true,
  'premium': premium,
  'status': premium ? 'active' : 'none',
  'renewsAt': premium ? '2027-01-30T00:00:00Z' : null,
  'cancelAtPeriodEnd': false,
  'plan': {'amount': 1999, 'currency': 'aud', 'interval': 'month'},
};

/// The race card as a client without a subscription gets it: the selection
/// is a teaser, and the analysis and assessments are withheld.
Map<String, Object?> teaserCardJson() {
  final card = cardJson();
  return {
    ...card,
    'analysis': null,
    'runners': [
      for (final r in card['runners']! as List<Object?>)
        {...r! as Map<String, Object?>, 'assessment': null},
    ],
    'selections': [
      {
        'kind': 'top',
        'runnerId': null,
        'confidence': 'high',
        'price': null,
        'probability': null,
        'rationale': null,
        'publishedAt': '2026-12-30T00:30:00Z',
        'outcome': null,
        'units': null,
        'locked': true,
      },
    ],
  };
}

/// `GET /selections` with one selection, as a member or as a teaser.
Map<String, Object?> selectionDayJson({bool premium = true}) => {
  'date': '2026-12-30',
  'summary': {'count': 1, 'settled': 1, 'won': 1, 'placed': 0, 'units': 2.6},
  'selections': [
    {
      'id': 41,
      'raceId': raceId,
      'venue': 'Flemington',
      'raceNumber': 4,
      'start': '2026-12-30T01:30:00Z',
      'status': 'final',
      'kind': 'top',
      'runnerId': premium ? r1 : null,
      'number': premium ? 1 : null,
      'horse': premium ? 'Turf Signal' : null,
      'confidence': 'high',
      'price': premium ? 3.6 : null,
      'currentPrice': premium ? 3.4 : null,
      'probability': premium ? 0.32 : null,
      'rationale': premium ? 'Fastest recent figure and drawn to lead.' : null,
      'publishedAt': '2026-12-30T00:30:00Z',
      'outcome': 'won',
      'units': 2.6,
      'locked': !premium,
    },
  ],
};

Map<String, Object?> runnerJson(
  String id,
  int number,
  String horse, {
  double? win,
  int? barrier,
  bool scratched = false,
  List<String> followed = const [],
  Map<String, Object?>? assessment,
}) => {
  'id': id,
  'number': number,
  'barrier': barrier ?? number,
  'horseId': 100 + number,
  'horse': horse,
  'jockeyId': 200 + number,
  'jockey': 'Jockey $number',
  'trainerId': 300 + number,
  'trainer': 'Trainer $number',
  'weight': 58.5,
  'claim': null,
  'gear': null,
  'emergency': false,
  'scratched': scratched,
  'lastStarts': '1x23',
  'rating': 70,
  'jockeyForm': {'starts': 50, 'wins': 8, 'places': 20},
  'price': {
    'win': win,
    'place': win == null ? null : (win / 3 + 1),
    'open': win,
    'high': win,
    'low': win,
    'updatedAt': '2026-12-30T01:00:00Z',
  },
  'flucs': win == null ? <double>[] : [win],
  'assessment': assessment,
  'followed': followed,
};

Map<String, Object?> cardJson({DateTime? start, String status = 'open'}) => {
  'id': raceId,
  'meetingId': 'mmmmmmmm-0000-0000-0000-000000000001',
  'venue': 'Flemington',
  'state': 'VIC',
  'date': '2026-12-30',
  'number': 4,
  'name': 'Night Meet Handicap',
  'distance': 1200,
  'class': 'BM78',
  'start': iso(start ?? DateTime.now().add(const Duration(minutes: 42))),
  'actualStart': null,
  'status': status,
  'trackCondition': 'Good 4',
  'weather': 'Fine',
  'rail': 'True',
  'prize': 85000,
  'positionsPaid': 3,
  'updatedAt': '2026-12-30T01:00:00Z',
  'runners': [
    runnerJson(
      r1,
      1,
      'Turf Signal',
      win: 3.4,
      followed: ['horse'],
      assessment: {
        'rating': 1.2,
        'rulesProb': 0.31,
        'mlProb': 0.29,
        'marketProb': 0.27,
        'finalProb': 0.32,
        'edge': 0.088,
        'consensus': 3,
      },
    ),
    runnerJson(r2, 2, 'Amber Rail', win: 4.8),
    runnerJson(r3, 3, 'Slate Night', win: 9.0, barrier: 1),
  ],
  'analysis': {
    'createdAt': '2026-12-30T00:30:00Z',
    'engine': 'arion-1',
    'model': null,
    'modelMode': 'shadow',
    'rules': [
      {
        'rule': 'speed_edge',
        'runnerId': r1,
        'score': 1.5,
        'reason': 'Fastest figure by 1.5 lengths',
      },
      {
        'rule': 'track_distance',
        'runnerId': null,
        'score': null,
        'reason': 'No runner with a winning record here',
      },
    ],
  },
  'selections': [
    {
      'kind': 'top',
      'runnerId': r1,
      'confidence': 'high',
      'price': 3.6,
      'probability': 0.32,
      'rationale': 'Fastest recent figure and drawn to lead.',
      'publishedAt': '2026-12-30T00:30:00Z',
      'outcome': null,
      'units': null,
      'locked': false,
    },
  ],
  'result': null,
};

Map<String, Object?> speedMapJson() => {
  'raceId': raceId,
  'distance': 1200,
  'pace': 'genuine',
  'runners': <Map<String, Object?>>[
    {
      'runnerId': r1,
      'number': 1,
      'horse': 'Turf Signal',
      'barrier': 1,
      'lengths': 0.0,
      'source': 'map',
      'order': 1,
    },
    {
      'runnerId': r3,
      'number': 3,
      'horse': 'Slate Night',
      'barrier': 1,
      'lengths': 0.5,
      'source': 'map',
      'order': 2,
    },
    {
      'runnerId': r2,
      'number': 2,
      'horse': 'Amber Rail',
      'barrier': 2,
      'lengths': null,
      'source': null,
      'order': null,
    },
  ],
};

List<Map<String, Object?>> meetingsJson() => [
  {
    'id': 'mmmmmmmm-0000-0000-0000-000000000001',
    'venue': 'Flemington',
    'state': 'VIC',
    'date': '2026-12-30',
    'category': 'T',
    'trackCondition': 'Good 4',
    'weather': 'Fine',
    'firstStart': iso(DateTime.now()),
    'races': [
      {
        'id': otherRaceId,
        'number': 1,
        'name': 'Opener',
        'start': iso(DateTime.now().subtract(const Duration(hours: 1))),
        'status': 'final',
        'distance': 1000,
        'class': 'Maiden',
        'selections': 0,
        'winner': {'number': 5, 'horse': 'Early Bird'},
      },
      {
        'id': raceId,
        'number': 4,
        'name': 'Night Meet Handicap',
        'start': iso(DateTime.now().add(const Duration(minutes: 42))),
        'status': 'open',
        'distance': 1200,
        'class': 'BM78',
        'selections': 1,
        'winner': null,
      },
    ],
  },
];

Map<String, Object?> alertsJson() => {
  'unread': 1,
  'alerts': [
    {
      'id': 9,
      'kind': 'firming',
      'raceId': raceId,
      'runnerId': r1,
      'title': 'Turf Signal is firming',
      'body': 'Flemington R4: \$4.20 to \$3.40',
      'createdAt': iso(DateTime.now().subtract(const Duration(minutes: 3))),
      'read': false,
      'url': '/races/$raceId',
    },
  ],
  'next': null,
};

/// A scripted backend: answers by method and path, records every request.
class FakeServer {
  FakeServer({this.signedIn = true, this.admin = false, this.premium = true});
  bool signedIn;
  bool admin;

  /// Without a subscription the server sends teasers; flip it to play a
  /// webhook having landed.
  bool premium;
  final requests = <http.Request>[];
  final routes = <String, Object? Function(http.Request)>{};

  MockClient get client => MockClient((req) async {
    requests.add(req);
    final key = '${req.method} ${req.url.path}';
    if (key == 'GET /api/v1/me' && !signedIn) {
      return http.Response('{"detail":"Please sign in"}', 401);
    }
    final handler = routes[key] ?? _defaults[key];
    if (handler == null) {
      return http.Response('{"detail":"no route $key"}', 404);
    }
    final body = handler(req);
    if (body is http.Response) return body;
    return http.Response(
      body == null ? '' : jsonEncode(body),
      body == null ? 204 : 200,
      headers: {'content-type': 'application/json'},
    );
  });

  late final Map<String, Object? Function(http.Request)> _defaults = {
    'GET /api/v1/me': (_) => profileJson(admin: admin, premium: premium),
    'GET /api/v1/billing': (_) => billingJson(premium: premium),
    'GET /api/v1/auth/csrf': (_) => null,
    'GET /api/v1/meetings': (_) => meetingsJson(),
    'GET /api/v1/races/$raceId': (_) => premium ? cardJson() : teaserCardJson(),
    'GET /api/v1/races/$raceId/speedmap': (_) => speedMapJson(),
    'GET /api/v1/alerts': (_) => alertsJson(),
    'GET /api/v1/blackbook': (_) => <Object>[],
    'GET /api/v1/selections': (_) => selectionDayJson(premium: premium),
    'GET /api/v1/results': (_) => <Object>[],
  };

  int count(String method, String path) =>
      requests.where((r) => r.method == method && r.url.path == path).length;
}

/// A live source the test drives by hand.
class FakeLive implements LiveSource {
  final urls = <String>[];
  final _frames = StreamController<LiveFrame>.broadcast();
  final _state = StreamController<bool>.broadcast();
  int closed = 0;

  LiveSource open(String url) {
    urls.add(url);
    return this;
  }

  void emit(String event, Map<String, Object?> data) =>
      _frames.add(LiveFrame(event, jsonEncode(data)));

  void up() => _state.add(true);

  @override
  Stream<LiveFrame> get frames => _frames.stream;
  @override
  Stream<bool> get connected => _state.stream;
  @override
  void close() => closed++;
}
