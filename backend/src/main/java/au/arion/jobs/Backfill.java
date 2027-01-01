package au.arion.jobs;

import au.arion.feed.FeedRepository;
import au.arion.feed.FormRepository;
import au.arion.feed.LadbrokesClient;
import au.arion.selection.SelectionPipeline;
import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

/**
 * Builds training history: walks back over finished race days, loading each race with its form,
 * result and the bookmaker's price history, and assesses it at the usual cutoff without publishing.
 * Resumable: a finished day is recorded in job_run and skipped next time. Ladbrokes serves only the
 * last two weeks ({@link JobSettings#LADBROKES_HISTORY_DAYS}), so a longer record is built by
 * running it again within two weeks; each run fills in only the days not yet done. Nothing after
 * the cutoff leaks in: form is cut at race day, and prices and scratchings are those known at the
 * cutoff.
 */
@Component
class Backfill {
    static final String JOB = "backfill";

    private static final Logger log = LoggerFactory.getLogger(Backfill.class);

    private final LadbrokesClient client;
    private final FeedRepository feed;
    private final FormRepository form;
    private final SelectionPipeline pipeline;
    private final JobRepository jobs;
    private final TaskExecutor executor;
    private final int days;
    private final Duration lead;

    Backfill(
            LadbrokesClient client,
            FeedRepository feed,
            FormRepository form,
            SelectionPipeline pipeline,
            JobRepository jobs,
            @Qualifier("feedExecutor") TaskExecutor executor,
            JobSettings settings) {
        this.client = client;
        this.feed = feed;
        this.form = form;
        this.pipeline = pipeline;
        this.jobs = jobs;
        this.executor = executor;
        this.days = settings.backfillDays();
        this.lead = Duration.ofMinutes(settings.selectionLeadMinutes());
    }

    @EventListener(ApplicationReadyEvent.class)
    void onStart() {
        if (days > 0) executor.execute(this::run);
    }

    void run() {
        LocalDate yesterday = LocalDate.now(RaceJobs.SYDNEY).minusDays(1);
        for (int i = 0; i < days && !Thread.currentThread().isInterrupted(); i++) {
            LocalDate day = yesterday.minusDays(i);
            if (done(day)) continue;
            try {
                day(day);
            } catch (RuntimeException e) {
                log.warn("Backfill of {} failed: {}", day, e.getMessage());
                mark(day, "failed", e.getMessage());
            }
        }
        log.info("Backfill of {} days finished", days);
    }

    private void day(LocalDate day) {
        mark(day, "running", null);
        feed.saveMeetings(client.meetings(day, day));
        var races = jobs.unassessed(day);
        int assessed = 0, failed = 0;
        for (UUID id : races) {
            if (Thread.currentThread().isInterrupted()) return; // shutting down; resume next run
            try {
                var event = client.event(id);
                feed.saveEvent(event);
                if (event.status() != au.arion.feed.Feed.Status.FINAL) continue;
                client.form(id).ifPresent(f -> form.saveForm(id, day, f));
                pipeline.select(id, event.advertisedStart().minus(lead), false);
                assessed++;
            } catch (RuntimeException e) {
                failed++;
                log.warn("Backfill of race {} failed: {}", id, e.getMessage());
            }
        }
        // A day with failures is retried next run; races already assessed are skipped then.
        mark(
                day,
                failed == 0 ? "done" : "failed",
                assessed + " of " + races.size() + " races assessed, " + failed + " failed");
    }

    private boolean done(LocalDate day) {
        return jobs.done(JOB, day.toString());
    }

    private void mark(LocalDate day, String status, String detail) {
        jobs.mark(JOB, day.toString(), status, detail);
    }
}
