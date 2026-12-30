package au.arion.selection;

import au.arion.analysis.Engine;
import au.arion.analysis.Inputs;
import au.arion.analysis.Inputs.Record;
import au.arion.analysis.Inputs.Run;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Loads engine inputs as they stood at the cutoff, and persists decisions and settlements. */
@Repository
public class SelectionRepository {
    private static final int RUNS_PER_HORSE = 12;
    private static final Pattern FIRST_POSITION = Pattern.compile("^\\s*(\\d{1,2})");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ObjectMapper mapper;

    public SelectionRepository(JdbcTemplate jdbc, TransactionTemplate tx, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.mapper = mapper;
    }

    /** Races inside the selection window that have never been assessed, soonest first. */
    public List<UUID> due(Instant now, long leadMinutes, long minMinutes) {
        return jdbc.query(
                """
                SELECT r.race_id FROM arion.race r
                WHERE r.status = 'open'
                  AND r.start_time BETWEEN ?::timestamptz + make_interval(mins => ?)
                                       AND ?::timestamptz + make_interval(mins => ?)
                  AND NOT EXISTS (SELECT 1 FROM arion.selection_run s WHERE s.race_id = r.race_id)
                ORDER BY r.start_time
                """,
                (rs, i) -> rs.getObject(1, UUID.class),
                Timestamp.from(now),
                (int) minMinutes,
                Timestamp.from(now),
                (int) leadMinutes);
    }

    /** Everything known about the race; past runs strictly before race day. */
    public Optional<Inputs.Race> load(UUID raceId) {
        var head =
                jdbc.query(
                        """
                        SELECT r.race_id, m.meet_date, r.start_time, r.distance, r.race_class, r.name,
                               coalesce(r.track_condition, m.track_condition), v.name::text, r.positions_paid
                        FROM arion.race r JOIN arion.meeting m USING (meeting_id) JOIN arion.venue v USING (venue_id)
                        WHERE r.race_id = ?
                        """,
                        (rs, i) ->
                                new Object[] {
                                    rs.getObject(1, UUID.class),
                                    rs.getDate(2).toLocalDate(),
                                    rs.getTimestamp(3).toInstant(),
                                    rs.getInt(4),
                                    rs.getString(5),
                                    rs.getString(6),
                                    rs.getString(7),
                                    rs.getString(8)
                                },
                        raceId);
        if (head.isEmpty()) return Optional.empty();
        var h = head.get(0);
        var day = (java.time.LocalDate) h[1];

        var stats = new HashMap<UUID, Map<String, Record>>();
        jdbc.query(
                """
                SELECT s.runner_id, s.stat_type, s.starts, s.wins, s.wins + s.seconds + s.thirds
                FROM arion.runner_stat s JOIN arion.runner u USING (runner_id) WHERE u.race_id = ?
                """,
                rs -> {
                    stats.computeIfAbsent(rs.getObject(1, UUID.class), k -> new HashMap<>())
                            .put(
                                    rs.getString(2),
                                    new Record(rs.getInt(3), rs.getInt(4), rs.getInt(5)));
                },
                raceId);

        var runs = new HashMap<Long, List<Run>>();
        jdbc.query(
                """
                SELECT p.horse_id, p.run_date, p.track, p.distance, p.race_class, p.track_condition, p.finish,
                       p.starters, p.margin, p.weight, p.in_run, p.trial, p.speed_figure
                FROM arion.runner u
                CROSS JOIN LATERAL (
                  SELECT * FROM arion.past_run p WHERE p.horse_id = u.horse_id AND p.run_date < ?
                  ORDER BY p.run_date DESC LIMIT ?) p
                WHERE u.race_id = ?
                ORDER BY p.horse_id, p.run_date DESC
                """,
                rs -> {
                    runs.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>())
                            .add(
                                    new Run(
                                            rs.getDate(2).toLocalDate(),
                                            rs.getString(3),
                                            rs.getInt(4),
                                            rs.getString(5),
                                            rs.getString(6),
                                            (Integer) rs.getObject(7, Integer.class),
                                            (Integer) rs.getObject(8, Integer.class),
                                            dbl(rs, 9),
                                            dbl(rs, 10),
                                            settled(rs.getString(11)),
                                            rs.getBoolean(12),
                                            dbl(rs, 13)));
                },
                day,
                RUNS_PER_HORSE,
                raceId);

        var runners =
                jdbc.query(
                        """
                        SELECT u.runner_id, u.number, h.name::text, u.scratched_at IS NOT NULL, u.barrier, u.weight,
                               u.claim, p.win, p.open_win, u.early_speed, u.settle_lengths,
                               u.jockey_starts, u.jockey_wins, u.jockey_places,
                               u.combo_starts, u.combo_wins, u.combo_places, u.horse_id
                        FROM arion.runner u JOIN arion.horse h USING (horse_id)
                        LEFT JOIN arion.runner_price p USING (runner_id)
                        WHERE u.race_id = ? ORDER BY u.number
                        """,
                        (rs, i) -> {
                            UUID id = rs.getObject(1, UUID.class);
                            return new Inputs.Runner(
                                    id,
                                    rs.getInt(2),
                                    rs.getString(3),
                                    rs.getBoolean(4),
                                    rs.getObject(5, Integer.class),
                                    dbl(rs, 6),
                                    dbl(rs, 7),
                                    dbl(rs, 8),
                                    dbl(rs, 9),
                                    rs.getObject(10, Integer.class),
                                    dbl(rs, 11),
                                    record(rs, 12),
                                    record(rs, 15),
                                    stats.getOrDefault(id, Map.of()),
                                    runs.getOrDefault(rs.getLong(18), List.of()));
                        },
                        raceId);
        return Optional.of(
                new Inputs.Race(
                        (UUID) h[0],
                        day,
                        (Instant) h[2],
                        (int) h[3],
                        (String) h[4],
                        (String) h[5],
                        (String) h[6],
                        (String) h[7],
                        runners));
    }

    public int placesPaid(UUID raceId, int fieldSize) {
        Integer paid =
                jdbc.queryForObject(
                        "SELECT positions_paid FROM arion.race WHERE race_id = ?",
                        Integer.class,
                        raceId);
        if (paid != null && paid > 0) return paid;
        return fieldSize <= 4 ? 1 : fieldSize <= 7 ? 2 : 3;
    }

    /**
     * Writes the run, every rule outcome and assessment, and the selections, atomically. With
     * {@code publish} false (backfill) the selections are not written, so the published record only
     * ever holds picks made before the race.
     */
    public long save(
            UUID raceId,
            Instant cutoff,
            ModelClient.Scores model,
            Engine.Decision d,
            boolean publish) {
        return tx.execute(
                s -> {
                    Long runId =
                            jdbc.queryForObject(
                                    """
                                    INSERT INTO arion.selection_run(race_id, cutoff_at, engine_version, model_version, model_mode)
                                    VALUES (?,?,?,?,?) RETURNING run_id
                                    """,
                                    Long.class,
                                    raceId,
                                    Timestamp.from(cutoff),
                                    Engine.VERSION,
                                    model.version(),
                                    model.mode());
                    jdbc.batchUpdate(
                            "INSERT INTO arion.rule_outcome(run_id, rule, runner_id, score, reason) VALUES (?,?,?,?,?)",
                            d.outcomes().stream()
                                    .map(
                                            o ->
                                                    new Object[] {
                                                        runId,
                                                        o.rule(),
                                                        o.runner(),
                                                        num(o.score(), 3),
                                                        o.reason()
                                                    })
                                    .toList());
                    jdbc.batchUpdate(
                            """
                            INSERT INTO arion.runner_assessment(run_id, runner_id, rating, rules_prob, ml_prob, market_prob,
                              final_prob, edge, consensus, features)
                            VALUES (?,?,?,?,?,?,?,?,?,?::jsonb)
                            """,
                            d.assessments().stream()
                                    .map(
                                            a ->
                                                    new Object[] {
                                                        runId,
                                                        a.runner(),
                                                        num(a.rating(), 3),
                                                        num(a.rulesProb(), 5),
                                                        num(
                                                                a.mlProb() != null
                                                                        ? a.mlProb()
                                                                        : model.probs()
                                                                                .get(a.runner()),
                                                                5),
                                                        num(a.marketProb(), 5),
                                                        num(a.finalProb(), 5),
                                                        num(a.edge(), 4),
                                                        a.consensus(),
                                                        mapper.writeValueAsString(features(a))
                                                    })
                                    .toList());
                    if (publish) {
                        jdbc.batchUpdate(
                                """
                                INSERT INTO arion.selection(race_id, run_id, kind, runner_id, confidence, price, probability, rationale)
                                VALUES (?,?,?::arion.selection_kind,?,?::arion.confidence,?,?,?)
                                """,
                                d.picks().stream()
                                        .map(
                                                p ->
                                                        new Object[] {
                                                            raceId,
                                                            runId,
                                                            p.kind().db(),
                                                            p.runner(),
                                                            p.confidence().db(),
                                                            p.price() == null || p.price() <= 1
                                                                    ? null
                                                                    : num(p.price(), 2),
                                                            num(p.probability(), 5),
                                                            p.rationale()
                                                        })
                                        .toList());
                    }
                    return runId;
                });
    }

    /** The features the model trains on: the engine's z-scores plus the market and rules view. */
    static Map<String, Object> features(Engine.Assessment a) {
        var f = new LinkedHashMap<String, Object>(a.features());
        f.put("rating", a.rating());
        f.put("rules_prob", a.rulesProb());
        f.put("market_prob", a.marketProb());
        return f;
    }

    /**
     * Settles a finished race's selections at one unit a bet; each way is a unit on each leg, the
     * place leg at a quarter of the win odds. Abandoned races and scratched runners are void.
     */
    public int settle(UUID raceId) {
        return jdbc.update(
                """
                INSERT INTO arion.selection_settlement(selection_id, revision, outcome, units)
                SELECT s.selection_id, coalesce(lr.revision, 0), o.outcome,
                  CASE o.outcome
                    WHEN 'void' THEN 0
                    WHEN 'won' THEN CASE WHEN s.kind = 'each_way'
                                         THEN (s.price - 1) + (s.price - 1) / 4 ELSE s.price - 1 END
                    WHEN 'placed' THEN (s.price - 1) / 4 - 1
                    ELSE CASE WHEN s.kind = 'each_way' THEN -2 ELSE -1 END
                  END
                FROM arion.selection s
                JOIN arion.race r USING (race_id)
                JOIN arion.runner u ON u.runner_id = s.runner_id
                LEFT JOIN arion.latest_result lr ON lr.race_id = s.race_id
                LEFT JOIN arion.result_place p
                  ON p.race_id = lr.race_id AND p.revision = lr.revision AND p.runner_id = s.runner_id
                CROSS JOIN LATERAL (SELECT CASE
                    WHEN r.status = 'abandoned' OR u.scratched_at IS NOT NULL OR s.price IS NULL THEN 'void'
                    WHEN p.position = 1 THEN 'won'
                    WHEN s.kind = 'each_way' AND p.position <= coalesce(r.positions_paid, 3) THEN 'placed'
                    ELSE 'lost' END AS outcome) o
                WHERE s.race_id = ?
                  AND (r.status = 'abandoned' OR (r.status = 'final' AND lr.status = 'final'))
                ON CONFLICT (selection_id) DO NOTHING
                """,
                raceId);
    }

    static Integer settled(String inRun) {
        if (inRun == null) return null;
        var m = FIRST_POSITION.matcher(inRun);
        return m.find() ? Integer.parseInt(m.group(1)) : null;
    }

    private static Record record(ResultSet rs, int col) throws SQLException {
        Integer starts = rs.getObject(col, Integer.class);
        if (starts == null) return null;
        return new Record(starts, rs.getInt(col + 1), rs.getInt(col + 2));
    }

    private static Double dbl(ResultSet rs, int col) throws SQLException {
        var v = rs.getBigDecimal(col);
        return v == null ? null : v.doubleValue();
    }

    private static BigDecimal num(Double v, int scale) {
        return v == null || v.isNaN() || v.isInfinite()
                ? null
                : BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP);
    }
}
