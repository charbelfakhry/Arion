package au.arion.alerts;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;

/**
 * Pure wording and identity of alerts. The dedupe key is what makes delivery idempotent: replaying
 * an event (after a restart, or a second result revision with the same placing) produces the same
 * key, and {@code alert (user_id, dedupe_key)} is unique.
 */
final class AlertText {
    private AlertText() {}

    static final ZoneId SYDNEY = ZoneId.of("Australia/Sydney");
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("h:mm a z", Locale.forLanguageTag("en-AU"))
                    .withZone(SYDNEY);

    /** A blackbook runner "firms" when its win price shortens to 85% or less of its opening. */
    static final BigDecimal FIRMING_RATIO = new BigDecimal("0.85");

    enum Trigger {
        ENTRY("entry", "on_entry"),
        SCRATCH("scratch", "on_scratch"),
        FIRMING("firming", "on_firming"),
        JUMP("jump", "on_jump"),
        RESULT("result", "on_result");

        final String kind;
        final String flag; // a blackbook_entry column: the only SQL identifiers built from code

        Trigger(String kind, String flag) {
            this.kind = kind;
            this.flag = flag;
        }
    }

    /** A follower of one runner, with what the alert needs to say. */
    record Follow(
            long userId,
            String subject,
            UUID raceId,
            UUID runnerId,
            int number,
            String horse,
            String jockey,
            String trainer,
            int raceNumber,
            String venue,
            Instant start,
            BigDecimal win,
            BigDecimal openWin) {}

    record Draft(
            long userId,
            String kind,
            UUID raceId,
            UUID runnerId,
            String title,
            String body,
            String dedupeKey) {}

    static Draft draft(Trigger t, Follow f, Integer position) {
        return new Draft(
                f.userId(),
                t.kind,
                f.raceId(),
                f.runnerId(),
                title(f),
                body(t, f, position),
                dedupe(t, f, position));
    }

    static String title(Follow f) {
        return switch (f.subject()) {
            case "jockey" -> f.jockey() + " (jockey)";
            case "trainer" -> f.trainer() + " (trainer)";
            default -> f.horse();
        };
    }

    static String body(Trigger t, Follow f, Integer position) {
        String race = race(f.venue(), f.raceNumber());
        String who = f.horse() + " (#" + f.number() + ")";
        return switch (t) {
            case ENTRY ->
                    who
                            + " is entered in "
                            + race
                            + ", starting "
                            + TIME.format(f.start())
                            + (f.subject().equals("horse") || f.jockey() == null
                                    ? "."
                                    : ", ridden by " + f.jockey() + ".");
            case SCRATCH -> who + " has been scratched from " + race + ".";
            case FIRMING ->
                    who
                            + " has firmed from "
                            + price(f.openWin())
                            + " to "
                            + price(f.win())
                            + " in "
                            + race
                            + ".";
            case JUMP ->
                    race
                            + " has jumped with "
                            + who
                            + (f.win() == null ? "." : " at " + price(f.win()) + ".");
            case RESULT ->
                    who
                            + (position == null
                                    ? " finished unplaced"
                                    : " finished " + ordinal(position))
                            + " in "
                            + race
                            + ".";
        };
    }

    static String dedupe(Trigger t, Follow f, Integer position) {
        return switch (t) {
            case ENTRY, SCRATCH, FIRMING -> t.kind + ":" + f.runnerId();
            case JUMP -> t.kind + ":" + f.raceId() + ":" + f.runnerId();
            case RESULT ->
                    t.kind
                            + ":"
                            + f.raceId()
                            + ":"
                            + f.runnerId()
                            + ":"
                            + (position == null ? "u" : position);
        };
    }

    /** True when {@code to} is a shortening to at most 85% of the opening price. */
    static boolean firmed(BigDecimal from, BigDecimal to, BigDecimal open) {
        if (to == null || open == null || open.signum() <= 0) return false;
        if (from != null && to.compareTo(from) >= 0) return false;
        return to.compareTo(open.multiply(FIRMING_RATIO)) <= 0;
    }

    static String selectionTitle(String venue, int raceNumber) {
        return "Arion selection: " + race(venue, raceNumber);
    }

    static String selectionBody(
            String kind, String horse, int number, BigDecimal price, String confidence) {
        String label =
                switch (kind) {
                    case "value" -> "Value pick";
                    case "each_way" -> "Each-way pick";
                    default -> "Top pick";
                };
        return label
                + ": "
                + horse
                + " (#"
                + number
                + ")"
                + (price == null ? "" : " at " + price(price))
                + ", "
                + confidence
                + " confidence.";
    }

    static String race(String venue, int raceNumber) {
        return venue + " R" + raceNumber;
    }

    static String price(BigDecimal p) {
        return p == null ? "SP" : "$" + p.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    static String ordinal(int n) {
        int mod100 = n % 100;
        String suffix =
                mod100 >= 11 && mod100 <= 13
                        ? "th"
                        : switch (n % 10) {
                            case 1 -> "st";
                            case 2 -> "nd";
                            case 3 -> "rd";
                            default -> "th";
                        };
        return n + suffix;
    }
}
