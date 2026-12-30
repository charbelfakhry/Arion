package au.arion.feed;

import static org.assertj.core.api.Assertions.assertThat;

import au.arion.feed.Feed.Status;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class CadenceTest {
    static final Instant JUMP = Instant.parse("2026-12-30T04:00:00Z");

    static Duration at(Duration beforeJump, Status status) {
        return Cadence.interval(JUMP.minus(beforeJump), JUMP, status, null);
    }

    @Test
    void pollsFasterTowardsTheJump() {
        assertThat(at(Duration.ofHours(5), Status.OPEN)).isEqualTo(Duration.ofMinutes(10));
        assertThat(at(Duration.ofMinutes(90), Status.OPEN)).isEqualTo(Duration.ofSeconds(60));
        assertThat(at(Duration.ofMinutes(20), Status.OPEN)).isEqualTo(Duration.ofSeconds(15));
        assertThat(at(Duration.ofMinutes(3), Status.OPEN)).isEqualTo(Duration.ofSeconds(5));
        assertThat(at(Duration.ofMinutes(-2), Status.CLOSED)).isEqualTo(Duration.ofSeconds(10));
        assertThat(at(Duration.ofHours(-3), Status.INTERIM)).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void watchesForProtestsThenStops() {
        Instant now = JUMP.plus(Duration.ofMinutes(20));
        assertThat(Cadence.interval(now, JUMP, Status.FINAL, now.minus(Duration.ofMinutes(10))))
                .isEqualTo(Duration.ofSeconds(60));
        assertThat(Cadence.interval(now, JUMP, Status.FINAL, now.minus(Duration.ofMinutes(31))))
                .isNull();
        assertThat(Cadence.interval(now, JUMP, Status.ABANDONED, null)).isNull();
    }
}
