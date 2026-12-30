package au.arion.alerts;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The client's alert inbox: newest first, paged by id, with an unread count. */
@Repository
class InboxRepository {
    record Row(Alert alert, boolean read) {}

    /** {@code next} is the id to page from, or null when this was the last page. */
    record Page(long unread, List<Row> rows, Long next) {}

    private final JdbcTemplate jdbc;

    InboxRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** A page of alerts older than {@code before} (0 for the newest). */
    Page page(long userId, long before, int limit) {
        int size = Math.max(1, Math.min(AlertDto.MAX_PAGE, limit));
        List<Row> rows =
                jdbc.query(
                        """
                        SELECT alert_id, user_id, kind, race_id, runner_id, title, body, created_at,
                               read_at IS NOT NULL
                        FROM arion.alert
                        WHERE user_id = ? AND (? = 0 OR alert_id < ?)
                        ORDER BY alert_id DESC LIMIT ?
                        """,
                        (rs, i) -> new Row(AlertRepository.alert(rs, i), rs.getBoolean(9)),
                        userId,
                        before,
                        before,
                        size);
        Long next = rows.size() == size ? rows.get(rows.size() - 1).alert().id() : null;
        return new Page(unread(userId), rows, next);
    }

    /** Marks the given alerts, or all up to and including {@code upTo}, read. Returns unread. */
    long markRead(long userId, List<Long> ids, Long upTo) {
        if (ids != null && !ids.isEmpty()) {
            jdbc.update(
                    """
                    UPDATE arion.alert SET read_at = now()
                    WHERE user_id = ? AND alert_id = ANY(?) AND read_at IS NULL
                    """,
                    userId,
                    ids.toArray(Long[]::new));
        }
        if (upTo != null) {
            jdbc.update(
                    """
                    UPDATE arion.alert SET read_at = now()
                    WHERE user_id = ? AND alert_id <= ? AND read_at IS NULL
                    """,
                    userId,
                    upTo);
        }
        return unread(userId);
    }

    /** On the partial index of unread alerts. */
    long unread(long userId) {
        Long unread =
                jdbc.queryForObject(
                        "SELECT count(*) FROM arion.alert WHERE user_id = ? AND read_at IS NULL",
                        Long.class,
                        userId);
        return unread == null ? 0 : unread;
    }
}
