package au.arion.blackbook;

import au.arion.blackbook.BlackbookDto.Hit;
import au.arion.blackbook.BlackbookDto.HorseHit;
import au.arion.blackbook.BlackbookDto.JockeyHit;
import au.arion.blackbook.BlackbookDto.TrainerHit;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** A client's blackbook: the horses, jockeys and trainers they follow, and search to find them. */
@Repository
class BlackbookRepository {
    static final int MAX_ENTRIES = 500;
    static final int SEARCH_LIMIT = 20;

    enum Subject {
        HORSE,
        JOCKEY,
        TRAINER;

        String db() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Subject of(String value) {
            return valueOf(value.toUpperCase(Locale.ROOT));
        }
    }

    /** Alert switches to store; a null switch keeps its value (or takes its default on insert). */
    record Prefs(Boolean entry, Boolean scratch, Boolean firming, Boolean jump, Boolean result) {}

    /** An entry with its subject's name and the next open race it is in (null fields if none). */
    record EntryRow(
            long id,
            String type,
            long subjectId,
            String name,
            String note,
            boolean onEntry,
            boolean onScratch,
            boolean onFirming,
            boolean onJump,
            boolean onResult,
            Instant createdAt,
            UUID nextRaceId,
            String nextVenue,
            int nextRaceNumber,
            Instant nextStart,
            UUID nextRunnerId,
            int nextNumber,
            String nextHorse) {}

    sealed interface Added {}

    record Created(long id) implements Added {}

    record AlreadyFollowed() implements Added {}

    record Full() implements Added {}

    record UnknownSubject() implements Added {}

    private final JdbcTemplate jdbc;

    BlackbookRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final String ENTRIES =
            """
            SELECT b.entry_id, b.subject_type::text, b.subject_id,
                   coalesce(h.name, j.name, t.name)::text, b.note,
                   b.on_entry, b.on_scratch, b.on_firming, b.on_jump, b.on_result, b.created_at,
                   n.race_id, n.venue, n.race_number, n.start_time, n.runner_id, n.number, n.horse
            FROM arion.blackbook_entry b
            LEFT JOIN arion.horse h ON b.subject_type = 'horse' AND h.horse_id = b.subject_id
            LEFT JOIN arion.jockey j ON b.subject_type = 'jockey' AND j.jockey_id = b.subject_id
            LEFT JOIN arion.trainer t ON b.subject_type = 'trainer' AND t.trainer_id = b.subject_id
            LEFT JOIN LATERAL (
              SELECT r.race_id, v.name::text AS venue, r.race_number, r.start_time, ru.runner_id,
                     ru.number, rh.name::text AS horse
              FROM arion.runner ru
              JOIN arion.race r USING (race_id)
              JOIN arion.meeting m USING (meeting_id)
              JOIN arion.venue v USING (venue_id)
              JOIN arion.horse rh ON rh.horse_id = ru.horse_id
              WHERE ru.scratched_at IS NULL AND r.status = 'open' AND r.start_time > now()
                AND CASE b.subject_type WHEN 'horse' THEN ru.horse_id = b.subject_id
                                        WHEN 'jockey' THEN ru.jockey_id = b.subject_id
                                        ELSE ru.trainer_id = b.subject_id END
              ORDER BY r.start_time LIMIT 1) n ON true
            WHERE b.user_id = ?
            """;

    /** The client's entries by type, then name. */
    List<EntryRow> list(long userId) {
        return jdbc.query(
                ENTRIES + " ORDER BY b.subject_type, coalesce(h.name, j.name, t.name)",
                BlackbookRepository::entry,
                userId);
    }

    Optional<EntryRow> entry(long userId, long entryId) {
        return jdbc
                .query(ENTRIES + " AND b.entry_id = ?", BlackbookRepository::entry, userId, entryId)
                .stream()
                .findFirst();
    }

    private static EntryRow entry(ResultSet rs, int i) throws SQLException {
        return new EntryRow(
                rs.getLong(1),
                rs.getString(2),
                rs.getLong(3),
                rs.getString(4),
                rs.getString(5),
                rs.getBoolean(6),
                rs.getBoolean(7),
                rs.getBoolean(8),
                rs.getBoolean(9),
                rs.getBoolean(10),
                instant(rs, 11),
                rs.getObject(12, UUID.class),
                rs.getString(13),
                rs.getInt(14),
                instant(rs, 15),
                rs.getObject(16, UUID.class),
                rs.getInt(17),
                rs.getString(18));
    }

    /**
     * Name-prefix search, case-insensitive, on the {@code *_name_prefix} indexes. Horses carry
     * their breeding and next start to tell namesakes apart.
     */
    List<? extends Hit> search(long userId, Subject type, String prefix) {
        String like = escape(prefix.strip().toLowerCase(Locale.ROOT)) + "%";
        return switch (type) {
            case HORSE ->
                    jdbc.query(
                            """
                            SELECT * FROM (
                            SELECT h.horse_id, h.name::text, h.country, h.sex, h.sire, h.dam,
                                   (SELECT max(run_date) FROM arion.past_run pr
                                    WHERE pr.horse_id = h.horse_id),
                                   EXISTS (SELECT FROM arion.blackbook_entry b
                                           WHERE b.user_id = ? AND b.subject_type = 'horse'
                                             AND b.subject_id = h.horse_id)
                            FROM arion.horse h
                            WHERE lower(h.name::text) LIKE ? ESCAPE '\\'
                            ORDER BY lower(h.name::text) LIMIT ?) x
                            ORDER BY 2
                            """,
                            (rs, i) ->
                                    new HorseHit(
                                            rs.getLong(1),
                                            rs.getString(2),
                                            rs.getString(3),
                                            rs.getString(4),
                                            rs.getString(5),
                                            rs.getString(6),
                                            rs.getObject(7, LocalDate.class),
                                            rs.getBoolean(8)),
                            userId,
                            like,
                            SEARCH_LIMIT);
            case JOCKEY ->
                    jdbc.query(
                            """
                            SELECT * FROM (
                            SELECT j.jockey_id, j.name::text,
                                   EXISTS (SELECT FROM arion.blackbook_entry b
                                           WHERE b.user_id = ? AND b.subject_type = 'jockey'
                                             AND b.subject_id = j.jockey_id)
                            FROM arion.jockey j
                            WHERE lower(j.name::text) LIKE ? ESCAPE '\\'
                            ORDER BY lower(j.name::text) LIMIT ?) x
                            ORDER BY 2
                            """,
                            (rs, i) ->
                                    new JockeyHit(rs.getLong(1), rs.getString(2), rs.getBoolean(3)),
                            userId,
                            like,
                            SEARCH_LIMIT);
            case TRAINER ->
                    jdbc.query(
                            """
                            SELECT * FROM (
                            SELECT t.trainer_id, t.name::text, t.location,
                                   EXISTS (SELECT FROM arion.blackbook_entry b
                                           WHERE b.user_id = ? AND b.subject_type = 'trainer'
                                             AND b.subject_id = t.trainer_id)
                            FROM arion.trainer t
                            WHERE lower(t.name::text) LIKE ? ESCAPE '\\'
                            ORDER BY lower(t.name::text) LIMIT ?) x
                            ORDER BY 2
                            """,
                            (rs, i) ->
                                    new TrainerHit(
                                            rs.getLong(1),
                                            rs.getString(2),
                                            rs.getString(3),
                                            rs.getBoolean(4)),
                            userId,
                            like,
                            SEARCH_LIMIT);
        };
    }

    Added add(long userId, Subject type, long subjectId, String note, Prefs alerts) {
        List<Long> id;
        try {
            id =
                    jdbc.queryForList(
                            """
                            INSERT INTO arion.blackbook_entry(user_id, subject_type, subject_id, note,
                              on_entry, on_scratch, on_firming, on_jump, on_result)
                            SELECT ?, ?::arion.subject_type, ?, ?,
                                   coalesce(?, true), coalesce(?, true), coalesce(?, true),
                                   coalesce(?, false), coalesce(?, true)
                            WHERE (SELECT count(*) FROM arion.blackbook_entry WHERE user_id = ?) < ?
                            ON CONFLICT (user_id, subject_type, subject_id) DO NOTHING
                            RETURNING entry_id
                            """,
                            Long.class,
                            userId,
                            type.db(),
                            subjectId,
                            note(note),
                            alerts.entry(),
                            alerts.scratch(),
                            alerts.firming(),
                            alerts.jump(),
                            alerts.result(),
                            userId,
                            MAX_ENTRIES);
        } catch (DataIntegrityViolationException e) {
            return new UnknownSubject();
        }
        if (!id.isEmpty()) return new Created(id.get(0));
        Long existing =
                jdbc
                        .queryForList(
                                """
                                SELECT entry_id FROM arion.blackbook_entry
                                WHERE user_id = ? AND subject_type = ?::arion.subject_type
                                  AND subject_id = ?
                                """,
                                Long.class,
                                userId,
                                type.db(),
                                subjectId)
                        .stream()
                        .findFirst()
                        .orElse(null);
        return existing != null ? new AlreadyFollowed() : new Full();
    }

    /** Changes only what is given; a blank note clears it. False when not the client's entry. */
    boolean update(long userId, long entryId, String note, Prefs alerts) {
        return jdbc.update(
                        """
                        UPDATE arion.blackbook_entry SET
                          note = CASE WHEN ?::boolean THEN ? ELSE note END,
                          on_entry = coalesce(?, on_entry), on_scratch = coalesce(?, on_scratch),
                          on_firming = coalesce(?, on_firming), on_jump = coalesce(?, on_jump),
                          on_result = coalesce(?, on_result)
                        WHERE user_id = ? AND entry_id = ?
                        """,
                        note != null,
                        note(note),
                        alerts.entry(),
                        alerts.scratch(),
                        alerts.firming(),
                        alerts.jump(),
                        alerts.result(),
                        userId,
                        entryId)
                > 0;
    }

    boolean remove(long userId, long entryId) {
        return jdbc.update(
                        "DELETE FROM arion.blackbook_entry WHERE user_id = ? AND entry_id = ?",
                        userId,
                        entryId)
                > 0;
    }

    private static String note(String note) {
        if (note == null) return null;
        String n = note.strip();
        return n.isEmpty() ? null : n;
    }

    static String escape(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static Instant instant(ResultSet rs, int col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }
}
