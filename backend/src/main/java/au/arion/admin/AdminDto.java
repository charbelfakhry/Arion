package au.arion.admin;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** The administrators' health document. */
final class AdminDto {
    private AdminDto() {}

    /** {@code status} is "degraded" when anything needs a look, otherwise "ok". */
    record Health(
            String status,
            Instant checkedAt,
            List<Feed> feed,
            Races races,
            List<Job> jobs,
            Events events,
            Selections selections,
            List<Model> models,
            Live live,
            Push push,
            long clients) {}

    /** Calls to one source in the last hour; latencies in milliseconds. */
    record Feed(
            String source, long calls, long failures, Integer p50, Integer p95, Instant lastOk) {}

    record Races(long stalled, long upcoming24h, Instant next) {}

    record Job(
            String job,
            String key,
            String status,
            String detail,
            Instant startedAt,
            Instant updatedAt) {}

    record Events(long lag, Map<String, Long> cursors) {}

    record Selections(long last24h, Instant last) {}

    record Model(String version, String status, int races, JsonNode metrics, Instant trainedAt) {}

    record Live(int subscribers) {}

    record Push(boolean enabled, long subscriptions, long backlog) {}
}
