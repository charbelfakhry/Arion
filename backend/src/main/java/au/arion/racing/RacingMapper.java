package au.arion.racing;

import au.arion.analysis.Inputs;
import au.arion.analysis.Rating;
import au.arion.racing.RaceRepository.CardRows;
import au.arion.racing.RaceRepository.DayResults;
import au.arion.racing.RaceRepository.DaySelectionRow;
import au.arion.racing.RaceRepository.DividendRow;
import au.arion.racing.RaceRepository.MeetingRaceRow;
import au.arion.racing.RaceRepository.RunnerRow;
import au.arion.racing.RacingDto.Analysis;
import au.arion.racing.RacingDto.Assessment;
import au.arion.racing.RacingDto.Card;
import au.arion.racing.RacingDto.DaySelections;
import au.arion.racing.RacingDto.Dividend;
import au.arion.racing.RacingDto.JockeyForm;
import au.arion.racing.RacingDto.Meeting;
import au.arion.racing.RacingDto.Place;
import au.arion.racing.RacingDto.Price;
import au.arion.racing.RacingDto.RaceResult;
import au.arion.racing.RacingDto.RaceSummary;
import au.arion.racing.RacingDto.Result;
import au.arion.racing.RacingDto.ResultPlace;
import au.arion.racing.RacingDto.Rule;
import au.arion.racing.RacingDto.Runner;
import au.arion.racing.RacingDto.Selection;
import au.arion.racing.RacingDto.SelectionItem;
import au.arion.racing.RacingDto.SpeedMap;
import au.arion.racing.RacingDto.SpeedMapRunner;
import au.arion.racing.RacingDto.Summary;
import au.arion.racing.RacingDto.Winner;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/** Rows to response bodies: pure functions, no I/O, unit-tested in {@code RacingMapperTest}. */
final class RacingMapper {
    private RacingMapper() {}

    /** Groups the day's race rows (already in meeting order) into meetings. */
    static List<Meeting> meetings(List<MeetingRaceRow> rows) {
        var races = new LinkedHashMap<UUID, List<MeetingRaceRow>>();
        for (var r : rows) races.computeIfAbsent(r.meetingId(), k -> new ArrayList<>()).add(r);
        var out = new ArrayList<Meeting>(races.size());
        for (var group : races.values()) {
            var m = group.get(0);
            out.add(
                    new Meeting(
                            m.meetingId(),
                            m.venue(),
                            m.state(),
                            m.date(),
                            m.category(),
                            m.trackCondition(),
                            m.weather(),
                            m.firstStart(),
                            group.stream().map(RacingMapper::raceSummary).toList()));
        }
        return out;
    }

    private static RaceSummary raceSummary(MeetingRaceRow r) {
        return new RaceSummary(
                r.raceId(),
                r.number(),
                r.name(),
                r.start(),
                r.status(),
                r.distance(),
                r.raceClass(),
                r.selections(),
                r.winnerNumber() == null ? null : new Winner(r.winnerNumber(), r.winnerHorse()));
    }

    /**
     * The race card. Without {@code premium} the paid analysis is withheld: selections become
     * teasers (see {@link Selection}), and the rule outcomes and runner assessments are left out.
     */
    static Card card(CardRows c, boolean premium) {
        var r = c.race();
        var run = c.run();
        var result = c.result();
        return new Card(
                r.id(),
                r.meetingId(),
                r.venue(),
                r.state(),
                r.date(),
                r.number(),
                r.name(),
                r.distance(),
                r.raceClass(),
                r.start(),
                r.actualStart(),
                r.status(),
                r.trackCondition(),
                r.weather(),
                r.rail(),
                r.prize(),
                r.positionsPaid(),
                r.updatedAt(),
                c.runners().stream()
                        .map(u -> runner(u, c.flucs().getOrDefault(u.id(), List.of()), premium))
                        .toList(),
                run == null || !premium
                        ? null
                        : new Analysis(
                                run.createdAt(),
                                run.engine(),
                                run.model(),
                                run.modelMode(),
                                c.rules().stream()
                                        .map(
                                                o ->
                                                        new Rule(
                                                                o.rule(),
                                                                o.runnerId(),
                                                                o.score(),
                                                                o.reason()))
                                        .toList()),
                c.selections().stream()
                        .map(
                                s ->
                                        new Selection(
                                                s.kind(),
                                                premium ? s.runnerId() : null,
                                                s.confidence(),
                                                premium ? s.price() : null,
                                                premium ? s.probability() : null,
                                                premium ? s.rationale() : null,
                                                s.publishedAt(),
                                                s.outcome(),
                                                s.units(),
                                                !premium))
                        .toList(),
                result == null
                        ? null
                        : new Result(
                                result.status(),
                                result.revision(),
                                result.recordedAt(),
                                r.protest(),
                                c.places().stream()
                                        .map(p -> new Place(p.runnerId(), p.position(), p.margin()))
                                        .toList(),
                                dividends(c.dividends())));
    }

    static Runner runner(RunnerRow u, List<BigDecimal> flucs, boolean premium) {
        var a = premium ? u.assessment() : null;
        return new Runner(
                u.id(),
                u.number(),
                u.barrier(),
                u.horseId(),
                u.horse(),
                u.jockeyId(),
                u.jockey(),
                u.trainerId(),
                u.trainer(),
                u.weight(),
                u.claim(),
                u.gear(),
                u.emergency(),
                u.scratched(),
                u.lastStarts(),
                u.rating(),
                new JockeyForm(u.jockeyStarts(), u.jockeyWins(), u.jockeyPlaces()),
                new Price(
                        u.win(),
                        u.place(),
                        u.openWin(),
                        u.highWin(),
                        u.lowWin(),
                        u.priceUpdatedAt()),
                List.copyOf(flucs),
                a == null
                        ? null
                        : new Assessment(
                                a.rating(),
                                a.rulesProb(),
                                a.mlProb(),
                                a.marketProb(),
                                a.finalProb(),
                                a.edge(),
                                a.consensus()),
                List.copyOf(u.followed()));
    }

    /**
     * The day's selections with a running summary: counts by outcome and the units won or lost.
     * Without {@code premium} each selection is a teaser: the race, kind, confidence and outcome
     * stay, so the track record is visible, but not which runner it was or why.
     */
    static DaySelections daySelections(LocalDate day, List<DaySelectionRow> rows, boolean premium) {
        long settled = 0, won = 0, placed = 0;
        BigDecimal units = BigDecimal.ZERO;
        var items = new ArrayList<SelectionItem>(rows.size());
        for (var s : rows) {
            if (s.outcome() != null) settled++;
            if ("won".equals(s.outcome())) won++;
            if ("placed".equals(s.outcome())) placed++;
            if (s.units() != null) units = units.add(s.units());
            items.add(
                    new SelectionItem(
                            s.id(),
                            s.raceId(),
                            s.venue(),
                            s.raceNumber(),
                            s.start(),
                            s.status(),
                            s.kind(),
                            premium ? s.runnerId() : null,
                            premium ? s.number() : null,
                            premium ? s.horse() : null,
                            s.confidence(),
                            premium ? s.price() : null,
                            premium ? s.currentPrice() : null,
                            premium ? s.probability() : null,
                            premium ? s.rationale() : null,
                            s.publishedAt(),
                            s.outcome(),
                            s.units(),
                            !premium));
        }
        return new DaySelections(
                day, new Summary(rows.size(), settled, won, placed, units), List.copyOf(items));
    }

    static List<RaceResult> results(DayResults d) {
        Map<UUID, List<ResultPlace>> places =
                group(
                        d.places(),
                        RaceRepository.DayPlaceRow::raceId,
                        p ->
                                new ResultPlace(
                                        p.position(),
                                        p.margin(),
                                        p.runnerId(),
                                        p.number(),
                                        p.horse(),
                                        p.jockey(),
                                        p.price()));
        Map<UUID, List<Dividend>> dividends =
                group(d.dividends(), DividendRow::raceId, RacingMapper::dividend);
        return d.races().stream()
                .map(
                        r ->
                                new RaceResult(
                                        r.raceId(),
                                        r.venue(),
                                        r.raceNumber(),
                                        r.name(),
                                        r.start(),
                                        r.status(),
                                        r.revision(),
                                        r.recordedAt(),
                                        places.getOrDefault(r.raceId(), List.of()),
                                        dividends.getOrDefault(r.raceId(), List.of())))
                .toList();
    }

    /**
     * The expected run of a race, from the same settling estimates and pace call the engine uses,
     * so the picture and the analysis never disagree. Placed runners come first by lengths behind
     * the leader, ties to the lower barrier (the shorter way round); runners with no estimate are
     * listed last by number, without a position.
     */
    static SpeedMap speedMap(Inputs.Race race) {
        var field = race.active();
        var settle = new LinkedHashMap<UUID, Double>();
        var placed = new ArrayList<SpeedMapRunner>();
        var unknown = new ArrayList<SpeedMapRunner>();
        for (var r : field) {
            var s = Rating.settle(r);
            settle.put(r.id(), s.map(Rating.Settle::lengths).orElse(null));
            var p =
                    new SpeedMapRunner(
                            r.id(),
                            r.number(),
                            r.name(),
                            r.barrier(),
                            s.map(x -> round(x.lengths())).orElse(null),
                            s.map(x -> x.source().name().toLowerCase(Locale.ROOT)).orElse(null),
                            null);
            (s.isPresent() ? placed : unknown).add(p);
        }
        placed.sort(
                Comparator.comparingDouble(SpeedMapRunner::lengths)
                        .thenComparing(
                                SpeedMapRunner::barrier,
                                Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparingInt(SpeedMapRunner::number));
        unknown.sort(Comparator.comparingInt(SpeedMapRunner::number));
        var out = new ArrayList<SpeedMapRunner>(field.size());
        for (int i = 0; i < placed.size(); i++) {
            var p = placed.get(i);
            out.add(
                    new SpeedMapRunner(
                            p.runnerId(),
                            p.number(),
                            p.horse(),
                            p.barrier(),
                            p.lengths(),
                            p.source(),
                            i + 1));
        }
        out.addAll(unknown);
        return new SpeedMap(
                race.id(), race.distance(), Rating.pace(settle).label(), List.copyOf(out));
    }

    private static List<Dividend> dividends(List<DividendRow> rows) {
        return rows.stream().map(RacingMapper::dividend).toList();
    }

    private static Dividend dividend(DividendRow d) {
        return new Dividend(d.product(), d.tote(), d.positions(), d.dividend());
    }

    private static <R, T> Map<UUID, List<T>> group(
            List<R> rows, Function<R, UUID> key, Function<R, T> map) {
        var out = new LinkedHashMap<UUID, List<T>>();
        for (var r : rows)
            out.computeIfAbsent(key.apply(r), k -> new ArrayList<>()).add(map.apply(r));
        return out;
    }

    private static double round(double lengths) {
        return Math.round(lengths * 10) / 10.0;
    }
}
