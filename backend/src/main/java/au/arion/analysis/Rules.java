package au.arion.analysis;

import au.arion.analysis.Inputs.Race;
import au.arion.analysis.Inputs.Record;
import au.arion.analysis.Inputs.Run;
import au.arion.analysis.Inputs.Runner;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Form rules. Each reads the field at the cutoff and either names one runner with a reason, or
 * explains why it makes no pick. Thresholds are fields of {@link Config} so they can be tuned from
 * settled results without touching the logic.
 */
public final class Rules {
    private Rules() {}

    public record Outcome(String rule, UUID runner, Double score, String reason) {
        static Outcome none(String rule, String reason) {
            return new Outcome(rule, null, null, reason);
        }
    }

    public record Config(
            int maxField,
            double edgeGapSeconds,
            double edgeWideGapSeconds,
            double edgeMaxPrice,
            double closeMaxPrice,
            double confirmedMaxPrice,
            double closeMarginLengths,
            int bestOfRuns,
            int closeTopN,
            double trackDistanceMaxPrice,
            int trackDistanceMinPoints,
            double pointsMaxPrice,
            int pointsMinTotal) {
        public static final Config DEFAULT =
                new Config(10, 0.95, 1.35, 16, 8, 16, 1.0, 9, 2, 6, 6, 16, 16);
    }

    public static final List<String> NAMES =
            List.of(
                    "speed_edge",
                    "speed_edge_wide",
                    "speed_close",
                    "speed_close_confirmed",
                    "speed_close_placed",
                    "speed_close_weight",
                    "track_distance",
                    "points");

    /** A runner paired with one of its runs (or none) for ranking. */
    record Row(Runner runner, Run run) {
        double figure() {
            return run == null || run.figure() == null ? Double.MAX_VALUE : run.figure();
        }

        String label() {
            return "#" + runner.number() + " " + runner.name();
        }
    }

    static final Comparator<Row> FASTEST =
            Comparator.comparingDouble(Row::figure).thenComparingInt(r -> r.runner().number());

    /** Field view shared by every rule. */
    static final class Field {
        final Race race;
        final List<Runner> active;
        final Classes.Band band;
        final List<Row> last;
        final List<Row> best;
        final Config cfg;

        Field(Race race, Config cfg) {
            this.race = race;
            this.cfg = cfg;
            this.active = race.active();
            this.band = Classes.band(race.distance());
            this.last = active.stream().map(r -> new Row(r, lastRun(r))).toList();
            this.best =
                    active.stream()
                            .map(r -> new Row(r, bestInBand(r, cfg.bestOfRuns(), band)))
                            .toList();
        }

        boolean inBand(Row row) {
            return row.run() != null
                    && row.run().figure() != null
                    && Classes.inBand(band, row.run().distance());
        }

        boolean close(Row row) {
            if (row.run() == null) return false;
            var m = row.run().margin();
            return row.run().won() || (m != null && m < cfg.closeMarginLengths());
        }

        /** Shared race filter: field size, class, and every runner has early-speed data. */
        String raceFilter() {
            if (active.size() > cfg.maxField()) {
                return active.size() + " starters > " + cfg.maxField();
            }
            String cls = Classes.excluded(race.raceClass(), race.name());
            if (cls != null) return "Excluded class (" + cls + ")";
            var unknown =
                    active.stream()
                            .filter(r -> r.earlySpeed() == null && r.settleLengths() == null)
                            .map(r -> "#" + r.number())
                            .toList();
            if (!unknown.isEmpty()) return "No early-speed data for " + String.join(", ", unknown);
            return null;
        }
    }

    static Run lastRun(Runner r) {
        return r.starts().stream().filter(x -> x.figure() != null).findFirst().orElse(null);
    }

    /** Best figure among the last {@code n} timed starts that fell in the race's band. */
    static Run bestInBand(Runner r, int n, Classes.Band band) {
        return r.starts().stream()
                .filter(x -> x.figure() != null)
                .limit(n)
                .filter(x -> Classes.inBand(band, x.distance()))
                .min(Comparator.comparingDouble(Run::figure))
                .orElse(null);
    }

    /** Best figure among the last {@code n} timed starts at any distance. */
    static Run bestRun(Runner r, int n) {
        return r.starts().stream()
                .filter(x -> x.figure() != null)
                .limit(n)
                .min(Comparator.comparingDouble(Run::figure))
                .orElse(null);
    }

    /** Gap between two figures, in seconds over this race's distance. */
    static double gapSeconds(Field f, Row a, Row b) {
        return (b.figure() - a.figure()) * f.race.distance() / 1000.0;
    }

    static String priceFails(Runner r, double cap) {
        var p = r.earlyPrice();
        if (p == null) return "#" + r.number() + " has no early price";
        if (p > cap)
            return String.format(Locale.ROOT, "#%d early price $%.2f > $%.0f", r.number(), p, cap);
        return null;
    }

    public static List<Outcome> run(Race race, Config cfg) {
        var f = new Field(race, cfg);
        var out = new ArrayList<Outcome>();
        out.add(edge(f, "speed_edge", cfg.edgeGapSeconds(), true, false));
        out.add(edge(f, "speed_edge_wide", cfg.edgeWideGapSeconds(), false, true));
        out.add(close(f));
        out.add(closeConfirmed(f, "speed_close_confirmed"));
        out.add(closeConfirmed(f, "speed_close_placed"));
        out.add(closeConfirmed(f, "speed_close_weight"));
        out.add(trackDistance(f));
        out.add(points(f));
        return out;
    }

    /** Fastest in-band last start that clears the next in-band runner by a clear gap. */
    static Outcome edge(Field f, String rule, double gap, boolean filters, boolean dropWeightRise) {
        if (filters) {
            String why = f.raceFilter();
            if (why != null) return Outcome.none(rule, why);
        }
        if (f.band == null)
            return Outcome.none(rule, "No distance band for " + f.race.distance() + "m");
        var inBand = f.last.stream().filter(f::inBand).sorted(FASTEST).toList();
        if (inBand.isEmpty())
            return Outcome.none(rule, "No runner has a timed last start at a comparable distance");
        var candidates =
                inBand.stream()
                        .filter(r -> !r.run().unreliable())
                        .filter(r -> !dropWeightRise || weightChange(r.runner()) != -3)
                        .toList();
        if (candidates.isEmpty())
            return Outcome.none(rule, "Every comparable last start is unreliable");
        var first = candidates.get(0);
        if (candidates.size() > 1) {
            var second = candidates.get(1);
            double g = gapSeconds(f, first, second);
            if (g < gap) {
                return Outcome.none(
                        rule,
                        String.format(
                                Locale.ROOT,
                                "Gap %.2fs < %.2fs (%s vs %s)",
                                g,
                                gap,
                                first.label(),
                                second.label()));
            }
        }
        String price = priceFails(first.runner(), f.cfg.edgeMaxPrice());
        if (price != null) return Outcome.none(rule, price);
        String vs =
                candidates.size() > 1
                        ? String.format(
                                Locale.ROOT,
                                "clear by %.2fs",
                                gapSeconds(f, first, candidates.get(1)))
                        : "only comparable run";
        return new Outcome(
                rule,
                first.runner().id(),
                -first.figure(),
                String.format(
                        Locale.ROOT,
                        "Fastest comparable last start (%+.2f s/km vs par), %s",
                        first.figure(),
                        vs));
    }

    /** Fastest in-band runner that also finished close up (or is one of the two fastest). */
    static Outcome close(Field f) {
        String rule = "speed_close";
        String why = f.raceFilter();
        if (why != null) return Outcome.none(rule, why);
        var inBand = f.last.stream().filter(f::inBand).sorted(FASTEST).toList();
        var topN = inBand.stream().limit(f.cfg.closeTopN()).toList();
        var picks =
                inBand.stream()
                        .filter(r -> f.close(r) || topN.contains(r))
                        .filter(r -> !r.run().unreliable())
                        .toList();
        if (picks.isEmpty())
            return Outcome.none(rule, "No fast, close-finishing runner at a comparable distance");
        var first = picks.get(0);
        String price = priceFails(first.runner(), f.cfg.closeMaxPrice());
        if (price != null) return Outcome.none(rule, price);
        var run = first.run();
        return new Outcome(
                rule,
                first.runner().id(),
                -first.figure(),
                String.format(
                        Locale.ROOT,
                        "Fast comparable run (%+.2f s/km), finished %s of %s by %s lengths",
                        first.figure(),
                        run.finish(),
                        run.starters() == null ? "?" : run.starters(),
                        run.margin() == null ? "?" : run.margin()));
    }

    /**
     * The same runner is fastest in-band both last start and over its recent best, and finished
     * close both times. Variants add: placed last start, or a weight drop plus a placing.
     */
    static Outcome closeConfirmed(Field f, String rule) {
        if (rule.equals("speed_close_confirmed")) {
            if (f.active.size() > f.cfg.maxField())
                return Outcome.none(rule, f.active.size() + " starters > " + f.cfg.maxField());
            String cls = Classes.excluded(f.race.raceClass(), f.race.name());
            if (cls != null) return Outcome.none(rule, "Excluded class (" + cls + ")");
        }
        var last = f.last.stream().filter(f::inBand).min(FASTEST).orElse(null);
        if (last == null) return Outcome.none(rule, "No timed last start at a comparable distance");
        if (!f.close(last))
            return Outcome.none(rule, last.label() + " was fastest but not close up last start");
        if (rule.equals("speed_close_placed") && !last.run().placed()) {
            return Outcome.none(rule, last.label() + " did not place last start");
        }
        var best = f.best.stream().filter(f::inBand).min(FASTEST).orElse(null);
        if (best == null || !best.runner().id().equals(last.runner().id())) {
            return Outcome.none(
                    rule,
                    "Recent-best leader is "
                            + (best == null ? "nobody" : best.label())
                            + ", not "
                            + last.label());
        }
        if (!f.close(best))
            return Outcome.none(rule, best.label() + " was not close up in its best run");
        int n = weightChange(last.runner());
        int p = previousPlacing(last.runner());
        if (rule.equals("speed_close_weight") && n != 3) {
            return Outcome.none(rule, last.label() + " has no weight drop of 2kg or more");
        }
        if (!rule.equals("speed_close_placed") && p != 3) {
            return Outcome.none(rule, last.label() + " did not place last start");
        }
        if (rule.equals("speed_close_confirmed")) {
            String price = priceFails(last.runner(), f.cfg.confirmedMaxPrice());
            if (price != null) return Outcome.none(rule, price);
        }
        return new Outcome(
                rule,
                last.runner().id(),
                -last.figure(),
                String.format(
                        Locale.ROOT,
                        "Fastest comparable runner last start and over recent best (%+.2f / %+.2f s/km)",
                        last.figure(),
                        best.figure()));
    }

    /** Record at this distance, this track, and this track and distance together. */
    static Outcome trackDistance(Field f) {
        String rule = "track_distance";
        String cls = Classes.excluded(f.race.raceClass(), f.race.name());
        if (cls != null) return Outcome.none(rule, "Excluded class (" + cls + ")");
        if (f.active.size() > f.cfg.maxField())
            return Outcome.none(rule, f.active.size() + " starters > " + f.cfg.maxField());
        record Scored(Runner r, int total, String parts) {}
        var scored =
                f.active.stream()
                        .map(
                                r -> {
                                    int a = recordPoints(r.stats().get("distance"));
                                    int b = recordPoints(r.stats().get("currenttrack"));
                                    int c = recordPoints(r.stats().get("distance_track"));
                                    return new Scored(r, a + b + c, a + "+" + b + "+" + c);
                                })
                        .toList();
        var enough =
                scored.stream().filter(s -> s.total() >= f.cfg.trackDistanceMinPoints()).toList();
        if (enough.isEmpty()) {
            var top = scored.stream().max(Comparator.comparingInt(Scored::total)).orElse(null);
            return Outcome.none(
                    rule,
                    top == null
                            ? "No runners"
                            : String.format(
                                    Locale.ROOT,
                                    "Best record #%d on %d points < %d",
                                    top.r().number(),
                                    top.total(),
                                    f.cfg.trackDistanceMinPoints()));
        }
        var pick =
                enough.stream()
                        .filter(
                                s ->
                                        s.r().earlyPrice() != null
                                                && s.r().earlyPrice()
                                                        <= f.cfg.trackDistanceMaxPrice())
                        .max(
                                Comparator.comparingInt(Scored::total)
                                        .thenComparing(s -> -s.r().number()))
                        .orElse(null);
        if (pick == null)
            return Outcome.none(
                    rule,
                    String.format(
                            Locale.ROOT,
                            "No runner on %d+ points at $%.0f or less",
                            f.cfg.trackDistanceMinPoints(),
                            f.cfg.trackDistanceMaxPrice()));
        return new Outcome(
                rule,
                pick.r().id(),
                (double) pick.total(),
                "Distance, track and track-distance record " + pick.parts() + " = " + pick.total());
    }

    /** Two points for a win, one for a second or else a third; nothing without starts. */
    static int recordPoints(Record r) {
        if (r == null || r.starts() == 0) return 0;
        int points = r.wins() > 0 ? 2 : 0;
        if (r.places() - r.wins() > 0) points += 1;
        return points;
    }

    /** Last-start rank, recent-best rank, weight change and last-start placing, summed. */
    static Outcome points(Field f) {
        String rule = "points";
        if (f.active.size() > f.cfg.maxField())
            return Outcome.none(rule, f.active.size() + " starters > " + f.cfg.maxField());
        var lastRank = rank(f.active, Rules::lastRun);
        var bestRank = rank(f.active, r -> bestRun(r, 10));
        record Scored(Runner r, int total, String parts) {}
        var scored =
                f.active.stream()
                        .map(
                                r -> {
                                    int j = tier(lastRank.get(r.id()), 5, 3);
                                    int k = tier(bestRank.get(r.id()), 8, 5);
                                    int n = weightChange(r);
                                    int p = previousPlacing(r);
                                    return new Scored(
                                            r, j + k + n + p, j + "+" + k + "+" + n + "+" + p);
                                })
                        .toList();
        var enough = scored.stream().filter(s -> s.total() >= f.cfg.pointsMinTotal()).toList();
        if (enough.isEmpty()) {
            var top = scored.stream().max(Comparator.comparingInt(Scored::total)).orElse(null);
            return Outcome.none(
                    rule,
                    top == null
                            ? "No runners"
                            : String.format(
                                    Locale.ROOT,
                                    "Best #%d on %d points < %d",
                                    top.r().number(),
                                    top.total(),
                                    f.cfg.pointsMinTotal()));
        }
        var pick =
                enough.stream()
                        .filter(
                                s ->
                                        s.r().earlyPrice() != null
                                                && s.r().earlyPrice() <= f.cfg.pointsMaxPrice())
                        .min(
                                Comparator.comparingInt((Scored s) -> -s.total())
                                        .thenComparingDouble(s -> s.r().earlyPrice())
                                        .thenComparingInt(s -> s.r().number()))
                        .orElse(null);
        if (pick == null)
            return Outcome.none(
                    rule,
                    String.format(
                            Locale.ROOT,
                            "No runner on %d+ points at $%.0f or less",
                            f.cfg.pointsMinTotal(),
                            f.cfg.pointsMaxPrice()));
        return new Outcome(
                rule,
                pick.r().id(),
                (double) pick.total(),
                "Form points " + pick.parts() + " = " + pick.total());
    }

    /** Zero-based rank by figure among runners that have one. */
    static Map<UUID, Integer> rank(List<Runner> field, Function<Runner, Run> pick) {
        var rows =
                field.stream()
                        .map(r -> new Row(r, pick.apply(r)))
                        .filter(r -> r.run() != null)
                        .sorted(FASTEST)
                        .toList();
        var ranks = new HashMap<UUID, Integer>();
        for (int i = 0; i < rows.size(); i++) ranks.put(rows.get(i).runner().id(), i);
        return ranks;
    }

    static int tier(Integer rank, int top3, int top6) {
        if (rank == null) return 0;
        return rank <= 2 ? top3 : rank <= 5 ? top6 : 0;
    }

    /**
     * Weight carried today against last start: +3 for a drop of 2kg or more, +1 for 0.5-1.5kg, -1
     * for a rise of 0.5-2kg, -3 for 2.5kg or more, else 0.
     */
    static int weightChange(Runner r) {
        var last = r.starts().stream().findFirst().orElse(null);
        Double now = r.carried();
        if (last == null || last.weight() == null || now == null) return 0;
        double diff = now - last.weight();
        if (diff >= 2.5) return -3;
        if (diff >= 0.5 && diff <= 2) return -1;
        if (diff <= -2) return 3;
        if (diff <= -0.5 && diff >= -1.5) return 1;
        return 0;
    }

    static int previousPlacing(Runner r) {
        var last = r.starts().stream().findFirst().orElse(null);
        return last != null && last.placed() ? 3 : 0;
    }
}
