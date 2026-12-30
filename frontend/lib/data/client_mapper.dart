import '../domain/client.dart';
import '../domain/racing.dart';
import 'json.dart';

/// JSON from the account, blackbook, alerts and admin APIs to domain models.
abstract final class ClientMapper {
  static Profile profile(J j) => Profile(
    id: j.integer('id'),
    email: j.str('email'),
    displayName: j.str('displayName'),
    isAdmin: switch (j.str('role')) {
      'ADMIN' => true,
      'USER' => false,
      _ => throw FormatException('${j.path}.role: unknown role'),
    },
    notifySelections: j.flag('notifySelections'),
    premium: j.flag('premium'),
  );

  static Membership membership(J j) => Membership(
    enabled: j.flag('enabled'),
    premium: j.flag('premium'),
    status: j.str('status'),
    renewsAt: j.timeOr('renewsAt'),
    cancelAtPeriodEnd: j.flag('cancelAtPeriodEnd'),
    plan: j.objOr('plan')?.let(plan),
  );

  static Plan plan(J j) => Plan(
    amount: j.integer('amount'),
    currency: j.str('currency'),
    interval: j.str('interval'),
  );

  /// A page on Stripe to send the client to; only https (or a local test
  /// server) is accepted, so a bad answer cannot navigate anywhere odd.
  static Uri redirect(J j) {
    final url = Uri.tryParse(j.str('url'));
    final local = url?.host == '127.0.0.1' || url?.host == 'localhost';
    if (url == null ||
        !url.hasAuthority ||
        !(url.scheme == 'https' || (url.scheme == 'http' && local))) {
      throw FormatException('${j.path}.url: not an https address');
    }
    return url;
  }

  static AlertPrefs alertPrefs(J j) => AlertPrefs(
    entry: j.flag('entry'),
    scratch: j.flag('scratch'),
    firming: j.flag('firming'),
    jump: j.flag('jump'),
    result: j.flag('result'),
  );

  static NextRun nextRun(J j) => NextRun(
    raceId: j.str('raceId'),
    venue: j.str('venue'),
    raceNumber: j.integer('raceNumber'),
    start: j.time('start'),
    number: j.integer('number'),
    horse: j.str('horse'),
  );

  static BlackbookEntry blackbookEntry(J j) => BlackbookEntry(
    id: j.integer('id'),
    type: j.pick('type', SubjectType.values, (t) => t.name),
    subjectId: j.integer('subjectId'),
    name: j.str('name'),
    note: j.strOr('note'),
    alerts: alertPrefs(j.obj('alerts')),
    next: j.objOr('next')?.let(nextRun),
  );

  static SearchHit searchHit(J j) {
    final sire = j.strOr('sire'), dam = j.strOr('dam');
    final breeding = sire != null && dam != null ? '$sire – $dam' : null;
    return SearchHit(
      id: j.integer('id'),
      name: j.str('name'),
      followed: j.flag('followed'),
      detail: breeding ?? j.strOr('location'),
    );
  }

  static AlertItem alertItem(J j) => AlertItem(
    id: j.integer('id'),
    kind: j.str('kind'),
    title: j.str('title'),
    body: j.str('body'),
    createdAt: j.time('createdAt'),
    read: j.flagOr('read') ?? false,
    raceId: j.strOr('raceId'),
  );

  static AlertPage alertPage(J j) => AlertPage(
    unread: j.integer('unread'),
    alerts: j.list('alerts', alertItem),
    next: j.intOr('next'),
  );

  static FeedHealth feedHealth(J j) => FeedHealth(
    source: j.str('source'),
    calls: j.integer('calls'),
    failures: j.integer('failures'),
    p50: j.intOr('p50'),
    p95: j.intOr('p95'),
    lastOk: j.timeOr('lastOk'),
  );

  static JobHealth jobHealth(J j) => JobHealth(
    job: j.str('job'),
    key: j.str('key'),
    status: j.str('status'),
    detail: j.strOr('detail'),
    updatedAt: j.time('updatedAt'),
  );

  static ModelHealth modelHealth(J j) => ModelHealth(
    version: j.str('version'),
    status: j.str('status'),
    races: j.intOr('races'),
    trainedAt: j.timeOr('trainedAt'),
  );

  static Health health(J j) {
    final races = j.obj('races'),
        events = j.obj('events'),
        sel = j.obj('selections'),
        push = j.obj('push');
    return Health(
      ok: j.str('status') == 'ok',
      checkedAt: j.time('checkedAt'),
      feed: j.list('feed', feedHealth),
      stalledRaces: races.integer('stalled'),
      upcoming24h: races.integer('upcoming24h'),
      nextRace: races.timeOr('next'),
      jobs: j.list('jobs', jobHealth),
      eventLag: events.integer('lag'),
      selections24h: sel.integer('last24h'),
      lastSelection: sel.timeOr('last'),
      models: j.list('models', modelHealth),
      liveSubscribers: j.obj('live').integer('subscribers'),
      pushEnabled: push.flag('enabled'),
      pushSubscriptions: push.integer('subscriptions'),
      pushBacklog: push.integer('backlog'),
      clients: j.integer('clients'),
    );
  }
}
