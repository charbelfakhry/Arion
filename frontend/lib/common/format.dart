/// Display formatting, pure and locale-fixed (Australian English). Missing
/// values render as an em dash.
library;

const missing = '—';

String price(double? p) => p == null ? missing : '\$${p.toStringAsFixed(2)}';

String percent(double? p, {int digits = 0}) =>
    p == null ? missing : '${(p * 100).toStringAsFixed(digits)}%';

/// A signed percentage, e.g. "+6.1%".
String signedPercent(double? p, {int digits = 1}) {
  if (p == null) return missing;
  final s = (p * 100).toStringAsFixed(digits);
  return p > 0 ? '+$s%' : '$s%';
}

String units(double? u) {
  if (u == null) return missing;
  final s = u.toStringAsFixed(2);
  return u > 0 ? '+${s}u' : '${s}u';
}

String metres(int m) => '${m}m';

String weight(double? kg) {
  if (kg == null) return missing;
  return kg == kg.roundToDouble() ? '${kg.toInt()}kg' : '${kg}kg';
}

String lengths(double? l) {
  if (l == null) return missing;
  if (l == 0) return 'Leads';
  final s = l == l.roundToDouble() ? l.toInt().toString() : l.toString();
  return '$s L';
}

String _two(int n) => n.toString().padLeft(2, '0');

/// "2:35 pm" in the device's time zone.
String clock(DateTime t) {
  final l = t.toLocal();
  final h = l.hour % 12 == 0 ? 12 : l.hour % 12;
  return '$h:${_two(l.minute)} ${l.hour < 12 ? 'am' : 'pm'}';
}

/// How long past the start a race still shows a running count; after that
/// it is awaiting its status ("Due").
const overdueShown = Duration(minutes: 15);

/// Time to the jump: "1h 12m", "23m", "4:07", "-0:42" once overdue, and
/// "Due" when well past the start with no status change yet.
String countdown(DateTime start, DateTime now) {
  final d = start.difference(now);
  if (-d > overdueShown) return 'Due';
  if (d.isNegative) {
    final s = -d.inSeconds;
    return '-${s ~/ 60}:${_two(s % 60)}';
  }
  if (d.inHours >= 1) return '${d.inHours}h ${_two(d.inMinutes % 60)}m';
  if (d.inMinutes >= 5) return '${d.inMinutes}m';
  return '${d.inMinutes}:${_two(d.inSeconds % 60)}';
}

/// How urgent a jump is, for colouring countdowns.
enum Urgency { later, soon, imminent, overdue }

Urgency urgency(DateTime start, DateTime now) {
  final d = start.difference(now);
  if (d.isNegative) return Urgency.overdue;
  if (d.inMinutes < 5) return Urgency.imminent;
  if (d.inMinutes < 30) return Urgency.soon;
  return Urgency.later;
}

String ago(DateTime t, DateTime now) {
  final d = now.difference(t);
  if (d.inSeconds < 60) return 'just now';
  if (d.inMinutes < 60) return '${d.inMinutes}m ago';
  if (d.inHours < 24) return '${d.inHours}h ago';
  return '${d.inDays}d ago';
}

const _days = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];

/// "Today", "Tomorrow", "Yesterday" or "Tue 30 Dec".
String dayLabel(DateTime day, DateTime today) {
  final a = DateTime(day.year, day.month, day.day);
  final b = DateTime(today.year, today.month, today.day);
  switch (a.difference(b).inDays) {
    case 0:
      return 'Today';
    case 1:
      return 'Tomorrow';
    case -1:
      return 'Yesterday';
  }
  return '${_days[a.weekday - 1]} ${a.day} ${_months[a.month - 1]}';
}

String ordinal(int n) {
  final teen = n % 100 >= 11 && n % 100 <= 13;
  final suffix = teen
      ? 'th'
      : switch (n % 10) {
          1 => 'st',
          2 => 'nd',
          3 => 'rd',
          _ => 'th',
        };
  return '$n$suffix';
}

String money(int? dollars) {
  if (dollars == null) return missing;
  final s = dollars.toString();
  final b = StringBuffer('\$');
  for (var i = 0; i < s.length; i++) {
    if (i > 0 && (s.length - i) % 3 == 0) b.write(',');
    b.write(s[i]);
  }
  return b.toString();
}

const _months = [
  'Jan',
  'Feb',
  'Mar',
  'Apr',
  'May',
  'Jun',
  'Jul',
  'Aug',
  'Sep',
  'Oct',
  'Nov',
  'Dec',
];

/// A calendar date in local time, e.g. "30 Jan 2027".
String date(DateTime? t) {
  if (t == null) return missing;
  final l = t.toLocal();
  return '${l.day} ${_months[l.month - 1]} ${l.year}';
}
