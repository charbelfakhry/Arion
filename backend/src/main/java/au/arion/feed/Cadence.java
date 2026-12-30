package au.arion.feed;

import java.time.Duration;
import java.time.Instant;

/**
 * How often to poll a race: rarely while it is far off, every few seconds near the jump and while
 * it runs, then briefly after the result to catch protests. Null means stop polling.
 */
public final class Cadence {
    private Cadence() {}

    public static final Duration PROTEST_WATCH = Duration.ofMinutes(30);

    public static Duration interval(
            Instant now, Instant start, Feed.Status status, Instant settledAt) {
        if (status.settled()) {
            if (settledAt == null || settledAt.plus(PROTEST_WATCH).isBefore(now)) return null;
            return Duration.ofSeconds(60);
        }
        Duration toJump = Duration.between(now, start);
        if (toJump.compareTo(Duration.ofHours(2)) > 0) return Duration.ofMinutes(10);
        if (toJump.compareTo(Duration.ofMinutes(30)) > 0) return Duration.ofSeconds(60);
        if (toJump.compareTo(Duration.ofMinutes(5)) > 0) return Duration.ofSeconds(15);
        if (!toJump.isNegative()) return Duration.ofSeconds(5);
        // Running or awaiting a result; a race hours overdue is stale data, so back off.
        if (toJump.abs().compareTo(Duration.ofHours(2)) > 0) return Duration.ofMinutes(5);
        return Duration.ofSeconds(10);
    }
}
