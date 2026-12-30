package au.arion.billing;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Clients' Stripe customers and subscriptions, and the webhook events already applied. */
@Repository
class BillingRepository {
    /** A client's billing row; {@code subscriptionId} is null until they subscribe. */
    record Row(
            long userId,
            String customerId,
            String subscriptionId,
            String status,
            Instant currentPeriodEnd,
            boolean cancelAtPeriodEnd,
            boolean premium) {}

    /** Who the client is, for the Stripe customer. */
    record Contact(String email, String name) {}

    private final JdbcTemplate jdbc;

    BillingRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Whether the client may use paid features: {@code arion.is_premium}, the one definition. */
    boolean premium(long userId) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT arion.is_premium(?)", Boolean.class, userId));
    }

    Optional<Row> find(long userId) {
        return jdbc
                .query(
                        """
                        SELECT user_id, customer_id, subscription_id, status, current_period_end,
                               cancel_at_period_end, arion.is_premium(user_id)
                        FROM arion.subscription WHERE user_id = ?
                        """,
                        (rs, i) -> {
                            Timestamp end = rs.getTimestamp(5);
                            return new Row(
                                    rs.getLong(1),
                                    rs.getString(2),
                                    rs.getString(3),
                                    rs.getString(4),
                                    end == null ? null : end.toInstant(),
                                    rs.getBoolean(6),
                                    rs.getBoolean(7));
                        },
                        userId)
                .stream()
                .findFirst();
    }

    Optional<Contact> contact(long userId) {
        return jdbc
                .query(
                        "SELECT email::text, display_name FROM arion.app_user WHERE user_id = ?",
                        (rs, i) -> new Contact(rs.getString(1), rs.getString(2)),
                        userId)
                .stream()
                .findFirst();
    }

    /** Links the client to their Stripe customer; a second call keeps the first customer. */
    String saveCustomer(long userId, String customerId) {
        return jdbc.queryForObject(
                """
                WITH ins AS (
                  INSERT INTO arion.subscription(user_id, customer_id) VALUES (?, ?)
                  ON CONFLICT (user_id) DO NOTHING RETURNING customer_id)
                SELECT customer_id FROM ins
                UNION ALL SELECT customer_id FROM arion.subscription WHERE user_id = ?
                LIMIT 1
                """,
                String.class,
                userId,
                customerId,
                userId);
    }

    /** True when the event is new, recording it; false when it was applied before. */
    boolean firstDelivery(String eventId, String type) {
        return jdbc.update(
                        """
                        INSERT INTO arion.stripe_event(event_id, type) VALUES (?, ?)
                        ON CONFLICT (event_id) DO NOTHING
                        """,
                        eventId,
                        type)
                > 0;
    }

    boolean seen(String eventId) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM arion.stripe_event WHERE event_id = ?)",
                        Boolean.class,
                        eventId));
    }

    /**
     * Applies Stripe's current view of a subscription to its customer's row. A client can end one
     * subscription and start another; news about the old one (a late or retried event) must not
     * replace a different subscription that is still live, so it is applied only to the same
     * subscription, or over one that has ended, or when it is itself live.
     */
    int apply(StripeMapper.Subscription s) {
        return jdbc.update(
                """
                UPDATE arion.subscription
                SET subscription_id = ?, status = ?, price_id = ?, current_period_end = ?,
                    cancel_at_period_end = ?
                WHERE customer_id = ?
                  AND (subscription_id IS NULL OR subscription_id = ?
                       OR status NOT IN ('active', 'trialing', 'past_due')
                       OR ? IN ('active', 'trialing', 'past_due'))
                """,
                s.id(),
                s.status(),
                s.priceId(),
                s.currentPeriodEnd() == null ? null : Timestamp.from(s.currentPeriodEnd()),
                s.cancelAtPeriodEnd(),
                s.customerId(),
                s.id(),
                s.status());
    }

    /** Clients paying now, for the admin page. */
    long paying() {
        Long n =
                jdbc.queryForObject(
                        """
                        SELECT count(*) FROM arion.subscription
                        WHERE status IN ('active', 'trialing', 'past_due')
                        """,
                        Long.class);
        return n == null ? 0 : n;
    }
}
