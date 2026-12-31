package au.arion.jobs;

import au.arion.feed.Cadence;
import au.arion.feed.Feed;
import au.arion.feed.FeedRepository;
import au.arion.feed.FormRepository;
import au.arion.feed.LadbrokesClient;
import au.arion.feed.LadbrokesMapper;
import au.arion.selection.SelectionPipeline;
import au.arion.selection.SelectionRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * The live schedule. A daily load fetches the next two days' cards and form; one cheap "due" query
 * every few seconds drives adaptive polling of every race, with no per-race timers; and races
 * entering the selection window are refreshed and assessed. Network calls run on the bounded feed
 * executor, never inside a transaction.
 */
@Component
class RaceJobs {
    private static final Logger log = LoggerFactory.getLogger(RaceJobs.class);
    static final ZoneId SYDNEY = ZoneId.of("Australia/Sydney");

    private final LadbrokesClient client;
    private final FeedRepository feed;
    private final FormRepository form;
    private final SelectionRepository selections;
    private final SelectionPipeline pipeline;
    private final JobRepository jobs;
    private final TaskExecutor executor;
    private final boolean enabled;
    private final long leadMinutes;
    private final Map<UUID, Instant> nextDue = new ConcurrentHashMap<>();
    private final Set<UUID> inFlight = ConcurrentHashMap.newKeySet();

    RaceJobs(
            LadbrokesClient client,
            FeedRepository feed,
            FormRepository form,
            SelectionRepository selections,
            SelectionPipeline pipeline,
            JobRepository jobs,
            @Qualifier("feedExecutor") TaskExecutor executor,
            @Value("${arion.jobs.enabled:true}") boolean enabled,
            @Value("${arion.jobs.selection-lead-minutes:60}") long leadMinutes) {
        this.client = client;
        this.feed = feed;
        this.form = form;
        this.selections = selections;
        this.pipeline = pipeline;
        this.jobs = jobs;
        this.executor = executor;
        this.enabled = enabled;
        this.leadMinutes = leadMinutes;
    }

    @EventListener(ApplicationReadyEvent.class)
    void onStart() {
        if (enabled) executor.execute(this::daily);
    }

    @Scheduled(cron = "${arion.jobs.daily-cron:0 0 5 * * *}", zone = "Australia/Sydney")
    void scheduledDaily() {
        if (enabled) daily();
    }

    /** Today's and tomorrow's meetings, then the field and form for every race not yet loaded. */
    void daily() {
        LocalDate today = LocalDate.now(SYDNEY);
        String key = today.toString();
        mark("daily", key, "running", null);
        try {
            feed.saveMeetings(client.meetings(today, today.plusDays(1)));
            var pending = jobs.withoutForm(today, today.plusDays(1));
            int failed = 0;
            for (var race : pending) {
                if (Thread.currentThread().isInterrupted()) return; // shutting down
                try {
                    feed.saveEvent(client.event(race.raceId()));
                    client.form(race.raceId())
                            .ifPresent(f -> form.saveForm(race.raceId(), race.day(), f));
                } catch (RuntimeException e) {
                    failed++;
                    log.warn("Daily load of race {} failed: {}", race.raceId(), e.getMessage());
                }
            }
            mark("daily", key, "done", pending.size() + " races, " + failed + " failed");
        } catch (RuntimeException e) {
            log.error("Daily load failed", e);
            mark("daily", key, "failed", e.getMessage());
        }
    }

    /** Hands every race whose poll is due to the feed executor; skips races already in flight. */
    @Scheduled(fixedDelayString = "${arion.jobs.poll-millis:2000}")
    void poll() {
        if (!enabled) return;
        Instant now = Instant.now();
        var seen = new HashSet<UUID>();
        for (var race : jobs.pollWindow(now)) {
            UUID id = race.raceId();
            seen.add(id);
            Duration every =
                    Cadence.interval(
                            now,
                            race.start(),
                            LadbrokesMapper.status(race.status()),
                            race.settledAt());
            if (every == null) continue;
            Instant due = nextDue.get(id);
            if (due != null && due.isAfter(now)) continue;
            if (!inFlight.add(id)) continue;
            nextDue.put(id, now.plus(every));
            try {
                executor.execute(() -> refresh(id));
            } catch (RejectedExecutionException e) {
                inFlight.remove(id);
                nextDue.remove(id);
            }
        }
        nextDue.keySet().retainAll(seen);
    }

    private void refresh(UUID id) {
        try {
            var event = client.event(id);
            feed.saveEvent(event);
            if (event.status().settled()) selections.settle(id);
        } catch (RuntimeException e) {
            log.warn("Poll of race {} failed: {}", id, e.getMessage());
        } finally {
            inFlight.remove(id);
        }
    }

    /**
     * Races entering the selection window: refresh field and prices, make sure form is loaded, then
     * assess and publish. A race is assessed once; the run row marks it done.
     */
    @Scheduled(fixedDelayString = "${arion.jobs.select-millis:15000}")
    void select() {
        if (!enabled) return;
        Instant now = Instant.now();
        for (UUID id : selections.due(now, leadMinutes, 2)) {
            if (Thread.currentThread().isInterrupted()) return; // shutting down
            try {
                var event = client.event(id);
                feed.saveEvent(event);
                if (event.status() != Feed.Status.OPEN) continue;
                jobs.dayWithoutForm(id)
                        .ifPresent(
                                day -> client.form(id).ifPresent(f -> form.saveForm(id, day, f)));
                long run = pipeline.select(id, Instant.now(), true);
                log.info("Assessed race {} (run {})", id, run);
            } catch (RuntimeException e) {
                log.warn("Selection for race {} failed: {}", id, e.getMessage());
            }
        }
    }

    private void mark(String job, String key, String status, String detail) {
        jobs.mark(job, key, status, detail);
    }
}
