package au.arion.admin;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** What the health document is made of; {@link AdminMapper} decides what is degraded. */
@Repository
class HealthRepository {

    record FeedRow(
            String source, long calls, long failures, Integer p50, Integer p95, Instant lastOk) {}

    record JobRow(
            String job,
            String key,
            String status,
            String detail,
            Instant startedAt,
            Instant updatedAt) {}

    record ModelRow(
            String version, String status, int races, JsonNode metrics, Instant trainedAt) {}

    record Counts(
            Instant checkedAt,
            long stalled,
            long upcoming24h,
            Instant nextStart,
            long eventLag,
            long selections24h,
            Instant lastSelection,
            long pushSubscriptions,
            long pushBacklog,
            long clients) {}

    record Snapshot(
            Counts counts,
            List<FeedRow> feed,
            List<JobRow> jobs,
            Map<String, Long> cursors,
            List<ModelRow> models) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    HealthRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    Snapshot snapshot() {
        return new Snapshot(counts(), feed(), jobs(), cursors(), models());
    }

    private Counts counts() {
        return jdbc.queryForObject(
                """
                SELECT now(),
                  (SELECT count(*) FROM arion.race
                   WHERE status IN ('open', 'closed', 'interim')
                     AND start_time BETWEEN now() - interval '1 day' AND now() - interval '20 minutes'),
                  (SELECT count(*) FROM arion.race
                   WHERE status = 'open' AND start_time BETWEEN now() AND now() + interval '1 day'),
                  (SELECT min(start_time) FROM arion.race WHERE status = 'open' AND start_time > now()),
                  coalesce((SELECT max(event_id) FROM arion.domain_event), 0)
                    - coalesce((SELECT event_id FROM arion.event_cursor WHERE consumer = 'stream'), 0),
                  (SELECT count(*) FROM arion.selection WHERE published_at > now() - interval '1 day'),
                  (SELECT max(published_at) FROM arion.selection),
                  (SELECT count(*) FROM arion.push_subscription),
                  (SELECT count(*) FROM arion.alert
                   WHERE pushed_at IS NULL AND created_at > now() - interval '10 minutes'),
                  (SELECT count(*) FROM arion.app_user)
                """,
                (rs, i) ->
                        new Counts(
                                instant(rs, 1),
                                rs.getLong(2),
                                rs.getLong(3),
                                instant(rs, 4),
                                rs.getLong(5),
                                rs.getLong(6),
                                instant(rs, 7),
                                rs.getLong(8),
                                rs.getLong(9),
                                rs.getLong(10)));
    }

    /** The last hour of feed calls, by source. */
    private List<FeedRow> feed() {
        return jdbc.query(
                """
                SELECT source, count(*),
                       count(*) FILTER (WHERE status = 0 OR status >= 400),
                       percentile_disc(0.5) WITHIN GROUP (ORDER BY millis),
                       percentile_disc(0.95) WITHIN GROUP (ORDER BY millis),
                       max(fetched_at) FILTER (WHERE status BETWEEN 200 AND 299)
                FROM arion.fetch_log WHERE fetched_at > now() - interval '1 hour'
                GROUP BY source ORDER BY source
                """,
                (rs, i) ->
                        new FeedRow(
                                rs.getString(1),
                                rs.getLong(2),
                                rs.getLong(3),
                                rs.getObject(4, Integer.class),
                                rs.getObject(5, Integer.class),
                                instant(rs, 6)));
    }

    /** Jobs not done, and any that changed in the last day; the 20 most recent. */
    private List<JobRow> jobs() {
        return jdbc.query(
                """
                SELECT job, job_key, status, detail, started_at, updated_at FROM arion.job_run
                WHERE status <> 'done' OR updated_at > now() - interval '1 day'
                ORDER BY updated_at DESC LIMIT 20
                """,
                (rs, i) ->
                        new JobRow(
                                rs.getString(1),
                                rs.getString(2),
                                rs.getString(3),
                                rs.getString(4),
                                instant(rs, 5),
                                instant(rs, 6)));
    }

    private Map<String, Long> cursors() {
        var out = new LinkedHashMap<String, Long>();
        jdbc.query(
                "SELECT consumer, event_id FROM arion.event_cursor ORDER BY consumer",
                rs -> {
                    out.put(rs.getString(1), rs.getLong(2));
                });
        return out;
    }

    /** The five newest models still in use. */
    private List<ModelRow> models() {
        return jdbc.query(
                """
                SELECT version, status, races, metrics::text, trained_at FROM arion.ml_model
                WHERE status <> 'retired' ORDER BY trained_at DESC LIMIT 5
                """,
                (rs, i) ->
                        new ModelRow(
                                rs.getString(1),
                                rs.getString(2),
                                rs.getInt(3),
                                json.readTree(rs.getString(4)),
                                instant(rs, 5)));
    }

    private static Instant instant(ResultSet rs, int col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }
}
