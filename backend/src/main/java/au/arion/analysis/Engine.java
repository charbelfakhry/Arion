package au.arion.analysis;

import au.arion.analysis.Inputs.Race;
import au.arion.analysis.Inputs.Runner;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The selection decision for one race: form rules, the composite rating, the market and an optional
 * model probability, blended into one probability per runner, from which up to three selections are
 * drawn. Pure: the pipeline loads the inputs and persists the {@link Decision}.
 */
public final class Engine {
    private Engine() {}

    public static final String VERSION = "arion-engine-1";

    public enum Kind {
        TOP,
        VALUE,
        EACH_WAY;

        public String db() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public enum Confidence {
        HIGH,
        MEDIUM,
        LOW;

        public String db() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public record Settings(
            Rules.Config rules,
            Rating.Weights weights,
            Market.Blend blend,
            double consensusBoost,
            double valueEdge,
            double valueMinPrice,
            double valueMaxPrice,
            double valueMinProb,
            double eachWayMinPrice,
            double eachWayMinPlace,
            int minField) {
        public static final Settings DEFAULT =
                new Settings(
                        Rules.Config.DEFAULT,
                        Rating.Weights.DEFAULT,
                        Market.Blend.DEFAULT,
                        0.35,
                        0.05,
                        2.0,
                        21.0,
                        0.08,
                        4.0,
                        0.33,
                        4);

        public Settings withMl(double weight) {
            return new Settings(
                    rules,
                    weights,
                    blend.withMl(weight),
                    consensusBoost,
                    valueEdge,
                    valueMinPrice,
                    valueMaxPrice,
                    valueMinProb,
                    eachWayMinPrice,
                    eachWayMinPlace,
                    minField);
        }
    }

    public record Assessment(
            UUID runner,
            double rating,
            double rulesProb,
            Double mlProb,
            Double marketProb,
            double finalProb,
            Double edge,
            int consensus,
            Map<String, Double> features) {}

    public record Pick(
            Kind kind,
            UUID runner,
            Confidence confidence,
            Double price,
            double probability,
            String rationale) {}

    public record Decision(
            Rating.Pace pace,
            List<Rules.Outcome> outcomes,
            List<Assessment> assessments,
            List<Pick> picks,
            String skipped) {}

    /**
     * @param ml model win probabilities, or null when the model is off, in shadow or unavailable
     *     (shadow probabilities are recorded on the assessment by the caller, never blended)
     * @param placesPaid places the each-way terms pay, usually 3 (2 in fields of 5-7)
     */
    public static Decision decide(Race race, Map<UUID, Double> ml, int placesPaid, Settings s) {
        var outcomes = Rules.run(race, s.rules());
        var field = race.active();
        if (field.size() < s.minField()) {
            return new Decision(
                    null,
                    outcomes,
                    List.of(),
                    List.of(),
                    field.size() + " starters < " + s.minField());
        }
        var rated = Rating.rate(race, s.weights());

        var votes = new LinkedHashMap<UUID, Integer>();
        for (var r : field) votes.put(r.id(), 0);
        for (var o : outcomes) if (o.runner() != null) votes.merge(o.runner(), 1, Integer::sum);

        // The rules agreeing on a runner is evidence the rating alone does not carry.
        var boosted = new LinkedHashMap<UUID, Double>();
        for (var r : field) {
            boosted.put(
                    r.id(), rated.rating().get(r.id()) + s.consensusBoost() * votes.get(r.id()));
        }
        var rulesProb = Rating.softmax(boosted, s.weights().temperature());

        var prices = new LinkedHashMap<UUID, Double>();
        for (var r : field) prices.put(r.id(), r.winPrice());
        var market = Market.implied(prices);
        var ids = field.stream().map(Runner::id).toList();
        var fin = Market.blend(ids, rulesProb, ml, market, s.blend());

        var assessments = new ArrayList<Assessment>();
        var byId = new LinkedHashMap<UUID, Runner>();
        for (var r : field) byId.put(r.id(), r);
        for (var f : rated.factors()) {
            var r = byId.get(f.runner());
            Double edge = r.winPrice() == null ? null : fin.get(r.id()) * r.winPrice() - 1;
            var features = new LinkedHashMap<String, Double>(f.z());
            features.put("settle_lengths", rated.settle().get(r.id()));
            features.put("consensus", (double) votes.get(r.id()));
            assessments.add(
                    new Assessment(
                            r.id(),
                            round(rated.rating().get(r.id()), 3),
                            round(rulesProb.get(r.id()), 5),
                            ml == null ? null : round(ml.get(r.id()), 5),
                            market == null ? null : round(market.get(r.id()), 5),
                            round(fin.get(r.id()), 5),
                            edge == null ? null : round(edge, 4),
                            votes.get(r.id()),
                            features));
        }
        var picks = picks(field, assessments, votes, rated, placesPaid, s);
        return new Decision(rated.pace(), outcomes, assessments, picks, null);
    }

    static List<Pick> picks(
            List<Runner> field,
            List<Assessment> all,
            Map<UUID, Integer> votes,
            Rating.Result rated,
            int placesPaid,
            Settings s) {
        var byId = new LinkedHashMap<UUID, Runner>();
        for (var r : field) byId.put(r.id(), r);
        var ranked =
                all.stream()
                        .sorted(
                                Comparator.comparingDouble(Assessment::finalProb)
                                        .reversed()
                                        .thenComparingInt(a -> byId.get(a.runner()).number()))
                        .toList();
        var picks = new ArrayList<Pick>();

        var top = ranked.get(0);
        double gap = top.finalProb() - ranked.get(1).finalProb();
        var conf = confidence(top.finalProb(), gap, top.consensus());
        picks.add(
                new Pick(
                        Kind.TOP,
                        top.runner(),
                        conf,
                        byId.get(top.runner()).winPrice(),
                        top.finalProb(),
                        rationale(byId.get(top.runner()), top, rated)));

        // Value: the largest edge over the price on offer, never the top pick itself. Long prices
        // are excluded: there a small probability error becomes a large "edge", and the market
        // already overrates outsiders. The form model alone must also rate it above the market.
        ranked.stream()
                .filter(a -> !a.runner().equals(top.runner()))
                .filter(a -> a.edge() != null && a.edge() >= s.valueEdge())
                .filter(a -> a.finalProb() >= s.valueMinProb())
                .filter(a -> a.marketProb() != null && a.rulesProb() > a.marketProb())
                .filter(
                        a -> {
                            double price = byId.get(a.runner()).winPrice();
                            return price >= s.valueMinPrice() && price <= s.valueMaxPrice();
                        })
                .max(Comparator.comparingDouble(Assessment::edge))
                .ifPresent(
                        a ->
                                picks.add(
                                        new Pick(
                                                Kind.VALUE,
                                                a.runner(),
                                                a.edge() >= 2 * s.valueEdge() && a.consensus() > 0
                                                        ? Confidence.MEDIUM
                                                        : Confidence.LOW,
                                                byId.get(a.runner()).winPrice(),
                                                a.finalProb(),
                                                String.format(
                                                                Locale.ROOT,
                                                                "Rated %.0f%% to win against %.0f%% in the market at $%.2f. ",
                                                                100 * a.finalProb(),
                                                                100 * a.marketProb(),
                                                                byId.get(a.runner()).winPrice())
                                                        + rationale(
                                                                byId.get(a.runner()), a, rated))));

        // Each way: the best place chance among runners whose price makes the bet worth having.
        if (placesPaid >= 2) {
            var win = new LinkedHashMap<UUID, Double>();
            for (var a : all) win.put(a.runner(), a.finalProb());
            var place = Market.placeProbabilities(win, placesPaid);
            ranked.stream()
                    .filter(a -> !a.runner().equals(top.runner()))
                    .filter(
                            a ->
                                    byId.get(a.runner()).winPrice() != null
                                            && byId.get(a.runner()).winPrice()
                                                    >= s.eachWayMinPrice())
                    .filter(a -> place.get(a.runner()) >= s.eachWayMinPlace())
                    .max(Comparator.comparingDouble(a -> place.get(a.runner())))
                    .ifPresent(
                            a -> {
                                double p = place.get(a.runner());
                                picks.add(
                                        new Pick(
                                                Kind.EACH_WAY,
                                                a.runner(),
                                                p >= 0.5 ? Confidence.MEDIUM : Confidence.LOW,
                                                byId.get(a.runner()).winPrice(),
                                                round(p, 5),
                                                String.format(
                                                                Locale.ROOT,
                                                                "%.0f%% to place in the first %d. ",
                                                                100 * p,
                                                                placesPaid)
                                                        + rationale(
                                                                byId.get(a.runner()), a, rated)));
                            });
        }
        return picks;
    }

    static Confidence confidence(double prob, double gap, int consensus) {
        if ((prob >= 0.35 && consensus >= 3) || (prob >= 0.30 && gap >= 0.12)) {
            return Confidence.HIGH;
        }
        if (prob >= 0.22 || consensus >= 2) return Confidence.MEDIUM;
        return Confidence.LOW;
    }

    private static final Map<String, String> PHRASES =
            Map.ofEntries(
                    Map.entry("speed_recent", "strong recent speed figures"),
                    Map.entry("speed_last", "a fast last start"),
                    Map.entry("class_drop", "a drop in class"),
                    Map.entry("weight_change", "weight relief"),
                    Map.entry("freshness", "an ideal gap between runs"),
                    Map.entry("jockey_form", "an in-form jockey"),
                    Map.entry("combo_form", "a winning record with this jockey"),
                    Map.entry("pace_fit", "a run that suits the expected pace"),
                    Map.entry("barrier", "a good draw"),
                    Map.entry("course_record", "a sound course and distance record"),
                    Map.entry("consistency", "consistent recent placings"),
                    Map.entry("market_move", "support in the market"));

    /** One readable sentence: how many rules agree, and the factors that lift the runner most. */
    static String rationale(Runner r, Assessment a, Rating.Result rated) {
        var z =
                rated.factors().stream()
                        .filter(f -> f.runner().equals(r.id()))
                        .findFirst()
                        .orElseThrow()
                        .z();
        var strengths =
                Rating.FACTORS.stream()
                        .filter(f -> z.get(f) >= 0.75)
                        .sorted(Comparator.comparingDouble((String f) -> z.get(f)).reversed())
                        .limit(3)
                        .map(PHRASES::get)
                        .toList();
        var text = new StringBuilder("#" + r.number() + " " + r.name());
        if (a.consensus() > 0) {
            text.append(" is backed by ")
                    .append(a.consensus())
                    .append(a.consensus() == 1 ? " form rule" : " form rules");
            if (!strengths.isEmpty()) text.append(", with ").append(join(strengths));
            text.append('.');
        } else if (!strengths.isEmpty()) {
            text.append(" has ").append(join(strengths)).append('.');
        } else {
            text.append(" rates evenly across the field.");
        }
        text.append(String.format(Locale.ROOT, " Expected pace: %s.", rated.pace().label()));
        return text.toString();
    }

    private static String join(List<String> parts) {
        if (parts.size() == 1) return parts.get(0);
        return String.join(", ", parts.subList(0, parts.size() - 1))
                + " and "
                + parts.get(parts.size() - 1);
    }

    static double round(double v, int places) {
        double f = Math.pow(10, places);
        return Math.round(v * f) / f;
    }
}
