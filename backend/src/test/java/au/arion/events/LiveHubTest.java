package au.arion.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class LiveHubTest {
    static final UUID RACE_A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    static final UUID RACE_B = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    static final UUID RUNNER = UUID.fromString("00000000-0000-0000-0000-0000000000c1");

    static final class Recorder implements LiveHub.Channel {
        final List<LiveHub.Frame> frames = new ArrayList<>();
        boolean closed;
        boolean broken;

        @Override
        public void send(LiveHub.Frame frame) throws IOException {
            if (broken) throw new IOException("gone");
            frames.add(frame);
        }

        @Override
        public void close() {
            closed = true;
        }

        List<Long> ids() {
            return frames.stream().map(LiveHub.Frame::id).toList();
        }
    }

    static DomainEvent event(long id, UUID race) {
        return new DomainEvent(
                id,
                "price_moved",
                race,
                RUNNER,
                "{\"from\": 5.0, \"to\": 4.2}",
                Instant.parse("2026-12-30T01:00:00Z"));
    }

    @Test
    void aSubscriberWithoutASubscriptionGetsASelectionTeaserAndEverythingElse() {
        var hub = new LiveHub(Runnable::run);
        var paid = new Recorder();
        var free = new Recorder();
        var alsoFree = new Recorder();
        hub.open(hub.subscribe(Set.of(RACE_A), 7L, true, paid).orElseThrow(), List.of());
        hub.open(hub.subscribe(Set.of(RACE_A), 8L, false, free).orElseThrow(), List.of());
        hub.open(hub.subscribe(Set.of(RACE_A), 9L, false, alsoFree).orElseThrow(), List.of());
        var selection =
                new DomainEvent(
                        2,
                        DomainEvent.SELECTION_PUBLISHED,
                        RACE_A,
                        RUNNER,
                        "{\"selectionId\": 11, \"kind\": \"top\", \"confidence\": \"high\","
                                + " \"price\": 3.4}",
                        Instant.parse("2026-12-30T01:00:00Z"));

        hub.accept(List.of(event(1, RACE_A), selection));

        assertThat(paid.ids()).containsExactly(1L, 2L);
        assertThat(free.ids()).containsExactly(1L, 2L);
        assertThat(free.frames.get(0)).isSameAs(paid.frames.get(0));
        assertThat(paid.frames.get(1).data()).contains(RUNNER.toString(), "3.4");
        var teaser = free.frames.get(1);
        assertThat(teaser).isSameAs(alsoFree.frames.get(1));
        assertThat(teaser.event()).isEqualTo("selection_published");
        assertThat(teaser.data())
                .isEqualTo(
                        "{\"id\":2,\"kind\":\"selection_published\",\"raceId\":\""
                                + RACE_A
                                + "\",\"runnerId\":null,\"at\":\"2026-12-30T01:00:00Z\",\"data\":"
                                + "{\"selectionId\":11,\"kind\":\"top\",\"confidence\":\"high\","
                                + "\"locked\":true}}");
        assertThat(LiveHub.frameFor(selection, false)).isEqualTo(teaser);
        assertThat(LiveHub.frameFor(selection, true)).isEqualTo(paid.frames.get(1));
    }

    @Test
    void deliversOnlyTheSubscribedRacesAsSharedFrames() {
        var hub = new LiveHub(Runnable::run);
        var a = new Recorder();
        var b = new Recorder();
        hub.open(hub.subscribe(Set.of(RACE_A), null, true, a).orElseThrow(), List.of());
        hub.open(hub.subscribe(Set.of(RACE_A, RACE_B), null, true, b).orElseThrow(), List.of());

        hub.accept(List.of(event(1, RACE_A), event(2, RACE_B)));

        assertThat(a.ids()).containsExactly(1L);
        assertThat(b.ids()).containsExactly(1L, 2L);
        assertThat(a.frames.get(0)).isSameAs(b.frames.get(0));
        assertThat(a.frames.get(0).event()).isEqualTo("price_moved");
        assertThat(a.frames.get(0).data())
                .isEqualTo(
                        "{\"id\":1,\"kind\":\"price_moved\",\"raceId\":\""
                                + RACE_A
                                + "\",\"runnerId\":\""
                                + RUNNER
                                + "\",\"at\":\"2026-12-30T01:00:00Z\",\"data\":{\"from\": 5.0, \"to\": 4.2}}");
    }

    @Test
    void replayComesFirstAndLiveFramesItCoveredAreSkipped() {
        var tasks = new ArrayList<Runnable>();
        var hub = new LiveHub(tasks::add);
        var c = new Recorder();
        var sub = hub.subscribe(Set.of(RACE_A), null, true, c).orElseThrow();
        // Events committed while the replay query runs are queued, paused.
        hub.accept(List.of(event(5, RACE_A), event(6, RACE_A)));
        assertThat(tasks).isEmpty();

        hub.open(sub, List.of(LiveHub.frame(event(4, RACE_A)), LiveHub.frame(event(5, RACE_A))));
        tasks.forEach(Runnable::run);

        assertThat(c.ids()).containsExactly(4L, 5L, 6L);
    }

    @Test
    void aSlowClientIsDroppedInsteadOfBufferedWithoutLimit() {
        var hub = new LiveHub(task -> {}); // the sender never runs: the client is stuck
        var c = new Recorder();
        hub.open(hub.subscribe(Set.of(RACE_A), null, true, c).orElseThrow(), List.of());
        var batch = new ArrayList<DomainEvent>();
        for (int i = 1; i <= LiveHub.QUEUE + 1; i++) batch.add(event(i, RACE_A));

        hub.accept(batch);

        assertThat(c.closed).isTrue();
        assertThat(hub.subscribers()).isZero();
    }

    @Test
    void aBrokenConnectionIsRemoved() {
        var hub = new LiveHub(Runnable::run);
        var c = new Recorder();
        hub.open(hub.subscribe(Set.of(RACE_A), null, true, c).orElseThrow(), List.of());
        c.broken = true;
        hub.accept(List.of(event(1, RACE_A)));
        assertThat(hub.subscribers()).isZero();
        hub.accept(List.of(event(2, RACE_A)));
    }

    @Test
    void alertsGoOnlyToTheirClientAndHeartbeatsToEveryone() {
        var hub = new LiveHub(Runnable::run);
        var mine = new Recorder();
        var theirs = new Recorder();
        hub.open(hub.subscribe(Set.of(RACE_A), 7L, true, mine).orElseThrow(), List.of());
        hub.open(hub.subscribe(Set.of(RACE_A), 8L, true, theirs).orElseThrow(), List.of());

        hub.alert(7L, "{\"title\":\"x\"}");
        hub.heartbeat();

        assertThat(mine.frames).extracting(LiveHub.Frame::event).containsExactly("alert", null);
        assertThat(mine.frames.get(0).id()).isZero();
        assertThat(theirs.frames).extracting(LiveHub.Frame::event).containsExactly((String) null);
    }

    @Test
    void stoppingClosesEveryStream() {
        var hub = new LiveHub(Runnable::run);
        hub.start();
        var cs = new HashSet<Recorder>();
        for (int i = 0; i < 3; i++) {
            var c = new Recorder();
            cs.add(c);
            hub.open(hub.subscribe(Set.of(RACE_A), null, true, c).orElseThrow(), List.of());
        }
        hub.stop();
        assertThat(cs).allMatch(c -> c.closed);
        assertThat(hub.subscribers()).isZero();
    }

    @Test
    void streamRequestsAreValidated() {
        assertThat(StreamController.races(RACE_A + ", " + RACE_B)).containsExactly(RACE_A, RACE_B);
        assertThatThrownBy(() -> StreamController.races("nope"))
                .isInstanceOf(ResponseStatusException.class);
        // No races is an alerts-only stream.
        assertThat(StreamController.races(" , ")).isEmpty();
        assertThat(StreamController.races(null)).isEmpty();
        var many = new StringBuilder();
        for (int i = 0; i <= LiveHub.MAX_RACES; i++) many.append(UUID.randomUUID()).append(',');
        assertThatThrownBy(() -> StreamController.races(many.toString()))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(StreamController.lastEventId("42")).isEqualTo(42);
        assertThat(StreamController.lastEventId("x")).isZero();
        assertThat(StreamController.lastEventId(null)).isZero();
    }
}
