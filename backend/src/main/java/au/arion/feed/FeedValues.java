package au.arion.feed;

import au.arion.analysis.SpeedFigure;
import au.arion.feed.Feed.PastRun;
import au.arion.feed.Feed.Placing;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Pure rules that turn feed values into what the schema accepts: out-of-range figures become null
 * rather than failing a whole race, names are normalised, and batch rows are built. No I/O.
 */
final class FeedValues {

    private FeedValues() {}

    /** The placings in a canonical order, to tell whether a result revision changed anything. */
    static String signature(List<Placing> places) {
        return places.stream()
                .sorted(
                        Comparator.comparingInt(Placing::position)
                                .thenComparing(p -> p.entrant().toString()))
                .map(p -> p.entrant() + ":" + p.position())
                .reduce((a, b) -> a + "," + b)
                .orElse("");
    }

    static Object[] pastRunRow(long horse, PastRun r) {
        Double figure =
                SpeedFigure.of(
                        r.distance(),
                        d(r.timeRan()),
                        d(r.winnerTime()),
                        r.finish(),
                        d(r.margin()),
                        r.condition(),
                        d(r.weight()),
                        SpeedFigure.Calibration.DEFAULT);
        return new Object[] {
            horse,
            r.date(),
            r.track(),
            r.raceNo(),
            r.distance(),
            r.raceClass(),
            r.condition(),
            r.finish() == null || r.finish() < 0 ? null : r.finish(),
            r.starters() == null || r.starters() < 0 ? null : r.starters(),
            r.margin() == null || r.margin().signum() < 0 ? null : r.margin(),
            positive(r.timeRan()),
            positive(r.winnerTime()),
            r.sectional600(),
            r.inRun(),
            r.startingPrice(),
            between(r.weight(), 40, 80),
            r.barrier(),
            r.jockey(),
            r.trial(),
            figure
        };
    }

    /** The form can list the same start twice; the batch must not hit one key twice. */
    static List<Object[]> dedupe(List<Object[]> runs) {
        var seen = new LinkedHashMap<List<Object>, Object[]>();
        for (var r : runs) seen.put(List.of(r[0], r[1], r[2], r[3]), r);
        return new ArrayList<>(seen.values());
    }

    static String norm(String name) {
        if (name == null) return null;
        String n = name.strip().replaceAll("\\s+", " ");
        return n.isEmpty() ? null : n;
    }

    static String country(String c) {
        return c == null || !c.matches("[A-Z]{2,3}") ? "AUS" : c;
    }

    static boolean validDistance(int d) {
        return d >= 300 && d <= 7500;
    }

    static Integer between(Integer v, int lo, int hi) {
        return v == null || v < lo || v > hi ? null : v;
    }

    static BigDecimal between(BigDecimal v, int lo, int hi) {
        return v == null
                        || v.compareTo(BigDecimal.valueOf(lo)) < 0
                        || v.compareTo(BigDecimal.valueOf(hi)) > 0
                ? null
                : v;
    }

    static Integer smallint(Integer v) {
        return between(v, -32768, 32767);
    }

    static BigDecimal positive(BigDecimal v) {
        return v == null || v.signum() <= 0 ? null : v;
    }

    static BigDecimal price(BigDecimal v) {
        return v == null || v.compareTo(BigDecimal.ONE) <= 0 ? null : v;
    }

    static Double d(BigDecimal v) {
        return v == null ? null : v.doubleValue();
    }

    static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    static <T> List<Object[]> rows(Collection<T> items, Function<T, Object[]> row) {
        return items.stream().map(row).filter(Objects::nonNull).toList();
    }
}
