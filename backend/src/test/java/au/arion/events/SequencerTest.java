package au.arion.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class SequencerTest {
    static final Instant T0 = Instant.parse("2026-12-30T01:00:00Z");

    @Test
    void advancesOverContiguousIds() {
        var s = new Sequencer(10, Duration.ofSeconds(5));
        assertThat(s.admit(11)).isTrue();
        assertThat(s.admit(12)).isTrue();
        s.advance(T0);
        assertThat(s.position()).isEqualTo(12);
        assertThat(s.waiting()).isFalse();
        assertThat(s.admit(12)).as("already delivered").isFalse();
    }

    @Test
    void waitsForALateCommitThenTakesIt() {
        var s = new Sequencer(10, Duration.ofSeconds(5));
        assertThat(s.admit(12)).isTrue(); // 11 is not committed yet
        s.advance(T0);
        assertThat(s.position()).isEqualTo(10);
        assertThat(s.waiting()).isTrue();
        assertThat(s.admit(12)).as("re-read behind the gap is not redelivered").isFalse();
        assertThat(s.admit(11)).isTrue();
        s.advance(T0.plusSeconds(1));
        assertThat(s.position()).isEqualTo(12);
    }

    @Test
    void abandonsARolledBackGapAfterTheGrace() {
        var s = new Sequencer(10, Duration.ofSeconds(5));
        s.admit(14);
        s.admit(15);
        s.advance(T0);
        s.advance(T0.plusSeconds(4));
        assertThat(s.position()).isEqualTo(10);
        s.advance(T0.plusSeconds(5));
        assertThat(s.position()).isEqualTo(15);
        assertThat(s.admit(11)).as("given up on").isFalse();
    }
}
