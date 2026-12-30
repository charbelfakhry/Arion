package au.arion.alerts;

import au.arion.alerts.AlertText.Draft;
import au.arion.alerts.AlertText.Follow;
import au.arion.alerts.AlertText.Trigger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** SQL for alert fan-out. Every lookup starts from the {@code blackbook_subject} index. */
@Repository
class AlertRepository {
    private final JdbcTemplate jdbc;

    AlertRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final String FOLLOWS =
            """
            SELECT DISTINCT ON (b.user_id, ru.runner_id)
                   b.user_id, b.subject_type::text, ru.race_id, ru.runner_id, ru.number,
                   h.name::text, j.name::text, t.name::text, r.race_number, v.name::text,
                   r.start_time, rp.win, rp.open_win
            FROM arion.runner ru
            JOIN arion.race r ON r.race_id = ru.race_id
            JOIN arion.meeting m ON m.meeting_id = r.meeting_id
            JOIN arion.venue v ON v.venue_id = m.venue_id
            JOIN arion.horse h ON h.horse_id = ru.horse_id
            LEFT JOIN arion.jockey j ON j.jockey_id = ru.jockey_id
            LEFT JOIN arion.trainer t ON t.trainer_id = ru.trainer_id
            LEFT JOIN arion.runner_price rp ON rp.runner_id = ru.runner_id
            JOIN arion.blackbook_entry b
              ON (b.subject_type = 'horse' AND b.subject_id = ru.horse_id)
              OR (b.subject_type = 'jockey' AND b.subject_id = ru.jockey_id)
              OR (b.subject_type = 'trainer' AND b.subject_id = ru.trainer_id)
            WHERE %s AND b.%s
            ORDER BY b.user_id, ru.runner_id, b.subject_type
            """;

    /** Of these runners, the ones anybody follows (through the horse, jockey or trainer). */
    Set<UUID> followed(Collection<UUID> runners) {
        if (runners.isEmpty()) return Set.of();
        return new HashSet<>(
                jdbc.queryForList(
                        """
                        SELECT ru.runner_id FROM arion.runner ru
                        WHERE ru.runner_id = ANY(?::uuid[]) AND EXISTS (
                          SELECT 1 FROM arion.blackbook_entry b
                          WHERE (b.subject_type = 'horse' AND b.subject_id = ru.horse_id)
                             OR (b.subject_type = 'jockey' AND b.subject_id = ru.jockey_id)
                             OR (b.subject_type = 'trainer' AND b.subject_id = ru.trainer_id))
                        """,
                        UUID.class,
                        (Object) runners.stream().map(UUID::toString).toArray(String[]::new)));
    }

    /** Followers of one runner who want this trigger, one row per user (horse first). */
    List<Follow> followersOfRunner(UUID runnerId, Trigger t) {
        return jdbc.query(
                FOLLOWS.formatted("ru.runner_id = ?", t.flag), AlertRepository::follow, runnerId);
    }

    /** Followers of every runner still in a race, one row per user and runner. */
    List<Follow> followersInRace(UUID raceId, Trigger t) {
        return jdbc.query(
                FOLLOWS.formatted("ru.race_id = ? AND ru.scratched_at IS NULL", t.flag),
                AlertRepository::follow,
                raceId);
    }

    private static Follow follow(ResultSet rs, int i) throws SQLException {
        return new Follow(
                rs.getLong(1),
                rs.getString(2),
                rs.getObject(3, UUID.class),
                rs.getObject(4, UUID.class),
                rs.getInt(5),
                rs.getString(6),
                rs.getString(7),
                rs.getString(8),
                rs.getInt(9),
                rs.getString(10),
                rs.getTimestamp(11).toInstant(),
                rs.getBigDecimal(12),
                rs.getBigDecimal(13));
    }

    /** Inserts in one statement; duplicates (same user and key) are skipped, not returned. */
    List<Alert> insert(List<Draft> drafts) {
        if (drafts.isEmpty()) return List.of();
        int n = drafts.size();
        var users = new Long[n];
        var kinds = new String[n];
        var races = new String[n];
        var runners = new String[n];
        var titles = new String[n];
        var bodies = new String[n];
        var keys = new String[n];
        for (int i = 0; i < n; i++) {
            Draft d = drafts.get(i);
            users[i] = d.userId();
            kinds[i] = d.kind();
            races[i] = d.raceId() == null ? null : d.raceId().toString();
            runners[i] = d.runnerId() == null ? null : d.runnerId().toString();
            titles[i] = d.title();
            bodies[i] = d.body();
            keys[i] = d.dedupeKey();
        }
        return jdbc.query(
                """
                INSERT INTO arion.alert(user_id, kind, race_id, runner_id, title, body, dedupe_key)
                SELECT * FROM unnest(?::bigint[], ?::text[], ?::uuid[], ?::uuid[], ?::text[],
                                     ?::text[], ?::text[])
                ON CONFLICT (user_id, dedupe_key) DO NOTHING
                RETURNING alert_id, user_id, kind, race_id, runner_id, title, body, created_at
                """,
                AlertRepository::alert,
                users,
                kinds,
                races,
                runners,
                titles,
                bodies,
                keys);
    }

    record Pick(String horse, int number, int raceNumber, String venue, Instant start) {}

    Optional<Pick> pick(UUID runnerId) {
        return jdbc
                .query(
                        """
                        SELECT h.name::text, ru.number, r.race_number, v.name::text, r.start_time
                        FROM arion.runner ru
                        JOIN arion.race r ON r.race_id = ru.race_id
                        JOIN arion.meeting m ON m.meeting_id = r.meeting_id
                        JOIN arion.venue v ON v.venue_id = m.venue_id
                        JOIN arion.horse h ON h.horse_id = ru.horse_id
                        WHERE ru.runner_id = ?
                        """,
                        (rs, i) ->
                                new Pick(
                                        rs.getString(1),
                                        rs.getInt(2),
                                        rs.getInt(3),
                                        rs.getString(4),
                                        rs.getTimestamp(5).toInstant()),
                        runnerId)
                .stream()
                .findFirst();
    }

    /**
     * One alert per opted-in client, written in one statement. With {@code paywall} only clients
     * with a subscription in good standing get one (the same rule as {@code arion.is_premium}).
     */
    List<Alert> fanOutSelection(
            UUID raceId,
            UUID runnerId,
            String title,
            String body,
            String dedupeKey,
            boolean paywall) {
        return jdbc.query(
                """
                INSERT INTO arion.alert(user_id, kind, race_id, runner_id, title, body, dedupe_key)
                SELECT u.user_id, 'selection', ?, ?, ?, ?, ? FROM arion.app_user u
                WHERE u.notify_selections AND (NOT ?::boolean OR arion.is_premium(u.user_id))
                ON CONFLICT (user_id, dedupe_key) DO NOTHING
                RETURNING alert_id, user_id, kind, race_id, runner_id, title, body, created_at
                """,
                AlertRepository::alert,
                raceId,
                runnerId,
                title,
                body,
                dedupeKey,
                paywall);
    }

    static Alert alert(ResultSet rs, int i) throws SQLException {
        return new Alert(
                rs.getLong(1),
                rs.getLong(2),
                rs.getString(3),
                rs.getObject(4, UUID.class),
                rs.getObject(5, UUID.class),
                rs.getString(6),
                rs.getString(7),
                rs.getTimestamp(8).toInstant());
    }
}
