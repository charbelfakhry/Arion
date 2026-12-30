package au.arion.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import au.arion.analysis.Inputs.Race;
import au.arion.analysis.Inputs.Record;
import au.arion.analysis.Inputs.Run;
import au.arion.analysis.Inputs.Runner;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class AnalysisTest {
    static final LocalDate DAY = LocalDate.of(2026, 12, 30);

    static Run run(
            int daysAgo,
            int distance,
            Integer finish,
            double margin,
            double weight,
            double figure) {
        return new Run(
                DAY.minusDays(daysAgo),
                "Randwick",
                distance,
                "BM64",
                "Good 4",
                finish,
                10,
                margin,
                weight,
                3,
                false,
                figure);
    }

    static Runner runner(
            int number, Double open, double weight, Map<String, Record> stats, Run... runs) {
        return new Runner(
                UUID.nameUUIDFromBytes(("r" + number).getBytes()),
                number,
                "Horse " + number,
                false,
                number,
                weight,
                null,
                open,
                open,
                5,
                null,
                new Record(50, 8, 20),
                new Record(4, 1, 2),
                stats,
                List.of(runs));
    }

    static Race race(List<Runner> runners) {
        return new Race(
                UUID.randomUUID(),
                DAY,
                Instant.parse("2026-12-30T04:00:00Z"),
                1200,
                "BM64",
                "Benchmark 64 Handicap",
                "Good 4",
                "Randwick",
                runners);
    }

    /** #1 is clearly fastest, won last start, dropped 2kg and has a strong course record. */
    static Race golden() {
        var good = new Record(5, 2, 3);
        var a =
                runner(
                        1,
                        4.0,
                        56,
                        Map.of("distance", good, "currenttrack", good, "distance_track", good),
                        run(21, 1200, 1, 0, 58, -1.0),
                        run(42, 1200, 2, 0.5, 57, -0.6));
        var b =
                runner(
                        2,
                        3.5,
                        57,
                        Map.of(),
                        run(14, 1200, 4, 2.5, 57, 0.0),
                        run(35, 1300, 5, 3, 57, 0.1));
        var c = runner(3, 6.0, 55, Map.of(), run(28, 1100, 3, 1.5, 55, 0.2));
        var d = runner(4, 12.0, 54, Map.of(), run(20, 2000, 6, 6, 54, -2.0));
        return race(List.of(a, b, c, d));
    }

    static Map<String, Rules.Outcome> outcomes(Race race) {
        return Rules.run(race, Rules.Config.DEFAULT).stream()
                .collect(Collectors.toMap(Rules.Outcome::rule, o -> o));
    }

    @Test
    void speedFigureAgainstPar() {
        var c = SpeedFigure.Calibration.DEFAULT;
        assertThat(SpeedFigure.of(1200, 70.0, null, 1, 0.0, "Good 4", 56.0, c)).isEqualTo(0.033);
        // Beaten two lengths behind a 70s winner: 0.34s slower.
        assertThat(SpeedFigure.of(1200, null, 70.0, 3, 2.0, "Good 4", 56.0, c))
                .isCloseTo(0.033 + 0.34 / 1.2, within(0.002));
        // The same time on a heavy track is a better run; more weight carried is better still.
        assertThat(SpeedFigure.of(1200, 70.0, null, 1, 0.0, "Heavy 8", 56.0, c)).isLessThan(0.0);
        assertThat(SpeedFigure.of(1200, 70.0, null, 1, 0.0, "Good 4", 60.0, c)).isLessThan(0.033);
        assertThat(SpeedFigure.of(1200, 40.0, null, 1, 0.0, null, null, c)).isNull();
        assertThat(SpeedFigure.of(1200, null, null, 2, 1.0, null, null, c)).isNull();
        assertThat(SpeedFigure.conditionFactor("Soft6"))
                .isEqualTo(SpeedFigure.conditionFactor("Soft 6"));
    }

    @Test
    void classesAndBands() {
        var band = Classes.band(1200);
        assertThat(Classes.inBand(band, 1100)).isTrue();
        assertThat(Classes.inBand(band, 1400)).isFalse();
        assertThat(Classes.excluded("Maiden", "")).isEqualTo("Maiden");
        assertThat(Classes.excluded("Class 2", "")).isEqualTo("Class 2");
        assertThat(Classes.excluded("BM64", "Benchmark 64 Handicap")).isNull();
        assertThat(Classes.level("Group 1")).isEqualTo(120);
        assertThat(Classes.level("LR")).isEqualTo(95);
        assertThat(Classes.level("Class 3")).isEqualTo(55);
        assertThat(Classes.level("Flr")).isNull();
    }

    @Test
    void everyRulePicksTheGoldenRunner() {
        var pick = golden().runners().get(0).id();
        var out = outcomes(golden());
        assertThat(out.keySet()).containsExactlyInAnyOrderElementsOf(Rules.NAMES);
        for (var name :
                List.of(
                        "speed_edge",
                        "speed_close",
                        "speed_close_confirmed",
                        "speed_close_placed",
                        "speed_close_weight",
                        "track_distance",
                        "points")) {
            assertThat(out.get(name).runner())
                    .as(name + ": " + out.get(name).reason())
                    .isEqualTo(pick);
        }
        // 1.2s clear of #2 is under the wide variant's 1.35s gap.
        assertThat(out.get("speed_edge_wide").runner()).isNull();
        assertThat(out.get("speed_edge_wide").reason()).startsWith("Gap 1.20s");
        assertThat(out.get("points").reason()).isEqualTo("Form points 5+8+3+3 = 19");
        assertThat(out.get("track_distance").reason()).endsWith("3+3+3 = 9");
    }

    @Test
    void rulesExplainEveryNoPick() {
        var field = new ArrayList<>(golden().runners());
        for (int i = 5; i <= 11; i++) field.add(runner(i, 20.0, 55, Map.of()));
        var big = outcomes(race(field));
        assertThat(big.get("speed_edge").reason()).isEqualTo("11 starters > 10");
        assertThat(big.values()).allSatisfy(o -> assertThat(o.reason()).isNotBlank());

        var drifted = new ArrayList<>(golden().runners());
        var a = drifted.get(0);
        drifted.set(
                0,
                new Runner(
                        a.id(), 1, a.name(), false, 1, 56.0, null, 21.0, 21.0, 5, null, null, null,
                        a.stats(), a.runs()));
        assertThat(outcomes(race(drifted)).get("speed_edge").reason())
                .isEqualTo("#1 early price $21.00 > $16");
    }

    @Test
    void weightChangeBands() {
        assertThat(Rules.weightChange(runner(1, 3.0, 56, Map.of(), run(7, 1200, 1, 0, 58.5, 0))))
                .isEqualTo(3);
        assertThat(Rules.weightChange(runner(1, 3.0, 56, Map.of(), run(7, 1200, 1, 0, 57, 0))))
                .isEqualTo(1);
        assertThat(Rules.weightChange(runner(1, 3.0, 56, Map.of(), run(7, 1200, 1, 0, 56.2, 0))))
                .isEqualTo(0);
        assertThat(Rules.weightChange(runner(1, 3.0, 57, Map.of(), run(7, 1200, 1, 0, 56, 0))))
                .isEqualTo(-1);
        assertThat(Rules.weightChange(runner(1, 3.0, 59, Map.of(), run(7, 1200, 1, 0, 56, 0))))
                .isEqualTo(-3);
    }

    @Test
    void ratingRanksTheGoldenRunnerFirst() {
        var r = Rating.rate(golden(), Rating.Weights.DEFAULT);
        double total = r.prob().values().stream().mapToDouble(Double::doubleValue).sum();
        assertThat(total).isCloseTo(1.0, within(1e-9));
        var best =
                r.prob().entrySet().stream()
                        .max(Map.Entry.comparingByValue())
                        .orElseThrow()
                        .getKey();
        assertThat(best).isEqualTo(golden().runners().get(0).id());
        assertThat(r.factors())
                .allSatisfy(
                        f -> assertThat(f.z().keySet()).containsExactlyElementsOf(Rating.FACTORS));
    }

    @Test
    void paceScenario() {
        Map<UUID, Double> none = Map.of(UUID.randomUUID(), 3.0, UUID.randomUUID(), 5.0);
        Map<UUID, Double> one = Map.of(UUID.randomUUID(), 0.5, UUID.randomUUID(), 5.0);
        Map<UUID, Double> two = Map.of(UUID.randomUUID(), 0.0, UUID.randomUUID(), 1.0);
        assertThat(Rating.pace(none)).isEqualTo(Rating.Pace.SLOW);
        assertThat(Rating.pace(one)).isEqualTo(Rating.Pace.MODERATE);
        assertThat(Rating.pace(two)).isEqualTo(Rating.Pace.GENUINE);
        assertThat(Rating.paceFit(0.0, Rating.Pace.SLOW, 10))
                .isGreaterThan(Rating.paceFit(6.0, Rating.Pace.SLOW, 10));
        assertThat(Rating.paceFit(0.0, Rating.Pace.GENUINE, 10))
                .isLessThan(Rating.paceFit(6.0, Rating.Pace.GENUINE, 10));
    }

    @Test
    void marketRemovesTheOverround() {
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var c = UUID.randomUUID();
        var prices = new LinkedHashMap<UUID, Double>();
        prices.put(a, 2.0);
        prices.put(b, 3.0);
        prices.put(c, null);
        var p = Market.implied(prices);
        assertThat(p).containsOnlyKeys(a, b);
        assertThat(p.get(a)).isCloseTo(0.6, within(1e-9));
        assertThat(Market.implied(Map.of(a, 2.0))).isNull();
    }

    @Test
    void blendAndPlaceProbabilities() {
        var ids =
                List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var rules = Map.of(ids.get(0), 0.5, ids.get(1), 0.2, ids.get(2), 0.2, ids.get(3), 0.1);
        var market = Map.of(ids.get(0), 0.3, ids.get(1), 0.4, ids.get(2), 0.2, ids.get(3), 0.1);
        var blended = Market.blend(ids, rules, null, market, Market.Blend.DEFAULT);
        assertThat(blended.values().stream().mapToDouble(Double::doubleValue).sum())
                .isCloseTo(1.0, within(1e-9));
        assertThat(blended.get(ids.get(0))).isBetween(0.3, 0.5);
        // Without a market the blend follows the rules alone.
        var alone = Market.blend(ids, rules, null, null, Market.Blend.DEFAULT);
        assertThat(alone.get(ids.get(0))).isGreaterThan(alone.get(ids.get(1)));

        var place = Market.placeProbabilities(rules, 3);
        assertThat(place.values().stream().mapToDouble(Double::doubleValue).sum())
                .isCloseTo(3.0, within(1e-9));
        assertThat(place.get(ids.get(0))).isGreaterThan(0.5).isLessThan(1.0);
        assertThat(Market.placeProbabilities(rules, 1).get(ids.get(0)))
                .isCloseTo(0.5, within(1e-12));
    }

    @Test
    void engineSelectsTopValueAndEachWay() {
        var race = golden();
        var d = Engine.decide(race, null, 3, Engine.Settings.DEFAULT);
        assertThat(d.skipped()).isNull();
        assertThat(d.assessments()).hasSize(4);
        assertThat(d.assessments().stream().mapToDouble(Engine.Assessment::finalProb).sum())
                .isCloseTo(1.0, within(1e-4));
        var top = d.picks().get(0);
        assertThat(top.kind()).isEqualTo(Engine.Kind.TOP);
        assertThat(top.runner()).isEqualTo(race.runners().get(0).id());
        assertThat(top.rationale())
                .startsWith("#1 Horse 1 is backed by 7 form rules")
                .contains("Expected pace:");
        assertThat(d.picks()).extracting(Engine.Pick::kind).doesNotHaveDuplicates();
        assertThat(d.picks()).allSatisfy(p -> assertThat(p.rationale()).isNotBlank());
        assertThat(d.picks().stream().filter(p -> p.kind() != Engine.Kind.TOP))
                .allSatisfy(p -> assertThat(p.runner()).isNotEqualTo(top.runner()));
    }

    @Test
    void engineUsesTheModelOnlyWhenGiven() {
        var race = golden();
        var ids = race.active().stream().map(Runner::id).toList();
        Map<UUID, Double> ml =
                Map.of(ids.get(0), 0.05, ids.get(1), 0.05, ids.get(2), 0.05, ids.get(3), 0.85);
        var without = Engine.decide(race, null, 3, Engine.Settings.DEFAULT);
        var with = Engine.decide(race, ml, 3, Engine.Settings.DEFAULT.withMl(0.8));
        double before = without.assessments().get(3).finalProb();
        assertThat(with.assessments().get(3).finalProb()).isGreaterThan(before);
        assertThat(with.assessments().get(3).mlProb()).isEqualTo(0.85);
        assertThat(without.assessments().get(3).mlProb()).isNull();
    }

    @Test
    void engineSkipsTinyFields() {
        var small = race(golden().runners().subList(0, 3));
        var d = Engine.decide(small, null, 2, Engine.Settings.DEFAULT);
        assertThat(d.picks()).isEmpty();
        assertThat(d.skipped()).isEqualTo("3 starters < 4");
        assertThat(d.outcomes()).hasSize(Rules.NAMES.size());
    }

    @Test
    void confidenceTiers() {
        assertThat(Engine.confidence(0.40, 0.05, 3)).isEqualTo(Engine.Confidence.HIGH);
        assertThat(Engine.confidence(0.31, 0.15, 0)).isEqualTo(Engine.Confidence.HIGH);
        assertThat(Engine.confidence(0.25, 0.02, 0)).isEqualTo(Engine.Confidence.MEDIUM);
        assertThat(Engine.confidence(0.15, 0.01, 1)).isEqualTo(Engine.Confidence.LOW);
    }

    @Test
    void valueNeverChasesLongshots() {
        var field = new ArrayList<>(golden().runners());
        var d = field.get(3);
        // #4 carries strong figures at its trip but is $60: the model may like it, value may not.
        var good = new Record(6, 3, 5);
        field.set(
                3,
                new Runner(
                        d.id(),
                        4,
                        d.name(),
                        false,
                        4,
                        54.0,
                        null,
                        60.0,
                        60.0,
                        5,
                        null,
                        new Record(50, 12, 25),
                        new Record(3, 2, 3),
                        Map.of("distance", good, "currenttrack", good, "distance_track", good),
                        List.of(run(14, 1200, 1, 0, 57, -0.9), run(28, 1200, 1, 0, 57, -0.8))));
        var decision = Engine.decide(race(field), null, 3, Engine.Settings.DEFAULT);
        assertThat(decision.picks())
                .filteredOn(p -> p.kind() == Engine.Kind.VALUE)
                .allSatisfy(
                        p -> {
                            assertThat(p.price()).isBetween(2.0, 21.0);
                            assertThat(p.probability()).isGreaterThanOrEqualTo(0.08);
                        });
        assertThat(decision.picks())
                .filteredOn(p -> p.kind() == Engine.Kind.VALUE)
                .extracting(Engine.Pick::runner)
                .doesNotContain(d.id());
        assertThat(decision.picks())
                .allSatisfy(
                        p ->
                                assertThat(p.rationale())
                                        .doesNotContain("leads the rating")
                                        .doesNotContain("with suits"));
    }
}
