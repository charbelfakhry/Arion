package au.arion.events;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * The event stream and its housekeeping ({@code arion.events}). The retention floors match {@code
 * arion.prune}'s, so a setting it would refuse at 04:30 is refused at startup instead.
 *
 * @param enabled whether the stream reads {@code domain_event} and feeds the sinks
 * @param prune whether the nightly prune runs
 * @param retentionDays how long events are kept for Last-Event-ID replay
 * @param fetchLogRetentionDays how long the feed's fetch log is kept
 */
@Validated
@ConfigurationProperties("arion.events")
public record EventSettings(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("true") boolean prune,
        @DefaultValue("14") @Min(2) int retentionDays,
        @DefaultValue("30") @Min(2) int fetchLogRetentionDays) {}
