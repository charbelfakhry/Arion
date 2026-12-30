package au.arion.feed;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** One row per call to Ladbrokes, for the health page and rate checks; pruned nightly. */
@Repository
class FetchLogRepository {
    private final JdbcTemplate jdbc;

    FetchLogRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** {@code status} is 0 when no response arrived; {@code error} names what went wrong. */
    void record(String source, String target, int status, int millis, String error) {
        jdbc.update(
                "INSERT INTO arion.fetch_log(source, target, status, millis, error) VALUES (?,?,?,?,?)",
                source,
                target,
                status,
                millis,
                error);
    }
}
