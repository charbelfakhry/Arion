package au.arion.accounts;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Client accounts and their sessions. */
@Repository
class UserRepository {
    record Credentials(long id, String passwordHash, Account.Role role) {}

    record UserRow(
            long id,
            String email,
            String displayName,
            Account.Role role,
            boolean notifySelections,
            Instant createdAt) {}

    private final JdbcTemplate jdbc;

    UserRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The new client's id, or empty when the email is taken. */
    Optional<Long> create(String email, String displayName, String passwordHash) {
        List<Long> id =
                jdbc.queryForList(
                        """
                        INSERT INTO arion.app_user(email, display_name, password_hash)
                        VALUES (?, ?, ?)
                        ON CONFLICT (email) DO NOTHING
                        RETURNING user_id
                        """,
                        Long.class,
                        email,
                        displayName,
                        passwordHash);
        return id.stream().findFirst();
    }

    Optional<Credentials> byEmail(String email) {
        return jdbc
                .query(
                        "SELECT user_id, password_hash, role FROM arion.app_user WHERE email = ?",
                        (rs, i) ->
                                new Credentials(
                                        rs.getLong(1),
                                        rs.getString(2),
                                        Account.Role.valueOf(rs.getString(3))),
                        email)
                .stream()
                .findFirst();
    }

    Optional<String> passwordHash(long userId) {
        return jdbc
                .queryForList(
                        "SELECT password_hash FROM arion.app_user WHERE user_id = ?",
                        String.class,
                        userId)
                .stream()
                .findFirst();
    }

    void signedIn(long userId) {
        jdbc.update("UPDATE arion.app_user SET last_login_at = now() WHERE user_id = ?", userId);
    }

    /** The client's profile, or empty when the account no longer exists. */
    Optional<UserRow> profile(long userId) {
        return jdbc
                .query(
                        """
                        SELECT user_id, email::text, display_name, role, notify_selections,
                               created_at
                        FROM arion.app_user WHERE user_id = ?
                        """,
                        (rs, i) ->
                                new UserRow(
                                        rs.getLong(1),
                                        rs.getString(2),
                                        rs.getString(3),
                                        Account.Role.valueOf(rs.getString(4)),
                                        rs.getBoolean(5),
                                        rs.getTimestamp(6).toInstant()),
                        userId)
                .stream()
                .findFirst();
    }

    void update(long userId, String displayName, Boolean notifySelections) {
        jdbc.update(
                """
                UPDATE arion.app_user
                SET display_name = coalesce(?, display_name),
                    notify_selections = coalesce(?, notify_selections)
                WHERE user_id = ?
                """,
                displayName,
                notifySelections,
                userId);
    }

    void setPassword(long userId, String passwordHash) {
        jdbc.update(
                "UPDATE arion.app_user SET password_hash = ? WHERE user_id = ?",
                passwordHash,
                userId);
    }

    void delete(long userId) {
        endSessions(userId, null);
        jdbc.update("DELETE FROM arion.app_user WHERE user_id = ?", userId);
    }

    /** Signs the client out everywhere, except the session given (when not null). */
    int endSessions(long userId, String keepSessionId) {
        return jdbc.update(
                """
                DELETE FROM arion.spring_session
                WHERE principal_name = ? AND session_id IS DISTINCT FROM ?
                """,
                Long.toString(userId),
                keepSessionId);
    }
}
