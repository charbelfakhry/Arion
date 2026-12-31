package au.arion.racing;

import static au.arion.racing.RaceRows.instant;
import static au.arion.racing.RaceRows.integer;
import static au.arion.racing.RaceRows.strings;
import static au.arion.racing.RaceRows.uuid;

import au.arion.racing.RaceRows.AssessmentRow;
import au.arion.racing.RaceRows.CardRow;
import au.arion.racing.RaceRows.CardRows;
import au.arion.racing.RaceRows.DividendRow;
import au.arion.racing.RaceRows.PlaceRow;
import au.arion.racing.RaceRows.ResultRow;
import au.arion.racing.RaceRows.RuleRow;
import au.arion.racing.RaceRows.RunRow;
import au.arion.racing.RaceRows.RunnerRow;
import au.arion.racing.RaceRows.SelectionRow;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One race card, as flat rows. Its nine statements share one read-only snapshot, so its parts
 * always agree, and each filters on an indexed column. Raw form-guide text is never selected (it is
 * licensed); figures, records and Arion's own wording are.
 */
@Repository
class RaceCardRepository {

    /** The recent flucs a card shows per runner, oldest first. */
    static final int FLUCS = 24;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate snapshot;

    RaceCardRepository(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.snapshot = RaceDayRepository.snapshot(transactions);
    }

    /**
     * One race as the app shows it. {@code followed} on each runner lists which of its horse,
     * jockey and trainer this client has in their blackbook.
     */
    Optional<CardRows> card(UUID raceId, long userId) {
        return snapshot.execute(
                status -> {
                    var race = race(raceId);
                    if (race.isEmpty()) return Optional.<CardRows>empty();
                    RunRow run = latestRun(raceId);
                    ResultRow result = latestResult(raceId);
                    return Optional.of(
                            new CardRows(
                                    race.get(),
                                    runners(raceId, run, userId),
                                    flucs(raceId),
                                    run,
                                    run == null ? List.of() : rules(run.runId()),
                                    selections(raceId),
                                    result,
                                    result == null ? List.of() : places(raceId, result.revision()),
                                    dividends(raceId)));
                });
    }

    private Optional<CardRow> race(UUID raceId) {
        return jdbc
                .query(
                        """
                        SELECT r.race_id, r.meeting_id, v.name::text, v.state, m.meet_date,
                               r.race_number, r.name, r.distance, r.race_class, r.start_time,
                               r.actual_start, r.status::text,
                               coalesce(r.track_condition, m.track_condition), m.weather, r.rail,
                               r.prize_total, r.positions_paid, r.updated_at, r.protest
                        FROM arion.race r
                        JOIN arion.meeting m USING (meeting_id)
                        JOIN arion.venue v USING (venue_id)
                        WHERE r.race_id = ?
                        """,
                        (rs, i) ->
                                new CardRow(
                                        uuid(rs, 1),
                                        uuid(rs, 2),
                                        rs.getString(3),
                                        rs.getString(4),
                                        rs.getObject(5, LocalDate.class),
                                        rs.getInt(6),
                                        rs.getString(7),
                                        rs.getInt(8),
                                        rs.getString(9),
                                        instant(rs, 10),
                                        instant(rs, 11),
                                        rs.getString(12),
                                        rs.getString(13),
                                        rs.getString(14),
                                        rs.getString(15),
                                        integer(rs, 16),
                                        integer(rs, 17),
                                        instant(rs, 18),
                                        rs.getString(19)),
                        raceId)
                .stream()
                .findFirst();
    }

    private RunRow latestRun(UUID raceId) {
        return jdbc
                .query(
                        """
                        SELECT run_id, created_at, engine_version, model_version, model_mode
                        FROM arion.selection_run WHERE race_id = ?
                        ORDER BY created_at DESC LIMIT 1
                        """,
                        (rs, i) ->
                                new RunRow(
                                        rs.getLong(1),
                                        instant(rs, 2),
                                        rs.getString(3),
                                        rs.getString(4),
                                        rs.getString(5)),
                        raceId)
                .stream()
                .findFirst()
                .orElse(null);
    }

    private List<RunnerRow> runners(UUID raceId, RunRow run, long userId) {
        return jdbc.query(
                """
                SELECT ru.runner_id, ru.number, ru.barrier, h.horse_id, h.name::text,
                       j.jockey_id, j.name::text, t.trainer_id, t.name::text,
                       ru.weight, ru.claim, ru.gear, ru.emergency, ru.scratched_at IS NOT NULL,
                       ru.last_starts, ru.rating, ru.jockey_starts, ru.jockey_wins,
                       ru.jockey_places,
                       p.win, p.place, p.open_win, p.high_win, p.low_win, p.updated_at,
                       a.runner_id IS NOT NULL, a.rating, a.rules_prob, a.ml_prob,
                       a.market_prob, a.final_prob, a.edge, a.consensus,
                       ARRAY(SELECT b.subject_type::text FROM arion.blackbook_entry b
                             WHERE b.user_id = ?
                               AND ((b.subject_type = 'horse' AND b.subject_id = ru.horse_id)
                                 OR (b.subject_type = 'jockey' AND b.subject_id = ru.jockey_id)
                                 OR (b.subject_type = 'trainer' AND b.subject_id = ru.trainer_id))
                             ORDER BY b.subject_type)
                FROM arion.runner ru
                JOIN arion.horse h USING (horse_id)
                LEFT JOIN arion.jockey j USING (jockey_id)
                LEFT JOIN arion.trainer t USING (trainer_id)
                LEFT JOIN arion.runner_price p USING (runner_id)
                LEFT JOIN arion.runner_assessment a
                  ON a.run_id = ? AND a.runner_id = ru.runner_id
                WHERE ru.race_id = ?
                ORDER BY ru.number
                """,
                (rs, i) ->
                        new RunnerRow(
                                uuid(rs, 1),
                                rs.getInt(2),
                                integer(rs, 3),
                                rs.getLong(4),
                                rs.getString(5),
                                rs.getObject(6, Long.class),
                                rs.getString(7),
                                rs.getObject(8, Long.class),
                                rs.getString(9),
                                rs.getBigDecimal(10),
                                rs.getBigDecimal(11),
                                rs.getString(12),
                                rs.getBoolean(13),
                                rs.getBoolean(14),
                                rs.getString(15),
                                integer(rs, 16),
                                integer(rs, 17),
                                integer(rs, 18),
                                integer(rs, 19),
                                rs.getBigDecimal(20),
                                rs.getBigDecimal(21),
                                rs.getBigDecimal(22),
                                rs.getBigDecimal(23),
                                rs.getBigDecimal(24),
                                instant(rs, 25),
                                rs.getBoolean(26)
                                        ? new AssessmentRow(
                                                rs.getBigDecimal(27),
                                                rs.getBigDecimal(28),
                                                rs.getBigDecimal(29),
                                                rs.getBigDecimal(30),
                                                rs.getBigDecimal(31),
                                                rs.getBigDecimal(32),
                                                rs.getInt(33))
                                        : null,
                                strings(rs.getArray(34))),
                userId,
                run == null ? null : run.runId(),
                raceId);
    }

    /** The last {@value #FLUCS} win prices of each runner in the three days before the jump. */
    private Map<UUID, List<BigDecimal>> flucs(UUID raceId) {
        var out = new LinkedHashMap<UUID, List<BigDecimal>>();
        jdbc.query(
                """
                SELECT ru.runner_id, f.win
                FROM arion.runner ru
                JOIN arion.race r USING (race_id)
                CROSS JOIN LATERAL (
                  SELECT pt.win, pt.observed_at FROM arion.price_tick pt
                  WHERE pt.runner_id = ru.runner_id AND pt.win IS NOT NULL
                    AND pt.observed_at > r.start_time - interval '3 days'
                  ORDER BY pt.observed_at DESC LIMIT ?) f
                WHERE ru.race_id = ?
                ORDER BY ru.runner_id, f.observed_at
                """,
                rs -> {
                    out.computeIfAbsent(uuid(rs, 1), k -> new ArrayList<>())
                            .add(rs.getBigDecimal(2));
                },
                FLUCS,
                raceId);
        return out;
    }

    private List<RuleRow> rules(long runId) {
        return jdbc.query(
                """
                SELECT rule, runner_id, score, reason FROM arion.rule_outcome
                WHERE run_id = ? ORDER BY rule, runner_id
                """,
                (rs, i) ->
                        new RuleRow(
                                rs.getString(1), uuid(rs, 2), rs.getBigDecimal(3), rs.getString(4)),
                runId);
    }

    private List<SelectionRow> selections(UUID raceId) {
        return jdbc.query(
                """
                SELECT s.kind::text, s.runner_id, s.confidence::text, s.price, s.probability,
                       s.rationale, s.published_at, st.outcome::text, st.units
                FROM arion.selection s
                LEFT JOIN arion.selection_settlement st USING (selection_id)
                WHERE s.race_id = ?
                ORDER BY s.kind
                """,
                (rs, i) ->
                        new SelectionRow(
                                rs.getString(1),
                                uuid(rs, 2),
                                rs.getString(3),
                                rs.getBigDecimal(4),
                                rs.getBigDecimal(5),
                                rs.getString(6),
                                instant(rs, 7),
                                rs.getString(8),
                                rs.getBigDecimal(9)),
                raceId);
    }

    private ResultRow latestResult(UUID raceId) {
        return jdbc
                .query(
                        """
                        SELECT race_id, revision, status::text, recorded_at FROM arion.result
                        WHERE race_id = ? ORDER BY revision DESC LIMIT 1
                        """,
                        (rs, i) ->
                                new ResultRow(
                                        uuid(rs, 1), rs.getInt(2), rs.getString(3), instant(rs, 4)),
                        raceId)
                .stream()
                .findFirst()
                .orElse(null);
    }

    private List<PlaceRow> places(UUID raceId, int revision) {
        return jdbc.query(
                """
                SELECT runner_id, position, margin FROM arion.result_place
                WHERE race_id = ? AND revision = ? ORDER BY position
                """,
                (rs, i) -> new PlaceRow(uuid(rs, 1), rs.getInt(2), rs.getBigDecimal(3)),
                raceId,
                revision);
    }

    private List<DividendRow> dividends(UUID raceId) {
        return jdbc.query(
                """
                SELECT race_id, product, tote, positions, dividend FROM arion.dividend
                WHERE race_id = ? ORDER BY product, tote, positions
                """,
                RaceRows::dividend,
                raceId);
    }
}
