package au.arion.jobs;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** What the schedules need to know: which races to load or poll, and the job log. */
@Repository
class JobRepository {
    record PendingRace(UUID raceId, LocalDate day) {}

    /** A race inside the polling window; {@code settledAt} is when it became final or abandoned. */
    record PollRow(UUID raceId, Instant start, String status, Instant settledAt) {}

    private final JdbcTemplate jdbc;

    JobRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Open races on these days whose form guide has not been loaded, soonest first. */
    List<PendingRace> withoutForm(LocalDate from, LocalDate to) {
        return jdbc.query(
                """
                SELECT r.race_id, m.meet_date FROM arion.race r JOIN arion.meeting m USING (meeting_id)
                WHERE m.meet_date BETWEEN ? AND ? AND r.status = 'open' AND r.form_loaded_at IS NULL
                ORDER BY r.start_time
                """,
                (rs, i) ->
                        new PendingRace(rs.getObject(1, UUID.class), rs.getDate(2).toLocalDate()),
                from,
                to);
    }

    /**
     * Races that may need a poll: from six hours before now to 30 hours ahead, until final, then
     * for 30 minutes more to catch protests and late dividends. One indexed query a tick.
     */
    List<PollRow> pollWindow(Instant now) {
        Timestamp t = Timestamp.from(now);
        return jdbc.query(
                """
                SELECT r.race_id, r.start_time, r.status::text,
                       CASE WHEN r.status = 'abandoned' THEN r.updated_at ELSE lr.recorded_at END
                FROM arion.race r LEFT JOIN arion.latest_result lr USING (race_id)
                WHERE r.start_time BETWEEN ?::timestamptz - interval '6 hours' AND ?::timestamptz + interval '30 hours'
                  AND (r.status IN ('open', 'closed', 'interim')
                       OR (r.status = 'final' AND lr.recorded_at > ?::timestamptz - interval '30 minutes')
                       OR (r.status = 'abandoned' AND r.updated_at > ?::timestamptz - interval '30 minutes'))
                """,
                (rs, i) -> {
                    var settled = rs.getTimestamp(4);
                    return new PollRow(
                            rs.getObject(1, UUID.class),
                            rs.getTimestamp(2).toInstant(),
                            rs.getString(3),
                            settled == null ? null : settled.toInstant());
                },
                t,
                t,
                t,
                t);
    }

    /** The race day, when the race's form guide has not been loaded yet. */
    Optional<LocalDate> dayWithoutForm(UUID raceId) {
        return jdbc
                .query(
                        """
                        SELECT m.meet_date FROM arion.race r JOIN arion.meeting m USING (meeting_id)
                        WHERE r.race_id = ? AND r.form_loaded_at IS NULL
                        """,
                        (rs, i) -> rs.getDate(1).toLocalDate(),
                        raceId)
                .stream()
                .findFirst();
    }

    /** The day's races that were never assessed, in start order. */
    List<UUID> unassessed(LocalDate day) {
        return jdbc.query(
                """
                SELECT r.race_id FROM arion.race r JOIN arion.meeting m USING (meeting_id)
                WHERE m.meet_date = ?
                  AND NOT EXISTS (SELECT 1 FROM arion.selection_run s WHERE s.race_id = r.race_id)
                ORDER BY r.start_time
                """,
                (rs, i) -> rs.getObject(1, UUID.class),
                day);
    }

    boolean done(String job, String key) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject(
                        """
                        SELECT EXISTS (SELECT 1 FROM arion.job_run
                                       WHERE job = ? AND job_key = ? AND status = 'done')
                        """,
                        Boolean.class,
                        job,
                        key));
    }

    /** Records a job's state; a rerun of the same key updates its row. */
    void mark(String job, String key, String status, String detail) {
        jdbc.update(
                """
                INSERT INTO arion.job_run(job, job_key, status, detail) VALUES (?,?,?,?)
                ON CONFLICT (job, job_key) DO UPDATE SET status = EXCLUDED.status, detail = EXCLUDED.detail,
                  updated_at = clock_timestamp()
                """,
                job,
                key,
                status,
                detail);
    }
}
