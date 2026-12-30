package au.arion.events;

import java.time.Instant;
import java.util.UUID;

/**
 * One row of {@code arion.domain_event}, as written by a trigger. {@code payload} is the stored
 * JSON text, kept unparsed so the live stream can forward it without re-serialising.
 */
public record DomainEvent(
        long id, String kind, UUID raceId, UUID runnerId, String payload, Instant at) {

    public static final String RACE_STATUS = "race_status";
    public static final String RUNNER_SCRATCHED = "runner_scratched";
    public static final String RUNNER_ACCEPTED = "runner_accepted";
    public static final String PRICE_MOVED = "price_moved";
    public static final String RESULT_POSTED = "result_posted";
    public static final String SELECTION_PUBLISHED = "selection_published";
}
