package au.arion.analysis;

import au.arion.analysis.Inputs.Race;
import au.arion.analysis.Inputs.Record;
import au.arion.analysis.Inputs.Run;
import au.arion.analysis.Inputs.Runner;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The composite runner rating. Each factor is computed per runner, standardised within the race
 * (z-score, missing values at the field mean), and combined with {@link Weights}. A softmax over
 * the field turns ratings into win probabilities.
 *
 * <p>Factors are signed so that higher is better. Every factor is recorded on the assessment, so
 * the ML model trains on exactly what the engine saw.
 */
public final class Rating {
    private Rating() {}

    public static final List<String> FACTORS =
            List.of(
                    "speed_recent",
                    "speed_last",
                    "class_drop",
                    "weight_change",
                    "freshness",
                    "jockey_form",
                    "combo_form",
                    "pace_fit",
                    "barrier",
                    "course_record",
                    "consistency",
                    "market_move");

    public record Weights(Map<String, Double> byFactor, double temperature) {
        public static final Weights DEFAULT =
                new Weights(
                        Map.ofEntries(
                                Map.entry("speed_recent", 0.30),
                                Map.entry("speed_last", 0.15),
                                Map.entry("class_drop", 0.10),
                                Map.entry("weight_change", 0.05),
                                Map.entry("freshness", 0.06),
                                Map.entry("jockey_form", 0.07),
                                Map.entry("combo_form", 0.03),
                                Map.entry("pace_fit", 0.08),
                                Map.entry("barrier", 0.04),
                                Map.entry("course_record", 0.06),
                                Map.entry("consistency", 0.08),
                                Map.entry("market_move", 0.05)),
                        1.6);
    }

    public enum Pace {
        SLOW,
        MODERATE,
        GENUINE;

        public String label() {
            return name().toLowerCase();
        }
    }

    /** Raw (unstandardised) factor values for one runner; null when unknown. */
    public record Factors(UUID runner, Map<String, Double> raw, Map<String, Double> z) {}

    public record Result(
            Pace pace,
            Map<UUID, Double> settle,
            List<Factors> factors,
            Map<UUID, Double> rating,
            Map<UUID, Double> prob) {}

    public static Result rate(Race race, Weights w) {
        var field = race.active();
        var settle = settling(field);
        var pace = pace(settle);
        Integer todayClass =
                Classes.level(race.raceClass() != null ? race.raceClass() : race.name());

        var raws = new ArrayList<Map<String, Double>>();
        for (var r : field) {
            var raw = new LinkedHashMap<String, Double>();
            var timed =
                    r.starts().stream()
                            .filter(
                                    x ->
                                            x.figure() != null
                                                    && comparable(x.distance(), race.distance()))
                            .limit(6)
                            .toList();
            raw.put("speed_recent", recentSpeed(timed));
            raw.put("speed_last", timed.isEmpty() ? null : -timed.get(0).figure());
            raw.put("class_drop", classDrop(r, todayClass));
            raw.put("weight_change", (double) Rules.weightChange(r));
            raw.put("freshness", freshness(r, race));
            raw.put("jockey_form", rate(r.jockeyForm()));
            raw.put("combo_form", rate(r.withJockey()));
            raw.put("pace_fit", paceFit(settle.get(r.id()), pace, field.size()));
            raw.put("barrier", barrier(r, field.size(), race.distance()));
            raw.put("course_record", courseRecord(r));
            raw.put("consistency", consistency(r));
            raw.put("market_move", marketMove(r));
            raws.add(raw);
        }

        var zs = standardise(raws);
        var factors = new ArrayList<Factors>();
        var rating = new LinkedHashMap<UUID, Double>();
        for (int i = 0; i < field.size(); i++) {
            double score = 0;
            for (var e : w.byFactor().entrySet())
                score += e.getValue() * zs.get(i).getOrDefault(e.getKey(), 0.0);
            factors.add(new Factors(field.get(i).id(), raws.get(i), zs.get(i)));
            rating.put(field.get(i).id(), score);
        }
        return new Result(pace, settle, factors, rating, softmax(rating, w.temperature()));
    }

    /** Within about 25% of today's trip: figures transfer poorly from sprints to staying races. */
    static boolean comparable(int run, int today) {
        return Math.abs(Math.log((double) run / today)) <= 0.25;
    }

    /** Recency-weighted mean of the best three of the last six timed figures (negated). */
    static Double recentSpeed(List<Run> timed) {
        if (timed.isEmpty()) return null;
        double sum = 0, weights = 0;
        var best = new ArrayList<Integer>();
        for (int i = 0; i < timed.size(); i++) best.add(i);
        best.sort((a, b) -> Double.compare(timed.get(a).figure(), timed.get(b).figure()));
        for (int i : best.subList(0, Math.min(3, best.size()))) {
            double weight = Math.pow(0.85, i);
            sum += weight * timed.get(i).figure();
            weights += weight;
        }
        return -(sum / weights);
    }

    static Double classDrop(Runner r, Integer today) {
        if (today == null) return null;
        var last =
                r.starts().stream()
                        .map(Run::raceClass)
                        .map(Classes::level)
                        .filter(x -> x != null)
                        .limit(3)
                        .toList();
        if (last.isEmpty()) return null;
        double mean = last.stream().mapToInt(Integer::intValue).average().orElse(today);
        return mean - today;
    }

    /** Best around three weeks between runs; long spells and very quick backups cost. */
    static Double freshness(Runner r, Race race) {
        var last = r.starts().stream().findFirst().orElse(null);
        if (last == null) return null;
        long days = ChronoUnit.DAYS.between(last.date(), race.date());
        if (days <= 0) return null;
        double penalty = -Math.abs(Math.log(days / 21.0));
        // A proven fresh record offsets the spell penalty.
        if (days > 60) {
            var first = r.stats().get("first_up");
            if (first != null && first.starts() >= 2) penalty += 2 * (first.placeRate() - 0.3);
        }
        return penalty;
    }

    static Double rate(Record rec) {
        return rec == null ? null : rec.winRate();
    }

    /** Where a settling estimate came from, most to least direct. */
    public enum SettleSource {
        MAP,
        EARLY_SPEED,
        FORM
    }

    /** An expected settling position, in lengths behind the leader. */
    public record Settle(double lengths, SettleSource source) {}

    /**
     * Expected settling position: the feed's speed map when present, else the form guide's
     * early-speed score (10 fastest), else the average in-run position of recent starts. Empty when
     * none is known.
     */
    public static Optional<Settle> settle(Runner r) {
        if (r.settleLengths() != null) {
            return Optional.of(new Settle(r.settleLengths(), SettleSource.MAP));
        }
        if (r.earlySpeed() != null) {
            return Optional.of(
                    new Settle(Math.max(0, (10 - r.earlySpeed()) * 1.2), SettleSource.EARLY_SPEED));
        }
        var settled =
                r.starts().stream().map(Run::settled).filter(x -> x != null).limit(4).toList();
        if (settled.isEmpty()) return Optional.empty();
        double average = settled.stream().mapToInt(Integer::intValue).average().orElse(5);
        return Optional.of(new Settle((average - 1) * 1.5, SettleSource.FORM));
    }

    static Map<UUID, Double> settling(List<Runner> field) {
        var out = new LinkedHashMap<UUID, Double>();
        for (var r : field) out.put(r.id(), settle(r).map(Settle::lengths).orElse(null));
        return out;
    }

    /** Two or more likely leaders make a genuine pace; none makes a slow one. */
    public static Pace pace(Map<UUID, Double> settle) {
        long leaders = settle.values().stream().filter(x -> x != null && x <= 1.0).count();
        if (leaders >= 3) return Pace.GENUINE;
        if (leaders == 0) return Pace.SLOW;
        return leaders == 2 ? Pace.GENUINE : Pace.MODERATE;
    }

    /** On-pace runners gain in slow races and lose in fast ones; closers the reverse. */
    static Double paceFit(Double lengths, Pace pace, int fieldSize) {
        if (lengths == null) return null;
        double position = Math.min(1.0, lengths / Math.max(6.0, fieldSize * 0.8));
        return switch (pace) {
            case SLOW -> 1.0 - 1.6 * position;
            case MODERATE -> 0.6 - 0.8 * position;
            case GENUINE -> -0.3 + 0.6 * position;
        };
    }

    /** Inside draws help most over short trips; the effect fades by 2000m. */
    static Double barrier(Runner r, int fieldSize, int distance) {
        if (r.barrier() == null || fieldSize < 2) return null;
        double relative = (r.barrier() - 1.0) / Math.max(1, fieldSize - 1);
        double strength = Math.max(0, (2000.0 - distance) / 1000.0);
        return -relative * strength;
    }

    static Double courseRecord(Runner r) {
        double sum = 0;
        int seen = 0;
        for (var key : List.of("distance", "currenttrack", "distance_track")) {
            var rec = r.stats().get(key);
            if (rec != null && rec.starts() > 0) {
                sum += rec.placeRate();
                seen++;
            }
        }
        return seen == 0 ? null : sum / seen;
    }

    static Double consistency(Runner r) {
        var starts = r.starts().stream().limit(6).toList();
        if (starts.isEmpty()) return null;
        return (starts.stream().filter(Run::placed).count() + 1.0) / (starts.size() + 3.0);
    }

    /** Log of open price over current price: positive when the runner has firmed. */
    static Double marketMove(Runner r) {
        if (r.openPrice() == null || r.winPrice() == null) return null;
        return Math.log(r.openPrice() / r.winPrice());
    }

    static List<Map<String, Double>> standardise(List<Map<String, Double>> raws) {
        var out = new ArrayList<Map<String, Double>>();
        for (int i = 0; i < raws.size(); i++) out.add(new LinkedHashMap<>());
        for (var f : FACTORS) {
            double sum = 0, sq = 0;
            int n = 0;
            for (var raw : raws) {
                var v = raw.get(f);
                if (v != null) {
                    sum += v;
                    sq += v * v;
                    n++;
                }
            }
            double mean = n == 0 ? 0 : sum / n;
            double sd = n < 2 ? 0 : Math.sqrt(Math.max(0, sq / n - mean * mean));
            for (int i = 0; i < raws.size(); i++) {
                var v = raws.get(i).get(f);
                double z = v == null || sd < 1e-9 ? 0 : (v - mean) / sd;
                out.get(i).put(f, Math.max(-3, Math.min(3, z)));
            }
        }
        return out;
    }

    public static Map<UUID, Double> softmax(Map<UUID, Double> scores, double temperature) {
        double max = scores.values().stream().mapToDouble(Double::doubleValue).max().orElse(0);
        var exp = new LinkedHashMap<UUID, Double>();
        double total = 0;
        for (var e : scores.entrySet()) {
            double v = Math.exp(temperature * (e.getValue() - max));
            exp.put(e.getKey(), v);
            total += v;
        }
        for (var e : exp.entrySet()) e.setValue(e.getValue() / total);
        return exp;
    }
}
