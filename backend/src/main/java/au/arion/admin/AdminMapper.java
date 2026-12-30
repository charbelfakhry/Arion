package au.arion.admin;

import au.arion.admin.AdminDto.Health;
import au.arion.admin.HealthRepository.Snapshot;

/** The health snapshot to its document, with the rules for when Arion is degraded. */
final class AdminMapper {
    private AdminMapper() {}

    /** Events written but not yet streamed; more means the stream is falling behind. */
    static final long MAX_EVENT_LAG = 1_000;

    /** The share of feed calls in the last hour that may fail. */
    static final double MAX_FEED_FAILURES = 0.2;

    static Health health(Snapshot s, int liveSubscribers, boolean pushEnabled) {
        var c = s.counts();
        return new Health(
                degraded(s) ? "degraded" : "ok",
                c.checkedAt(),
                s.feed().stream()
                        .map(
                                f ->
                                        new AdminDto.Feed(
                                                f.source(),
                                                f.calls(),
                                                f.failures(),
                                                f.p50(),
                                                f.p95(),
                                                f.lastOk()))
                        .toList(),
                new AdminDto.Races(c.stalled(), c.upcoming24h(), c.nextStart()),
                s.jobs().stream()
                        .map(
                                j ->
                                        new AdminDto.Job(
                                                j.job(),
                                                j.key(),
                                                j.status(),
                                                j.detail(),
                                                j.startedAt(),
                                                j.updatedAt()))
                        .toList(),
                new AdminDto.Events(c.eventLag(), s.cursors()),
                new AdminDto.Selections(c.selections24h(), c.lastSelection()),
                s.models().stream()
                        .map(
                                m ->
                                        new AdminDto.Model(
                                                m.version(),
                                                m.status(),
                                                m.races(),
                                                m.metrics(),
                                                m.trainedAt()))
                        .toList(),
                new AdminDto.Live(liveSubscribers),
                new AdminDto.Push(pushEnabled, c.pushSubscriptions(), c.pushBacklog()),
                c.clients());
    }

    /**
     * Stalled races, an event stream falling behind, or more than a fifth of feed calls failing.
     */
    static boolean degraded(Snapshot s) {
        long calls = 0, failures = 0;
        for (var f : s.feed()) {
            calls += f.calls();
            failures += f.failures();
        }
        return s.counts().stalled() > 0
                || s.counts().eventLag() > MAX_EVENT_LAG
                || (double) failures / Math.max(calls, 1) > MAX_FEED_FAILURES;
    }
}
