package au.arion.admin;

import static org.assertj.core.api.Assertions.assertThat;

import au.arion.admin.HealthRepository.Counts;
import au.arion.admin.HealthRepository.FeedRow;
import au.arion.admin.HealthRepository.Snapshot;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AdminMapperTest {
    private static Snapshot snapshot(long stalled, long lag, List<FeedRow> feed) {
        var now = Instant.parse("2026-12-30T03:00:00Z");
        return new Snapshot(
                new Counts(now, stalled, 12, now, lag, 3, now, 2, 0, 5),
                feed,
                List.of(),
                Map.of("stream", 99L),
                List.of());
    }

    private static FeedRow feed(long calls, long failures) {
        return new FeedRow("event", calls, failures, 120, 480, null);
    }

    @Test
    void healthyWhenNothingIsStalledLaggingOrFailing() {
        var h = AdminMapper.health(snapshot(0, 10, List.of(feed(100, 20))), 4, true);
        assertThat(h.status()).isEqualTo("ok");
        assertThat(h.live().subscribers()).isEqualTo(4);
        assertThat(h.events().cursors()).containsEntry("stream", 99L);
        assertThat(AdminMapper.health(snapshot(0, 0, List.of()), 0, false).status())
                .isEqualTo("ok");
    }

    @Test
    void degradedByStalledRacesEventLagOrFeedFailures() {
        assertThat(AdminMapper.degraded(snapshot(1, 0, List.of()))).isTrue();
        assertThat(AdminMapper.degraded(snapshot(0, 1_001, List.of()))).isTrue();
        assertThat(AdminMapper.degraded(snapshot(0, 0, List.of(feed(50, 5), feed(50, 16)))))
                .isTrue();
    }
}
