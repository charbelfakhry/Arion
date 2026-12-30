package au.arion.racing;

import static org.assertj.core.api.Assertions.assertThat;

import au.arion.analysis.Inputs;
import au.arion.racing.RaceRepository.AssessmentRow;
import au.arion.racing.RaceRepository.CardRow;
import au.arion.racing.RaceRepository.CardRows;
import au.arion.racing.RaceRepository.DayPlaceRow;
import au.arion.racing.RaceRepository.DayResultRow;
import au.arion.racing.RaceRepository.DayResults;
import au.arion.racing.RaceRepository.DaySelectionRow;
import au.arion.racing.RaceRepository.DividendRow;
import au.arion.racing.RaceRepository.MeetingRaceRow;
import au.arion.racing.RaceRepository.RuleRow;
import au.arion.racing.RaceRepository.RunRow;
import au.arion.racing.RaceRepository.RunnerRow;
import au.arion.racing.RaceRepository.SelectionRow;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RacingMapperTest {
    static Inputs.Runner runner(
            int number,
            Integer barrier,
            Double lengths,
            Integer earlySpeed,
            List<Integer> settled,
            boolean scratched) {
        var runs =
                settled.stream()
                        .map(
                                s ->
                                        new Inputs.Run(
                                                LocalDate.parse("2026-12-01"),
                                                "Randwick",
                                                1200,
                                                "BM70",
                                                "Good 4",
                                                3,
                                                10,
                                                1.5,
                                                58.0,
                                                s,
                                                false,
                                                null))
                        .toList();
        return new Inputs.Runner(
                new UUID(0, number),
                number,
                "Horse " + number,
                scratched,
                barrier,
                58.0,
                null,
                5.0,
                5.0,
                earlySpeed,
                lengths,
                null,
                null,
                Map.of(),
                runs);
    }

    static Inputs.Race race(List<Inputs.Runner> field) {
        return new Inputs.Race(
                new UUID(1, 1),
                LocalDate.parse("2026-12-30"),
                Instant.parse("2026-12-30T04:00:00Z"),
                1200,
                "BM70",
                "Test Plate",
                "Good 4",
                "Randwick",
                field);
    }

    @Test
    void ordersByLengthsThenBarrierWithTheEnginesFallbacks() {
        var map =
                RacingMapper.speedMap(
                        race(
                                List.of(
                                        runner(1, 8, 2.0, null, List.of(), false),
                                        runner(2, 3, 2.0, null, List.of(), false),
                                        runner(3, 1, null, 9, List.of(), false),
                                        runner(4, 5, null, null, List.of(5, 7), false),
                                        runner(5, 2, null, null, List.of(), false),
                                        runner(6, 4, 0.0, null, List.of(), true))));

        assertThat(map.runners())
                .extracting(RacingDto.SpeedMapRunner::number)
                .containsExactly(3, 2, 1, 4, 5);
        var leader = map.runners().get(0);
        assertThat(leader.order()).isEqualTo(1);
        assertThat(leader.lengths()).isEqualTo(1.2);
        assertThat(leader.source()).isEqualTo("early_speed");
        // Barrier 3 beats barrier 8 at equal lengths.
        assertThat(map.runners().get(1).order()).isEqualTo(2);
        var closer = map.runners().get(3);
        assertThat(closer.lengths()).isEqualTo(7.5);
        assertThat(closer.source()).isEqualTo("form");
        var unknown = map.runners().get(4);
        assertThat(unknown.order()).isNull();
        assertThat(unknown.lengths()).isNull();
        // No runner within a length of the lead: a slow pace.
        assertThat(map.pace()).isEqualTo("slow");
    }

    @Test
    void twoOrMoreLeadersMakeAGenuinePace() {
        var map =
                RacingMapper.speedMap(
                        race(
                                List.of(
                                        runner(1, 1, 0.5, null, List.of(), false),
                                        runner(2, 2, 1.0, null, List.of(), false),
                                        runner(3, 3, 6.0, null, List.of(), false))));
        assertThat(map.pace()).isEqualTo("genuine");
        assertThat(map.runners()).allSatisfy(p -> assertThat(p.source()).isEqualTo("map"));
    }

    private static final Instant START = Instant.parse("2026-12-30T03:00:00Z");
    private static final LocalDate DAY = LocalDate.parse("2026-12-30");

    private static MeetingRaceRow race(UUID meeting, String venue, int number, Integer winner) {
        return new MeetingRaceRow(
                meeting,
                venue,
                "NSW",
                DAY,
                "T",
                "Good 4",
                "Fine",
                START,
                UUID.randomUUID(),
                number,
                "Race " + number,
                START.plusSeconds(1800L * number),
                "open",
                1200,
                "BM70",
                0,
                winner,
                winner == null ? null : "Winner");
    }

    @Test
    void meetingsGroupRacesInTheOrderTheRowsCame() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        var meetings =
                RacingMapper.meetings(
                        List.of(
                                race(a, "Ascot", 1, 4),
                                race(a, "Ascot", 2, null),
                                race(b, "Bendigo", 1, null)));

        assertThat(meetings)
                .extracting(RacingDto.Meeting::venue)
                .containsExactly("Ascot", "Bendigo");
        assertThat(meetings.get(0).races())
                .extracting(RacingDto.RaceSummary::number)
                .containsExactly(1, 2);
        assertThat(meetings.get(0).races().get(0).winner())
                .isEqualTo(new RacingDto.Winner(4, "Winner"));
        assertThat(meetings.get(0).races().get(1).winner()).isNull();
        assertThat(RacingMapper.meetings(List.of())).isEmpty();
    }

    private static RunnerRow runnerRow(UUID id, List<String> followed) {
        return runnerRow(id, followed, null);
    }

    private static RunnerRow runnerRow(UUID id, List<String> followed, AssessmentRow assessment) {
        return new RunnerRow(
                id,
                1,
                3,
                10L,
                "Alpha",
                null,
                null,
                20L,
                "Trainer",
                new BigDecimal("58.5"),
                null,
                null,
                false,
                false,
                "x1",
                null,
                null,
                null,
                null,
                new BigDecimal("3.20"),
                null,
                null,
                null,
                null,
                null,
                assessment,
                followed);
    }

    @Test
    void aCardBeforeAssessmentAndResultHasNullAnalysisAndResultAndEmptyFlucs() {
        UUID raceId = UUID.randomUUID(), runner = UUID.randomUUID();
        var head =
                new CardRow(
                        raceId,
                        UUID.randomUUID(),
                        "Ascot",
                        "WA",
                        DAY,
                        1,
                        "Maiden",
                        1200,
                        "Mdn",
                        START,
                        null,
                        "open",
                        "Good 4",
                        null,
                        null,
                        50000,
                        3,
                        START,
                        null);
        var card =
                RacingMapper.card(
                        new CardRows(
                                head,
                                List.of(runnerRow(runner, List.of("horse"))),
                                Map.of(),
                                null,
                                List.of(),
                                List.of(),
                                null,
                                List.of(),
                                List.of()),
                        true);

        assertThat(card.analysis()).isNull();
        assertThat(card.result()).isNull();
        var r = card.runners().get(0);
        assertThat(r.flucs()).isEmpty();
        assertThat(r.followed()).containsExactly("horse");
        assertThat(r.assessment()).isNull();
        assertThat(r.price().win()).isEqualByComparingTo("3.2");
        assertThat(r.jockeyForm()).isEqualTo(new RacingDto.JockeyForm(null, null, null));
    }

    private static DaySelectionRow pick(String outcome, String units) {
        return new DaySelectionRow(
                1,
                UUID.randomUUID(),
                "Ascot",
                1,
                START,
                "final",
                "top",
                UUID.randomUUID(),
                1,
                "Alpha",
                "high",
                new BigDecimal("3.00"),
                null,
                new BigDecimal("0.40000"),
                "why",
                START,
                outcome,
                units == null ? null : new BigDecimal(units));
    }

    @Test
    void theSelectionSummaryCountsOutcomesAndSumsUnits() {
        var day =
                RacingMapper.daySelections(
                        DAY,
                        List.of(
                                pick("won", "2.000"), pick("placed", "-0.500"),
                                pick("lost", "-1.000"), pick(null, null)),
                        true);

        assertThat(day.summary())
                .isEqualTo(new RacingDto.Summary(4, 3, 1, 1, new BigDecimal("0.500")));
        assertThat(RacingMapper.daySelections(DAY, List.of(), true).summary().units())
                .isEqualByComparingTo("0");
    }

    @Test
    void withoutASubscriptionTheCardKeepsTheTeaserButNotThePick() {
        UUID runner = UUID.randomUUID();
        var assessment =
                new AssessmentRow(
                        new BigDecimal("80.0"), null, null, null, new BigDecimal("0.4"), null, 3);
        var rows =
                new CardRows(
                        new CardRow(
                                UUID.randomUUID(),
                                UUID.randomUUID(),
                                "Ascot",
                                "WA",
                                DAY,
                                1,
                                "Maiden",
                                1200,
                                "Mdn",
                                START,
                                null,
                                "open",
                                null,
                                null,
                                null,
                                50000,
                                3,
                                START,
                                null),
                        List.of(runnerRow(runner, List.of(), assessment)),
                        Map.of(),
                        new RunRow(1, START, "engine", null, "shadow"),
                        List.of(new RuleRow("speed_edge", runner, BigDecimal.ONE, "fastest")),
                        List.of(
                                new SelectionRow(
                                        "top",
                                        runner,
                                        "high",
                                        new BigDecimal("3.20"),
                                        new BigDecimal("0.4"),
                                        "why",
                                        START,
                                        null,
                                        null)),
                        null,
                        List.of(),
                        List.of());

        var paid = RacingMapper.card(rows, true);
        assertThat(paid.analysis().rules()).hasSize(1);
        assertThat(paid.runners().get(0).assessment()).isNotNull();
        assertThat(paid.selections().get(0).locked()).isFalse();
        assertThat(paid.selections().get(0).runnerId()).isEqualTo(runner);

        var free = RacingMapper.card(rows, false);
        assertThat(free.analysis()).isNull();
        assertThat(free.runners().get(0).assessment()).isNull();
        assertThat(free.runners().get(0).price().win()).isEqualByComparingTo("3.2");
        assertThat(free.selections())
                .containsExactly(
                        new RacingDto.Selection(
                                "top", null, "high", null, null, null, START, null, null, true));
    }

    @Test
    void withoutASubscriptionTheDayKeepsTheTrackRecordButNotTheRunners() {
        var day = RacingMapper.daySelections(DAY, List.of(pick("won", "2.000")), false);

        var item = day.selections().get(0);
        assertThat(item.locked()).isTrue();
        assertThat(item.confidence()).isEqualTo("high");
        assertThat(item.outcome()).isEqualTo("won");
        assertThat(item.runnerId()).isNull();
        assertThat(item.number()).isNull();
        assertThat(item.horse()).isNull();
        assertThat(item.price()).isNull();
        assertThat(item.probability()).isNull();
        assertThat(item.rationale()).isNull();
        assertThat(day.summary().units()).isEqualByComparingTo("2");
    }

    @Test
    void resultsAttachEachRacesPlacesAndDividends() {
        UUID one = UUID.randomUUID(), two = UUID.randomUUID();
        var results =
                RacingMapper.results(
                        new DayResults(
                                List.of(
                                        new DayResultRow(
                                                one, "Ascot", 1, "R1", START, "final", 1, START),
                                        new DayResultRow(
                                                two, "Ascot", 2, "R2", START, "interim", 1, START)),
                                List.of(
                                        new DayPlaceRow(
                                                one,
                                                1,
                                                null,
                                                UUID.randomUUID(),
                                                4,
                                                "Alpha",
                                                "J",
                                                new BigDecimal("3.20"))),
                                List.of(
                                        new DividendRow(
                                                one, "Win", "NSW", "4", new BigDecimal("3.10")))));

        assertThat(results.get(0).places())
                .extracting(RacingDto.ResultPlace::number)
                .containsExactly(4);
        assertThat(results.get(0).dividends()).hasSize(1);
        assertThat(results.get(1).places()).isEmpty();
        assertThat(results.get(1).dividends()).isEmpty();
    }
}
