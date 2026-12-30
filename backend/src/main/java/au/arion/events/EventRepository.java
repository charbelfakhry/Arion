package au.arion.events;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Every statement on {@code domain_event} and {@code event_cursor}. Reads for a reconnecting client
 * and pruning go through the pool. The stream's own statements take its dedicated connection,
 * because they must run on the session that holds {@code LISTEN arion_event}.
 */
@Repository
class EventRepository {
    /** Where a consumer left off ({@code saved} null if never), and the newest event. */
    record Position(Long saved, long latest) {}

    record Pruned(long events, long fetches) {}

    private static final String COLUMNS =
            "event_id, kind::text, race_id, runner_id, payload::text, created_at";

    private final JdbcTemplate jdbc;

    EventRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Up to {@code limit} events of these races after {@code after}, in order. */
    List<DomainEvent> forRaces(Collection<UUID> races, long after, int limit) {
        return jdbc.query(
                "SELECT "
                        + COLUMNS
                        + """
                         FROM arion.domain_event
                        WHERE race_id = ANY(?::uuid[]) AND event_id > ?
                        ORDER BY event_id LIMIT ?
                        """,
                (rs, i) -> event(rs),
                races.stream().map(UUID::toString).toArray(String[]::new),
                after,
                limit);
    }

    /** Deletes events and fetch logs past their retention, through {@code arion.prune}. */
    Pruned prune(int eventDays, int fetchDays) {
        return jdbc.queryForObject(
                "SELECT events, fetches FROM arion.prune(make_interval(days => ?),"
                        + " make_interval(days => ?))",
                (rs, i) -> new Pruned(rs.getLong(1), rs.getLong(2)),
                eventDays,
                fetchDays);
    }

    /** Readies the stream's session: autocommit, bounded statements, and LISTEN for new events. */
    static void listen(Connection c) throws SQLException {
        c.setAutoCommit(true);
        try (var s = c.createStatement()) {
            s.execute("SET statement_timeout = '5s'");
            s.execute("LISTEN arion_event");
        }
    }

    static Position position(Connection c, String consumer) throws SQLException {
        try (var ps =
                c.prepareStatement(
                        """
                        SELECT (SELECT event_id FROM arion.event_cursor WHERE consumer = ?),
                               (SELECT coalesce(max(event_id), 0) FROM arion.domain_event)
                        """)) {
            ps.setString(1, consumer);
            try (var rs = ps.executeQuery()) {
                rs.next();
                long saved = rs.getLong(1);
                Long cursor = rs.wasNull() ? null : saved;
                return new Position(cursor, rs.getLong(2));
            }
        }
    }

    /** Up to {@code limit} events after {@code after}, in commit order of their ids. */
    static List<DomainEvent> after(Connection c, long after, int limit) throws SQLException {
        try (var ps =
                c.prepareStatement(
                        "SELECT "
                                + COLUMNS
                                + " FROM arion.domain_event WHERE event_id > ?"
                                + " ORDER BY event_id LIMIT ?")) {
            ps.setLong(1, after);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                var out = new ArrayList<DomainEvent>();
                while (rs.next()) out.add(event(rs));
                return out;
            }
        }
    }

    static void saveCursor(Connection c, String consumer, long eventId) throws SQLException {
        try (var ps =
                c.prepareStatement(
                        """
                        INSERT INTO arion.event_cursor(consumer, event_id) VALUES (?, ?)
                        ON CONFLICT (consumer) DO UPDATE SET event_id = excluded.event_id
                        """)) {
            ps.setString(1, consumer);
            ps.setLong(2, eventId);
            ps.executeUpdate();
        }
    }

    private static DomainEvent event(ResultSet rs) throws SQLException {
        return new DomainEvent(
                rs.getLong(1),
                rs.getString(2),
                rs.getObject(3, UUID.class),
                rs.getObject(4, UUID.class),
                rs.getString(5),
                rs.getTimestamp(6).toInstant());
    }
}
