package au.arion.events;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Nightly pruning of old domain events and fetch logs through {@code arion.prune}. */
@Component
class Retention {
    private static final Logger log = LoggerFactory.getLogger(Retention.class);

    private final EventRepository events;
    private final boolean enabled;
    private final int eventDays;
    private final int fetchDays;

    Retention(
            EventRepository events,
            @Value("${arion.jobs.enabled:true}") boolean enabled,
            @Value("${arion.events.retention-days:14}") int eventDays,
            @Value("${arion.feed.log-retention-days:30}") int fetchDays) {
        this.events = events;
        this.enabled = enabled;
        this.eventDays = eventDays;
        this.fetchDays = fetchDays;
    }

    @Scheduled(cron = "0 30 4 * * *", zone = "Australia/Sydney")
    void prune() {
        if (!enabled) return;
        var removed = events.prune(eventDays, fetchDays);
        log.info("pruned {} events and {} fetch logs", removed.events(), removed.fetches());
    }
}
