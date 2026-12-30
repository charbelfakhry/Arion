package au.arion.feed;

import static au.arion.feed.LadbrokesMapper.decimal;
import static au.arion.feed.LadbrokesMapper.text;

import au.arion.feed.Feed.FormRace;
import au.arion.feed.Feed.FormRunner;
import au.arion.feed.Feed.PastRun;
import au.arion.feed.Feed.Stat;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads the race object out of a form-guide page. The page is a Next.js app that streams its data
 * as {@code self.__next_f.push([1,"..."])} chunks; the race JSON may span several chunks.
 */
public final class FormGuideMapper {
    private FormGuideMapper() {}

    private static final Pattern CHUNK =
            Pattern.compile("self\\.__next_f\\.push\\((\\[.*?\\])\\)</script>", Pattern.DOTALL);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final Pattern RACE_TIME = Pattern.compile("^(?:(\\d+):)?(\\d+(?:\\.\\d+)?)$");

    public static FormRace page(String html, ObjectMapper mapper) {
        var flight = new StringBuilder();
        var m = CHUNK.matcher(html);
        while (m.find()) {
            try {
                var chunk = mapper.readTree(m.group(1));
                if (chunk.path(0).asInt(-1) == 1 && chunk.path(1).isString()) {
                    flight.append(chunk.path(1).asString());
                }
            } catch (RuntimeException ignored) {
                // Non-JSON chunks carry markup, not data.
            }
        }
        String json = balancedObjectAfter(flight, "\"race\":");
        if (json == null) throw new FeedException("form guide has no race data");
        return race(mapper.readTree(json));
    }

    /** The JSON object that follows the first occurrence of {@code marker}, or null. */
    static String balancedObjectAfter(CharSequence s, String marker) {
        int at = s.toString().indexOf(marker);
        if (at < 0) return null;
        int start = s.toString().indexOf('{', at + marker.length());
        if (start < 0) return null;
        int depth = 0;
        boolean inString = false, escaped = false;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inString) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') inString = false;
            } else if (c == '"') inString = true;
            else if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return s.subSequence(start, i + 1).toString();
        }
        return null;
    }

    public static FormRace race(JsonNode race) {
        var runners = new ArrayList<FormRunner>();
        for (var r : race.path("Runners")) {
            if (!r.path("SaddleNumber").isNumber()) continue;
            var runs = new ArrayList<PastRun>();
            for (var p : r.path("PreviousForm")) {
                var run = pastRun(p);
                if (run != null) runs.add(run);
            }
            var stats = new ArrayList<Stat>();
            for (var s : r.path("Statistics")) {
                String type = text(s, "Type");
                int starts = s.path("Total").asInt();
                if (type == null || starts <= 0) continue;
                stats.add(
                        new Stat(
                                type,
                                starts,
                                s.path("Firsts").asInt(),
                                s.path("Seconds").asInt(),
                                s.path("Thirds").asInt()));
            }
            var speed = r.path("SpeedMap").path("Speed");
            runners.add(
                    new FormRunner(
                            text(r, "HorseID"),
                            text(r, "Name"),
                            r.path("SaddleNumber").asInt(),
                            text(r, "Country"),
                            text(r, "Sex"),
                            date(text(r, "FoalingDate")),
                            text(r, "Sire"),
                            text(r, "Dam"),
                            speed.isNumber() ? speed.asInt() : null,
                            positive(r.path("Rating")),
                            positive(r.path("HandicapRating")),
                            List.copyOf(runs),
                            List.copyOf(stats)));
        }
        var classes = race.path("Classes");
        String raceClass =
                classes.isArray() && !classes.isEmpty() ? classes.get(0).asString() : null;
        return new FormRace(raceClass, List.copyOf(runners));
    }

    static PastRun pastRun(JsonNode p) {
        LocalDate day = date(text(p, "Date"));
        String track = text(p, "Track");
        int distance = p.path("Distance").asInt();
        if (day == null || track == null || distance < 300) return null;
        int finish = p.path("Finish").asInt();
        BigDecimal sectional = seconds(text(p, "SectionalTime"));
        Integer barrier = p.path("Barrier").asInt() > 0 ? p.path("Barrier").asInt() : null;
        BigDecimal weight = decimal(p, "WeightCarried");
        return new PastRun(
                day,
                track,
                p.path("RaceNumber").asInt(),
                distance,
                text(p, "RaceClass"),
                text(p, "TrackCondition"),
                finish > 0 ? finish : null,
                p.path("NumberOfRunners").asInt() > 0 ? p.path("NumberOfRunners").asInt() : null,
                decimal(p, "Margin"),
                seconds(text(p, "TimeRan")),
                seconds(text(p, "RaceTime")),
                sectional != null && sectional.signum() > 0 ? sectional : null,
                text(p, "InRun"),
                decimal(p, "StartingPrice"),
                weight != null && weight.signum() > 0 ? weight : null,
                barrier,
                text(p, "Jockey"),
                p.path("IsTrial").asBoolean() || isTrialClass(text(p, "RaceClass")));
    }

    static boolean isTrialClass(String raceClass) {
        return raceClass != null && raceClass.toLowerCase().contains("tria");
    }

    /** "1:35.79" or "36.06" to seconds; null when absent or zero. */
    static BigDecimal seconds(String raw) {
        if (raw == null) return null;
        var m = RACE_TIME.matcher(raw.trim());
        if (!m.matches()) return null;
        var secs = new BigDecimal(m.group(2));
        if (m.group(1) != null)
            secs = secs.add(BigDecimal.valueOf(60L * Integer.parseInt(m.group(1))));
        return secs.signum() > 0 ? secs.setScale(2, RoundingMode.HALF_UP) : null;
    }

    static LocalDate date(String raw) {
        if (raw == null) return null;
        try {
            return LocalDate.parse(raw, DAY);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static Integer positive(JsonNode n) {
        if (n.isNumber()) return n.asInt() > 0 ? n.asInt() : null;
        try {
            int v = Integer.parseInt(n.asString().trim());
            return v > 0 ? v : null;
        } catch (RuntimeException e) {
            return null;
        }
    }
}
