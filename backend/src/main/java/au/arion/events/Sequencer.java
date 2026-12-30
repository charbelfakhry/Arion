package au.arion.events;

import java.time.Duration;
import java.time.Instant;
import java.util.TreeSet;

/**
 * Tracks how far the event stream has been read. Identity values are allocated when a row is
 * inserted but become visible at commit, so a reader can see id 12 before id 11. Every id up to
 * {@link #position()} has been delivered or given up on; ids above it that were already delivered
 * are remembered so they are not delivered twice. A missing id is waited for for {@code grace} (its
 * transaction may still commit) and then abandoned as rolled back. Not thread-safe.
 */
final class Sequencer {
    private final Duration grace;
    private final TreeSet<Long> ahead = new TreeSet<>();
    private long position;
    private Instant gapSince;

    Sequencer(long position, Duration grace) {
        this.position = position;
        this.grace = grace;
    }

    long position() {
        return position;
    }

    /** True when the id is new; the caller then delivers it. */
    boolean admit(long id) {
        if (id <= position || !ahead.add(id)) return false;
        return true;
    }

    /** Moves the position over delivered ids, and over gaps that have outlived the grace period. */
    void advance(Instant now) {
        while (!ahead.isEmpty()) {
            long next = ahead.first();
            if (next == position + 1) {
                ahead.pollFirst();
                position = next;
                gapSince = null;
            } else if (gapSince == null) {
                gapSince = now;
                return;
            } else if (Duration.between(gapSince, now).compareTo(grace) >= 0) {
                position = next - 1;
                gapSince = null;
            } else {
                return;
            }
        }
    }

    /** Whether ids are waiting behind a gap, so the stream should re-read soon. */
    boolean waiting() {
        return !ahead.isEmpty();
    }
}
