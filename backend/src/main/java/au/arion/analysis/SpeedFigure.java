package au.arion.analysis;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Arion's speed figure: a horse's run expressed as seconds per 1000 m relative to par for the
 * distance, after removing the effect of track condition and weight carried. Lower is faster; 0 is
 * a par run, -1.0 is a full second per kilometre better than par.
 *
 * <p>Par and the condition and weight allowances are starting values from Australian thoroughbred
 * times. {@link Calibration} replaces them with medians measured from backfilled history.
 */
public final class SpeedFigure {
    private SpeedFigure() {}

    /** Seconds per length at racing speed. */
    public static final double SECONDS_PER_LENGTH = 0.17;

    private static final Pattern RATING = Pattern.compile("(\\d{1,2})");

    public record Calibration(
            double[] parDistances,
            double[] parSecondsPerKm,
            double weightSecondsPerKgPerKm,
            double referenceWeight) {
        public static final Calibration DEFAULT =
                new Calibration(
                        new double[] {1000, 1200, 1400, 1600, 2000, 2400, 3200},
                        new double[] {57.5, 58.3, 58.9, 59.7, 61.0, 61.7, 63.0},
                        0.08,
                        56.0);

        /** Par pace for a distance, interpolated on log-distance. */
        public double par(int distance) {
            double x = Math.log(distance);
            if (distance <= parDistances[0]) return parSecondsPerKm[0];
            for (int i = 1; i < parDistances.length; i++) {
                if (distance <= parDistances[i]) {
                    double x0 = Math.log(parDistances[i - 1]), x1 = Math.log(parDistances[i]);
                    double t = (x - x0) / (x1 - x0);
                    return parSecondsPerKm[i - 1]
                            + t * (parSecondsPerKm[i] - parSecondsPerKm[i - 1]);
                }
            }
            return parSecondsPerKm[parSecondsPerKm.length - 1];
        }
    }

    /**
     * The figure for one run, or null when the time cannot be trusted.
     *
     * @param timeRan the horse's own time in seconds, if recorded
     * @param winnerTime the race time in seconds, used with the margin when timeRan is missing
     */
    public static Double of(
            int distance,
            Double timeRan,
            Double winnerTime,
            Integer finish,
            Double margin,
            String condition,
            Double weight,
            Calibration c) {
        Double time = timeRan;
        if (time == null && winnerTime != null) {
            if (finish != null && finish == 1) time = winnerTime;
            else if (margin != null) time = winnerTime + margin * SECONDS_PER_LENGTH;
        }
        if (time == null || distance < 300) return null;
        double perKm = time / distance * 1000.0;
        // Implausible paces are timing errors, not performances.
        if (perKm < 50 || perKm > 80) return null;
        double adjusted = perKm / conditionFactor(condition);
        if (weight != null)
            adjusted -= (weight - c.referenceWeight()) * c.weightSecondsPerKgPerKm();
        return Math.round((adjusted - c.par(distance)) * 1000.0) / 1000.0;
    }

    /**
     * How much slower than a good track a surface runs, as a ratio. "Soft 6" and "Soft6" both
     * parse; an unrecognised description counts as good.
     */
    public static double conditionFactor(String condition) {
        if (condition == null) return 1.0;
        String s = condition.toLowerCase(Locale.ROOT).replace(" ", "");
        var m = RATING.matcher(s);
        Integer n = m.find() ? Integer.parseInt(m.group(1)) : null;
        if (s.startsWith("heavy") || s.startsWith("hvy")) {
            return 1.035 + 0.01 * Math.max(0, (n == null ? 8 : n) - 8);
        }
        if (s.startsWith("soft") || s.startsWith("sft")) {
            return n == null ? 1.02 : 1.0 + 0.007 * (n - 4);
        }
        if (s.startsWith("firm") || s.startsWith("fm")) return n != null && n <= 1 ? 0.99 : 0.995;
        if (s.startsWith("synth") || s.startsWith("aw")) return 1.0;
        return 1.0;
    }
}
