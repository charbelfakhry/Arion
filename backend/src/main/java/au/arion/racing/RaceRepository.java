package au.arion.racing;

import java.math.BigDecimal;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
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
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Race-day reads, as flat rows that {@link RacingMapper} shapes into the API's documents. Every
 * statement filters on an indexed column and none runs per row, so a whole day is a handful of
 * queries. A card's statements share one read-only snapshot, so its parts always agree. Raw
 * form-guide text is never selected (it is licensed); figures, records and Arion's own wording are.
 */
@Repository
class RaceRepository {

    record MeetingRaceRow(
            UUID meetingId,
            String venue,
            String state,
            LocalDate date,
            String category,
            String trackCondition,
            String weather,
            Instant firstStart,
            UUID raceId,
            int number,
            String name,
            Instant start,
            String status,
            int distance,
            String raceClass,
            long selections,
            Integer winnerNumber,
            String winnerHorse) {}

    record CardRow(
            UUID id,
            UUID meetingId,
            String venue,
            String state,
            LocalDate date,
            int number,
            String name,
            int distance,
            String raceClass,
            Instant start,
            Instant actualStart,
            String status,
            String trackCondition,
            String weather,
            String rail,
            Integer prize,
            Integer positionsPaid,
            Instant updatedAt,
            String protest) {}

    record RunnerRow(
            UUID id,
            int number,
            Integer barrier,
            long horseId,
            String horse,
            Long jockeyId,
            String jockey,
            Long trainerId,
            String trainer,
            BigDecimal weight,
            BigDecimal claim,
            String gear,
            boolean emergency,
            boolean scratched,
            String lastStarts,
            Integer rating,
            Integer jockeyStarts,
            Integer jockeyWins,
            Integer jockeyPlaces,
            BigDecimal win,
            BigDecimal place,
            BigDecimal openWin,
            BigDecimal highWin,
            BigDecimal lowWin,
            Instant priceUpdatedAt,
            AssessmentRow assessment,
            List<String> followed) {}

    record AssessmentRow(
            BigDecimal rating,
            BigDecimal rulesProb,
            BigDecimal mlProb,
            BigDecimal marketProb,
            BigDecimal finalProb,
            BigDecimal edge,
            int consensus) {}

    record RunRow(long runId, Instant createdAt, String engine, String model, String modelMode) {}

    record RuleRow(String rule, UUID runnerId, BigDecimal score, String reason) {}

    record SelectionRow(
            String kind,
            UUID runnerId,
            String confidence,
            BigDecimal price,
            BigDecimal probability,
            String rationale,
            Instant publishedAt,
            String outcome,
            BigDecimal units) {}

    record ResultRow(UUID raceId, int revision, String status, Instant recordedAt) {}

    record PlaceRow(UUID runnerId, int position, BigDecimal margin) {}

    record DividendRow(
            UUID raceId, String product, String tote, String positions, BigDecimal dividend) {}

    /** Everything on one race card; {@code run} and {@code result} are null until they exist. */
    record CardRows(
            CardRow race,
            List<RunnerRow> runners,
            Map<UUID, List<BigDecimal>> flucs,
            RunRow run,
            List<RuleRow> rules,
            List<SelectionRow> selections,
            ResultRow result,
            List<PlaceRow> places,
            List<DividendRow> dividends) {}

    record DaySelectionRow(
            long id,
            UUID raceId,
            String venue,
            int raceNumber,
            Instant start,
            String status,
            String kind,
            UUID runnerId,
            int number,
            String horse,
            String confidence,
            BigDecimal price,
            BigDecimal currentPrice,
            BigDecimal probability,
            String rationale,
            Instant publishedAt,
            String outcome,
            BigDecimal units) {}

    record DayResultRow(
            UUID raceId,
            String venue,
            int raceNumber,
            String name,
            Instant start,
            String status,
            int revision,
            Instant recordedAt) {}

    record DayPlaceRow(
            UUID raceId,
            int position,
            BigDecimal margin,
            UUID runnerId,
            int number,
            String horse,
            String jockey,
            BigDecimal price) {}

    record DayResults(
            List<DayResultRow> races, List<DayPlaceRow> places, List<DividendRow> dividends) {}

    /** The recent flucs a card shows per runner, oldest first. */
    static final int FLUCS = 24;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate snapshot;

    RaceRepository(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.snapshot = new TransactionTemplate(transactions);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /** The day's races, grouped by meeting: earliest meeting first, then by race number. */
    List<MeetingRaceRow> meetings(LocalDate day) {
        return jdbc.query(
                """
                SELECT m.meeting_id, v.name::text, v.state, m.meet_date, m.category::text,
                       m.track_condition, m.weather,
                       min(r.start_time) OVER (PARTITION BY m.meeting_id) AS first_start,
                       r.race_id, r.race_number, r.name, r.start_time, r.status::text, r.distance,
                       r.race_class,
                       (SELECT count(*) FROM arion.selection s WHERE s.race_id = r.race_id),
                       w.number, w.horse
                FROM arion.meeting m
                JOIN arion.venue v USING (venue_id)
                JOIN arion.race r USING (meeting_id)
                LEFT JOIN LATERAL (
                  SELECT ru.number, h.name::text AS horse
                  FROM arion.result_place rp
                  JOIN arion.runner ru USING (runner_id)
                  JOIN arion.horse h USING (horse_id)
                  WHERE rp.race_id = r.race_id AND rp.position = 1
                    AND rp.revision = (SELECT max(revision) FROM arion.result x
                                       WHERE x.race_id = r.race_id)
                  LIMIT 1) w ON true
                WHERE m.meet_date = ?
                ORDER BY first_start, v.name, m.meeting_id, r.race_number
                """,
                (rs, i) ->
                        new MeetingRaceRow(
                                uuid(rs, 1),
                                rs.getString(2),
                                rs.getString(3),
                                rs.getObject(4, LocalDate.class),
                                rs.getString(5),
                                rs.getString(6),
                                rs.getString(7),
                                instant(rs, 8),
                                uuid(rs, 9),
                                rs.getInt(10),
                                rs.getString(11),
                                instant(rs, 12),
                                rs.getString(13),
                                rs.getInt(14),
                                rs.getString(15),
                                rs.getLong(16),
                                integer(rs, 17),
                                rs.getString(18)),
                day);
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
                RaceRepository::dividend,
                raceId);
    }

    /** The day's published selections in race order, with their settlement. */
    List<DaySelectionRow> selections(LocalDate day) {
        return jdbc.query(
                """
                SELECT s.selection_id, r.race_id, v.name::text, r.race_number, r.start_time,
                       r.status::text, s.kind::text, s.runner_id, ru.number, h.name::text,
                       s.confidence::text, s.price, p.win, s.probability, s.rationale,
                       s.published_at, st.outcome::text, st.units
                FROM arion.meeting m
                JOIN arion.venue v USING (venue_id)
                JOIN arion.race r USING (meeting_id)
                JOIN arion.selection s USING (race_id)
                JOIN arion.runner ru ON ru.runner_id = s.runner_id
                JOIN arion.horse h ON h.horse_id = ru.horse_id
                LEFT JOIN arion.runner_price p ON p.runner_id = s.runner_id
                LEFT JOIN arion.selection_settlement st USING (selection_id)
                WHERE m.meet_date = ?
                ORDER BY r.start_time, r.race_id, s.kind
                """,
                (rs, i) ->
                        new DaySelectionRow(
                                rs.getLong(1),
                                uuid(rs, 2),
                                rs.getString(3),
                                rs.getInt(4),
                                instant(rs, 5),
                                rs.getString(6),
                                rs.getString(7),
                                uuid(rs, 8),
                                rs.getInt(9),
                                rs.getString(10),
                                rs.getString(11),
                                rs.getBigDecimal(12),
                                rs.getBigDecimal(13),
                                rs.getBigDecimal(14),
                                rs.getString(15),
                                instant(rs, 16),
                                rs.getString(17),
                                rs.getBigDecimal(18)),
                day);
    }

    /**
     * The day's results at their latest revision: the races, their first four placegetters and
     * their dividends, three statements for the whole day.
     */
    DayResults results(LocalDate day) {
        return snapshot.execute(
                status ->
                        new DayResults(
                                jdbc.query(
                                        """
                                        SELECT r.race_id, v.name::text, r.race_number, r.name,
                                               r.start_time, res.status::text, res.revision,
                                               res.recorded_at
                                        FROM arion.meeting m
                                        JOIN arion.venue v USING (venue_id)
                                        JOIN arion.race r USING (meeting_id)
                                        JOIN arion.latest_result res USING (race_id)
                                        WHERE m.meet_date = ?
                                        ORDER BY r.start_time, r.race_id
                                        """,
                                        (rs, i) ->
                                                new DayResultRow(
                                                        uuid(rs, 1),
                                                        rs.getString(2),
                                                        rs.getInt(3),
                                                        rs.getString(4),
                                                        instant(rs, 5),
                                                        rs.getString(6),
                                                        rs.getInt(7),
                                                        instant(rs, 8)),
                                        day),
                                jdbc.query(
                                        """
                                        SELECT rp.race_id, rp.position, rp.margin, rp.runner_id,
                                               ru.number, h.name::text, j.name::text, pr.win
                                        FROM arion.meeting m
                                        JOIN arion.race r USING (meeting_id)
                                        JOIN arion.latest_result res USING (race_id)
                                        JOIN arion.result_place rp
                                          ON rp.race_id = r.race_id AND rp.revision = res.revision
                                        JOIN arion.runner ru ON ru.runner_id = rp.runner_id
                                        JOIN arion.horse h ON h.horse_id = ru.horse_id
                                        LEFT JOIN arion.jockey j ON j.jockey_id = ru.jockey_id
                                        LEFT JOIN arion.runner_price pr
                                          ON pr.runner_id = rp.runner_id
                                        WHERE m.meet_date = ? AND rp.position <= 4
                                        ORDER BY rp.race_id, rp.position
                                        """,
                                        (rs, i) ->
                                                new DayPlaceRow(
                                                        uuid(rs, 1),
                                                        rs.getInt(2),
                                                        rs.getBigDecimal(3),
                                                        uuid(rs, 4),
                                                        rs.getInt(5),
                                                        rs.getString(6),
                                                        rs.getString(7),
                                                        rs.getBigDecimal(8)),
                                        day),
                                jdbc.query(
                                        """
                                        SELECT d.race_id, d.product, d.tote, d.positions,
                                               d.dividend
                                        FROM arion.meeting m
                                        JOIN arion.race r USING (meeting_id)
                                        JOIN arion.dividend d USING (race_id)
                                        WHERE m.meet_date = ?
                                        ORDER BY d.race_id, d.product, d.tote, d.positions
                                        """,
                                        RaceRepository::dividend,
                                        day)));
    }

    private static DividendRow dividend(ResultSet rs, int i) throws SQLException {
        return new DividendRow(
                uuid(rs, 1),
                rs.getString(2),
                rs.getString(3),
                rs.getString(4),
                rs.getBigDecimal(5));
    }

    private static UUID uuid(ResultSet rs, int col) throws SQLException {
        return rs.getObject(col, UUID.class);
    }

    private static Integer integer(ResultSet rs, int col) throws SQLException {
        return rs.getObject(col, Integer.class);
    }

    private static Instant instant(ResultSet rs, int col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    private static List<String> strings(Array array) throws SQLException {
        if (array == null) return List.of();
        try {
            return List.of((String[]) array.getArray());
        } finally {
            array.free();
        }
    }
}
