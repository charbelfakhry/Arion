/// Client domain models: profile, blackbook, alerts, health and push. No JSON
/// here; `data/client_mapper.dart` builds them from the API.
library;

import 'racing.dart';

class Profile {
  const Profile({
    required this.id,
    required this.email,
    required this.displayName,
    required this.isAdmin,
    required this.notifySelections,
    this.premium = true,
  });
  final int id;
  final String email;
  final String displayName;
  final bool isAdmin;
  final bool notifySelections;

  /// Sees selections and their analysis: has a subscription, is an admin,
  /// or Arion takes no payments.
  final bool premium;

  String get initials {
    final parts = displayName.trim().split(RegExp(r'\s+'));
    final letters = parts.where((p) => p.isNotEmpty).take(2).map((p) => p[0]);
    final s = letters.join().toUpperCase();
    return s.isEmpty ? '?' : s;
  }
}

/// The subscription on offer, e.g. A\$19.99 a month.
class Plan {
  const Plan({
    required this.amount,
    required this.currency,
    required this.interval,
  });

  /// In the currency's minor unit (cents).
  final int amount;
  final String currency;
  final String interval;

  String get label {
    final symbol = switch (currency.toLowerCase()) {
      'aud' => r'A$',
      'usd' => r'US$',
      'nzd' => r'NZ$',
      'gbp' => '£',
      'eur' => '€',
      final other => '${other.toUpperCase()} ',
    };
    return '$symbol${(amount / 100).toStringAsFixed(2)} a $interval';
  }
}

/// The client's membership, as Arion knows it from Stripe.
class Membership {
  const Membership({
    required this.enabled,
    required this.premium,
    required this.status,
    this.renewsAt,
    this.cancelAtPeriodEnd = false,
    this.plan,
  });

  /// Arion takes payments; when false everything is open to everyone.
  final bool enabled;
  final bool premium;

  /// Stripe's subscription status, or `none` before the first payment.
  final String status;
  final DateTime? renewsAt;
  final bool cancelAtPeriodEnd;
  final Plan? plan;

  bool get canUpgrade => enabled && !premium;

  /// Has a Stripe customer to manage (card, invoices, cancelling).
  bool get canManage => enabled && status != 'none';

  bool get paymentDue => status == 'past_due' || status == 'unpaid';

  String get statusLabel => switch (status) {
    'active' => cancelAtPeriodEnd ? 'Ends at the period end' : 'Active',
    'trialing' => 'Trial',
    'past_due' => 'Payment due',
    'unpaid' => 'Unpaid',
    'canceled' => 'Cancelled',
    'paused' => 'Paused',
    'incomplete' || 'incomplete_expired' => 'Payment not completed',
    _ => 'Free',
  };
}

/// Which events about a followed subject raise an alert.
class AlertPrefs {
  const AlertPrefs({
    this.entry = true,
    this.scratch = true,
    this.firming = true,
    this.jump = false,
    this.result = true,
  });
  final bool entry;
  final bool scratch;
  final bool firming;
  final bool jump;
  final bool result;

  static const labels = {
    'entry': 'Accepted for a race',
    'scratch': 'Scratched',
    'firming': 'Firming in the market',
    'jump': 'About to jump',
    'result': 'Result',
  };

  bool operator [](String key) => switch (key) {
    'entry' => entry,
    'scratch' => scratch,
    'firming' => firming,
    'jump' => jump,
    'result' => result,
    _ => throw ArgumentError.value(key),
  };

  AlertPrefs withValue(String key, bool on) => AlertPrefs(
    entry: key == 'entry' ? on : entry,
    scratch: key == 'scratch' ? on : scratch,
    firming: key == 'firming' ? on : firming,
    jump: key == 'jump' ? on : jump,
    result: key == 'result' ? on : result,
  );
}

class NextRun {
  const NextRun({
    required this.raceId,
    required this.venue,
    required this.raceNumber,
    required this.start,
    required this.number,
    required this.horse,
  });
  final String raceId;
  final String venue;
  final int raceNumber;
  final DateTime start;
  final int number;
  final String horse;
}

class BlackbookEntry {
  const BlackbookEntry({
    required this.id,
    required this.type,
    required this.subjectId,
    required this.name,
    required this.alerts,
    this.note,
    this.next,
  });
  final int id;
  final SubjectType type;
  final int subjectId;
  final String name;
  final String? note;
  final AlertPrefs alerts;
  final NextRun? next;
}

class SearchHit {
  const SearchHit({
    required this.id,
    required this.name,
    required this.followed,
    this.detail,
  });
  final int id;
  final String name;
  final bool followed;

  /// A short qualifier: a horse's breeding or a trainer's location.
  final String? detail;
}

class AlertItem {
  const AlertItem({
    required this.id,
    required this.kind,
    required this.title,
    required this.body,
    required this.createdAt,
    required this.read,
    this.raceId,
  });
  final int id;
  final String kind;
  final String title;
  final String body;
  final DateTime createdAt;
  final bool read;
  final String? raceId;

  AlertItem markedRead() => AlertItem(
    id: id,
    kind: kind,
    title: title,
    body: body,
    createdAt: createdAt,
    read: true,
    raceId: raceId,
  );
}

class AlertPage {
  const AlertPage({required this.unread, required this.alerts, this.next});
  final int unread;
  final List<AlertItem> alerts;

  /// Pass as `before` for the next (older) page; null on the last page.
  final int? next;
}

class FeedHealth {
  const FeedHealth({
    required this.source,
    required this.calls,
    required this.failures,
    this.p50,
    this.p95,
    this.lastOk,
  });
  final String source;
  final int calls;
  final int failures;
  final int? p50;
  final int? p95;
  final DateTime? lastOk;

  double get failureRate => calls == 0 ? 0 : failures / calls;
}

class JobHealth {
  const JobHealth({
    required this.job,
    required this.key,
    required this.status,
    required this.updatedAt,
    this.detail,
  });
  final String job;
  final String key;
  final String status;
  final String? detail;
  final DateTime updatedAt;
}

class ModelHealth {
  const ModelHealth({
    required this.version,
    required this.status,
    this.races,
    this.trainedAt,
  });
  final String version;
  final String status;
  final int? races;
  final DateTime? trainedAt;
}

class Health {
  const Health({
    required this.ok,
    required this.checkedAt,
    required this.feed,
    required this.stalledRaces,
    required this.upcoming24h,
    required this.jobs,
    required this.eventLag,
    required this.selections24h,
    required this.models,
    required this.liveSubscribers,
    required this.pushEnabled,
    required this.pushSubscriptions,
    required this.pushBacklog,
    required this.clients,
    this.nextRace,
    this.lastSelection,
  });
  final bool ok;
  final DateTime checkedAt;
  final List<FeedHealth> feed;
  final int stalledRaces;
  final int upcoming24h;
  final DateTime? nextRace;
  final List<JobHealth> jobs;
  final int eventLag;
  final int selections24h;
  final DateTime? lastSelection;
  final List<ModelHealth> models;
  final int liveSubscribers;
  final bool pushEnabled;
  final int pushSubscriptions;
  final int pushBacklog;
  final int clients;
}

/// Whether this browser receives push notifications.
enum PushState {
  /// The browser cannot do web push (or this is not a browser).
  unsupported,

  /// The client turned notifications off for this site.
  blocked,
  off,
  on,
}
