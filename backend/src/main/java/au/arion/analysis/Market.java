package au.arion.analysis;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Market probabilities and the blend of model and market. */
public final class Market {
    private Market() {}

    /**
     * Implied win probabilities with the bookmaker's margin removed proportionally. Runners without
     * a price are left out; null when fewer than two runners are priced.
     */
    public static Map<UUID, Double> implied(Map<UUID, Double> prices) {
        var out = new LinkedHashMap<UUID, Double>();
        double book = 0;
        for (var e : prices.entrySet()) {
            if (e.getValue() != null && e.getValue() > 1) {
                out.put(e.getKey(), 1 / e.getValue());
                book += 1 / e.getValue();
            }
        }
        if (out.size() < 2) return null;
        for (var e : out.entrySet()) e.setValue(e.getValue() / book);
        return out;
    }

    /**
     * Log-space blend weights, combining a fundamental model with the market. Weights summing to
     * one keep the blend as sharp as its inputs; until they are fitted on settled races, larger
     * sums would overstate favourites.
     */
    public record Blend(double rules, double ml, double market) {
        public static final Blend DEFAULT = new Blend(0.35, 0.0, 0.65);

        /** Gives an active model {@code weight}, scaling the others down to keep the sum. */
        public Blend withMl(double weight) {
            double keep = 1 - weight;
            return new Blend(rules * keep, weight, market * keep);
        }
    }

    /**
     * final ∝ rules^a · ml^b · market^c, normalised over the field. A missing source is skipped, so
     * a race with no market falls back to the models alone.
     */
    public static Map<UUID, Double> blend(
            List<UUID> field,
            Map<UUID, Double> rules,
            Map<UUID, Double> ml,
            Map<UUID, Double> market,
            Blend w) {
        var score = new LinkedHashMap<UUID, Double>();
        for (var id : field) {
            double s = w.rules() * Math.log(clamp(rules.get(id)));
            if (ml != null && w.ml() > 0) s += w.ml() * Math.log(clamp(ml.get(id)));
            if (market != null && w.market() > 0) s += w.market() * Math.log(clamp(market.get(id)));
            score.put(id, s);
        }
        return Rating.softmax(score, 1.0);
    }

    private static double clamp(Double p) {
        return p == null ? 1e-4 : Math.min(0.999, Math.max(1e-4, p));
    }

    /**
     * Probability of finishing in the first {@code places}, from win probabilities by the Harville
     * model (each later place drawn from the remaining field in proportion).
     */
    public static Map<UUID, Double> placeProbabilities(Map<UUID, Double> win, int places) {
        var ids = List.copyOf(win.keySet());
        var out = new LinkedHashMap<UUID, Double>();
        for (var id : ids) out.put(id, 0.0);
        harville(win, ids, places, 1.0, 1.0, new java.util.HashSet<>(), out);
        return out;
    }

    private static void harville(
            Map<UUID, Double> win,
            List<UUID> ids,
            int depth,
            double prob,
            double remaining,
            java.util.Set<UUID> used,
            Map<UUID, Double> out) {
        if (depth == 0 || remaining <= 1e-12) return;
        for (var id : ids) {
            if (used.contains(id)) continue;
            double p = prob * win.get(id) / remaining;
            if (p < 1e-7) continue;
            out.merge(id, p, Double::sum);
            used.add(id);
            harville(win, ids, depth - 1, p, remaining - win.get(id), used, out);
            used.remove(id);
        }
    }
}
