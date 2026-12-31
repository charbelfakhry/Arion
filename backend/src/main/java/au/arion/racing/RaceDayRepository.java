package au.arion.racing;

import static au.arion.racing.RaceRows.instant;
import static au.arion.racing.RaceRows.integer;
import static au.arion.racing.RaceRows.uuid;

import au.arion.racing.RaceRows.DayPlaceRow;
import au.arion.racing.RaceRows.DayResultRow;
import au.arion.racing.RaceRows.DayResults;
import au.arion.racing.RaceRows.DaySelectionRow;
import au.arion.racing.RaceRows.MeetingRaceRow;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A race day, as flat rows: its meetings, published selections and results. Every statement filters
 * on the meeting date and none runs per row, so a whole day is a handful of queries.
 */
@Repository
class RaceDayRepository {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate snapshot;

    RaceDayRepository(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.snapshot = snapshot(transactions);
    }

    /** A read-only, repeatable-read transaction, so statements that make one answer agree. */
    static TransactionTemplate snapshot(PlatformTransactionManager transactions) {
        var t = new TransactionTemplate(transactions);
        t.setReadOnly(true);
        t.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return t;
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
                                        RaceRows::dividend,
                                        day)));
    }
}
