package au.arion.alerts;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Browser push subscriptions and push bookkeeping on alerts. */
@Repository
public class PushRepository {
    static final int MAX_FAILURES = 5;

    public record Subscription(long id, String endpoint, String p256dh, String auth) {}

    private final JdbcTemplate jdbc;

    PushRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Saves a browser's subscription for a client. The endpoint must belong to a browser push
     * service and the keys must be a valid P-256 point and a 16-byte secret, so nothing stored can
     * later make a push fail or reach an arbitrary host. A browser re-subscribing (or a new client
     * on a shared browser) takes the endpoint over.
     */
    public long subscribe(
            long userId, String endpoint, String p256dh, String auth, String userAgent) {
        if (!WebPush.allowedEndpoint(endpoint)) {
            throw new IllegalArgumentException("unsupported push endpoint");
        }
        try {
            WebPush.publicKey(WebPush.decode(p256dh));
            if (WebPush.decode(auth).length != 16) throw new IllegalArgumentException("auth");
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("invalid subscription keys");
        }
        String agent =
                userAgent == null
                        ? null
                        : userAgent.substring(0, Math.min(200, userAgent.length()));
        Long id =
                jdbc.queryForObject(
                        """
                        INSERT INTO arion.push_subscription(user_id, endpoint, p256dh, auth, user_agent)
                        VALUES (?, ?, ?, ?, ?)
                        ON CONFLICT (endpoint) DO UPDATE
                          SET user_id = excluded.user_id, p256dh = excluded.p256dh,
                              auth = excluded.auth, user_agent = excluded.user_agent, failures = 0
                        RETURNING subscription_id
                        """,
                        Long.class,
                        userId,
                        endpoint,
                        p256dh,
                        auth,
                        agent);
        return id == null ? 0 : id;
    }

    public boolean unsubscribe(long userId, String endpoint) {
        return jdbc.update(
                        "DELETE FROM arion.push_subscription WHERE user_id = ? AND endpoint = ?",
                        userId,
                        endpoint)
                > 0;
    }

    List<Subscription> forUser(long userId) {
        return jdbc.query(
                """
                SELECT subscription_id, endpoint, p256dh, auth FROM arion.push_subscription
                WHERE user_id = ?
                """,
                (rs, i) ->
                        new Subscription(
                                rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)),
                userId);
    }

    void ok(long subscriptionId) {
        jdbc.update(
                """
                UPDATE arion.push_subscription SET last_ok_at = clock_timestamp(), failures = 0
                WHERE subscription_id = ?
                """,
                subscriptionId);
    }

    /** Counts a failed delivery; a subscription that keeps failing is dropped. */
    void failed(long subscriptionId) {
        List<Integer> failures =
                jdbc.queryForList(
                        """
                        UPDATE arion.push_subscription SET failures = failures + 1
                        WHERE subscription_id = ? RETURNING failures
                        """,
                        Integer.class,
                        subscriptionId);
        if (!failures.isEmpty() && failures.get(0) >= MAX_FAILURES) remove(subscriptionId);
    }

    void remove(long subscriptionId) {
        jdbc.update(
                "DELETE FROM arion.push_subscription WHERE subscription_id = ?", subscriptionId);
    }

    void pushed(long alertId) {
        jdbc.update(
                "UPDATE arion.alert SET pushed_at = clock_timestamp() WHERE alert_id = ? AND pushed_at IS NULL",
                alertId);
    }

    /** Alerts created in the window that were never pushed, oldest first. */
    List<Alert> unpushed(Instant from, Instant to, int limit) {
        return jdbc.query(
                """
                SELECT alert_id, user_id, kind, race_id, runner_id, title, body, created_at
                FROM arion.alert WHERE pushed_at IS NULL AND created_at >= ? AND created_at < ?
                ORDER BY created_at LIMIT ?
                """,
                AlertRepository::alert,
                Timestamp.from(from),
                Timestamp.from(to),
                limit);
    }
}
