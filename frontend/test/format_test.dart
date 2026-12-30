import 'package:arion/common/format.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  final now = DateTime(2026, 12, 30, 12);

  test('countdown', () {
    expect(
      countdown(now.add(const Duration(hours: 1, minutes: 5)), now),
      '1h 05m',
    );
    expect(
      countdown(now.add(const Duration(minutes: 23, seconds: 40)), now),
      '23m',
    );
    expect(
      countdown(now.add(const Duration(minutes: 4, seconds: 7)), now),
      '4:07',
    );
    expect(countdown(now.subtract(const Duration(seconds: 42)), now), '-0:42');
    expect(countdown(now.subtract(const Duration(hours: 7)), now), 'Due');
  });

  test('urgency', () {
    expect(urgency(now.add(const Duration(hours: 1)), now), Urgency.later);
    expect(urgency(now.add(const Duration(minutes: 10)), now), Urgency.soon);
    expect(urgency(now.add(const Duration(minutes: 2)), now), Urgency.imminent);
    expect(
      urgency(now.subtract(const Duration(seconds: 1)), now),
      Urgency.overdue,
    );
  });

  test('numbers', () {
    expect(price(3.4), r'$3.40');
    expect(price(null), missing);
    expect(percent(0.316), '32%');
    expect(signedPercent(0.0612), '+6.1%');
    expect(signedPercent(-0.02), '-2.0%');
    expect(units(2.4), '+2.40u');
    expect(units(-1), '-1.00u');
    expect(weight(58.5), '58.5kg');
    expect(weight(57), '57kg');
    expect(lengths(0), 'Leads');
    expect(lengths(1.5), '1.5 L');
    expect(money(1250000), r'$1,250,000');
    expect(money(950), r'$950');
  });

  test('ordinals', () {
    expect([1, 2, 3, 4, 11, 12, 13, 21, 22, 101].map(ordinal).toList(), [
      '1st',
      '2nd',
      '3rd',
      '4th',
      '11th',
      '12th',
      '13th',
      '21st',
      '22nd',
      '101st',
    ]);
  });

  test('day labels', () {
    expect(dayLabel(now, now), 'Today');
    expect(dayLabel(now.add(const Duration(days: 1)), now), 'Tomorrow');
    expect(dayLabel(now.subtract(const Duration(days: 1)), now), 'Yesterday');
    expect(dayLabel(DateTime(2027, 1, 5), now), 'Tue 5 Jan');
  });

  test('clock', () {
    expect(clock(DateTime(2026, 12, 30, 0, 5)), '12:05 am');
    expect(clock(DateTime(2026, 12, 30, 14, 35)), '2:35 pm');
  });
}
