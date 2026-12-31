package au.arion.feed;

import au.arion.feed.Feed.Dividend;
import au.arion.feed.Feed.Entrant;
import au.arion.feed.Feed.Event;
import au.arion.feed.Feed.Flucs;
import au.arion.feed.Feed.Meeting;
import au.arion.feed.Feed.Placing;
import au.arion.feed.Feed.PriceChange;
import au.arion.feed.Feed.RaceRef;
import au.arion.feed.Feed.Record;
import au.arion.feed.Feed.Status;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/** Pure mapping from Ladbrokes Affiliates API JSON. Lenient on optional fields, strict on ids. */
public final class LadbrokesMapper {
    private LadbrokesMapper() {}

    public static List<Meeting> meetings(JsonNode root) {
        var list = new ArrayList<Meeting>();
        for (var m : root.path("data").path("meetings")) {
            var races = new ArrayList<RaceRef>();
            for (var r : m.path("races")) {
                races.add(
                        new RaceRef(
                                uuid(r, "id"),
                                r.path("race_number").asInt(),
                                text(r, "name"),
                                Instant.parse(r.path("start_time").asString()),
                                r.path("distance").asInt(),
                                status(text(r, "status")),
                                text(r, "track_condition")));
            }
            list.add(
                    new Meeting(
                            uuid(m, "meeting"),
                            text(m, "name"),
                            LocalDate.parse(m.path("date").asString().substring(0, 10)),
                            text(m, "state"),
                            text(m, "country"),
                            text(m, "category"),
                            text(m, "track_condition"),
                            text(m, "weather"),
                            List.copyOf(races)));
        }
        return List.copyOf(list);
    }

    public static Event event(JsonNode root) {
        var d = root.path("data");
        var race = d.path("race");
        var entrants = new ArrayList<Entrant>();
        for (var r : d.path("runners")) {
            // Only the primary win market describes the field; derivative markets repeat runners.
            if (r.has("primary_market") && !r.path("primary_market").asBoolean()) continue;
            entrants.add(entrant(r));
        }
        var results = new ArrayList<Placing>();
        for (var r : d.path("results")) {
            results.add(
                    new Placing(
                            uuid(r, "entrant_id"),
                            r.path("position").asInt(),
                            decimal(r, "margin_length")));
        }
        var dividends = new ArrayList<Dividend>();
        for (var v : d.path("dividends")) {
            var parts = new ArrayList<String>();
            for (var p : v.path("positions")) parts.add(p.path("runner_number").asString());
            String positions = String.join("-", parts);
            BigDecimal amount = decimal(v, "dividend");
            if (amount == null || positions.isEmpty()) continue;
            dividends.add(
                    new Dividend(text(v, "product_name"), text(v, "tote"), positions, amount));
        }
        Integer prize = null;
        var prizes = race.path("prize_monies").path("total_value");
        if (prizes.isNumber()) prize = prizes.asInt();
        return new Event(
                uuid(race, "event_id"),
                uuid(race, "meeting_id"),
                text(race, "meeting_name"),
                race.path("race_number").asInt(),
                text(race, "description"),
                status(text(race, "status")),
                epoch(race, "advertised_start"),
                epoch(race, "actual_start"),
                race.path("distance").asInt(),
                text(race, "track_condition"),
                text(race, "rail_position"),
                prize,
                race.path("positions_paid").isNumber() ? race.path("positions_paid").asInt() : null,
                race.path("protest").asBoolean() ? text(race, "protest_reason") : null,
                List.copyOf(entrants),
                List.copyOf(results),
                List.copyOf(dividends));
    }

    static Entrant entrant(JsonNode r) {
        boolean scratched = r.path("is_scratched").asBoolean();
        var odds = r.path("odds");
        var weight = r.path("weight");
        var speed = r.path("speedmap");
        var fl = r.path("flucs_with_timestamp");
        String label = text(speed, "label");
        BigDecimal settle = decimal(speed, "settling_lengths");
        // The feed marks unusable maps with an "invalid" label and a placeholder distance.
        if (label != null && label.toLowerCase(Locale.ROOT).contains("invalid")) {
            label = null;
            settle = null;
        }
        // A rider not yet booked comes as a placeholder name; it is no jockey, and its record is no
        // form.
        String jockey = person(r, "jockey");
        return new Entrant(
                uuid(r, "entrant_id"),
                text(r, "name"),
                r.path("runner_number").asInt(),
                positive(r, "barrier"),
                scratched,
                scratched ? epoch(r, "scratch_time") : null,
                scratched ? null : price(odds, "fixed_win"),
                scratched ? null : price(odds, "fixed_place"),
                jockey,
                person(r, "trainer_name"),
                text(r, "trainer_location"),
                decimal(weight, "total") != null
                        ? decimal(weight, "total")
                        : decimal(weight, "allocated"),
                decimal(r, "allowance_weight"),
                text(r, "gear"),
                text(r, "last_twenty_starts"),
                settle,
                label,
                new Flucs(
                        price(fl.path("open"), "fluc"),
                        price(fl.path("high"), "fluc"),
                        price(fl.path("low"), "fluc"),
                        price(fl.path("nine_am"), "fluc"),
                        changes(fl)),
                jockey == null
                        ? null
                        : record(r.path("jockey_past_performances").path("last_50_starts")),
                jockey == null ? null : record(r.path("past_performances").path("jockey")));
    }

    static Record record(JsonNode n) {
        if (!n.isObject()) return null;
        int starts = n.path("number_of_starts").asInt();
        if (starts <= 0) return null;
        return new Record(
                starts,
                n.path("number_of_wins").asInt(),
                n.path("number_of_wins").asInt()
                        + n.path("number_of_seconds").asInt()
                        + n.path("number_of_thirds").asInt());
    }

    public static Status status(String raw) {
        if (raw == null) return Status.OPEN;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "final", "resulted", "paying", "paid" -> Status.FINAL;
            case "interim" -> Status.INTERIM;
            case "abandoned" -> Status.ABANDONED;
            case "closed", "live", "suspended" -> Status.CLOSED;
            default -> Status.OPEN;
        };
    }

    // Field helpers ---------------------------------------------------------------------------

    private static final Pattern PLACEHOLDER =
            Pattern.compile(
                    "(?i)unknown|tba|tbc|n/?a|-+|no (rider|jockey)|to be (advised|confirmed)");

    /** A jockey or trainer name, or null when the feed has only a placeholder. */
    static String person(JsonNode n, String field) {
        String s = text(n, field);
        return s == null || PLACEHOLDER.matcher(s).matches() ? null : s;
    }

    static String text(JsonNode n, String field) {
        var v = n.path(field);
        if (v.isMissingNode() || v.isNull()) return null;
        String s = v.asString().trim();
        return s.isEmpty() ? null : s;
    }

    static UUID uuid(JsonNode n, String field) {
        String s = text(n, field);
        if (s == null) throw new FeedException("missing " + field);
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            throw new FeedException("invalid " + field);
        }
    }

    static BigDecimal decimal(JsonNode n, String field) {
        var v = n.path(field);
        if (v.isNumber()) return v.decimalValue();
        String s = text(n, field);
        if (s == null) return null;
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** A decimal price, or null when absent or not a valid price (the feed sends 0 for none). */
    static BigDecimal price(JsonNode n, String field) {
        var v = decimal(n, field);
        return v == null || v.compareTo(BigDecimal.ONE) <= 0 ? null : v;
    }

    static Integer positive(JsonNode n, String field) {
        var v = n.path(field);
        return v.isNumber() && v.asInt() > 0 ? v.asInt() : null;
    }

    /**
     * The open and the last six win-price changes with their reported times, oldest first, one per
     * time. Placeholders (no price, or the year-1 time the feed sends for "none") are dropped.
     */
    static List<PriceChange> changes(JsonNode flucs) {
        var byTime = new TreeMap<Instant, BigDecimal>();
        var points = new ArrayList<JsonNode>();
        points.add(flucs.path("open"));
        flucs.path("last_six").forEach(points::add);
        for (var p : points) {
            var at = timestamp(p, "timestamp");
            var win = price(p, "fluc");
            if (at != null && win != null) byTime.put(at, win);
        }
        return byTime.entrySet().stream()
                .map(e -> new PriceChange(e.getKey(), e.getValue()))
                .toList();
    }

    /** An ISO time, or null when absent, unparsable or before 2000 (the feed's "no time"). */
    static Instant timestamp(JsonNode n, String field) {
        var v = text(n, field);
        if (v == null) return null;
        try {
            var t = Instant.parse(v);
            return t.isBefore(Instant.parse("2000-01-01T00:00:00Z")) ? null : t;
        } catch (java.time.format.DateTimeParseException e) {
            return null;
        }
    }

    static Instant epoch(JsonNode n, String field) {
        var v = n.path(field);
        return v.isNumber() && v.asLong() > 0 ? Instant.ofEpochSecond(v.asLong()) : null;
    }
}
