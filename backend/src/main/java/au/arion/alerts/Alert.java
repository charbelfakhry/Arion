package au.arion.alerts;

import java.time.Instant;
import java.util.UUID;

/** A stored alert: the domain record that {@link AlertMapper} turns into its client body. */
public record Alert(
        long id,
        long userId,
        String kind,
        UUID raceId,
        UUID runnerId,
        String title,
        String body,
        Instant createdAt) {}
