package au.arion.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import au.arion.Fixtures;
import au.arion.TestDatabase;
import au.arion.feed.FeedRepository;
import au.arion.feed.LadbrokesMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = TestDatabase.URL_ENV, matches = ".+")
class EventStreamTest {
    TestDatabase db;
    FeedRepository feed;
    final LinkedBlockingQueue<DomainEvent> received = new LinkedBlockingQueue<>();
    EventStream stream;
    UUID raceId;
    UUID runnerId;

    @BeforeEach
    void setUp() {
        db = TestDatabase.fresh();
        feed = new FeedRepository(db.app, db.tx);
        feed.saveMeetings(LadbrokesMapper.meetings(Fixtures.json("meetings.json")));
    }

    @AfterEach
    void tearDown() {
        if (stream != null) stream.stop();
    }

    EventStream start() {
        stream = new EventStream(TestDatabase::appConnection, List.of(received::addAll), true);
        stream.start();
        return stream;
    }

    List<DomainEvent> await(int n) throws InterruptedException {
        var out = new ArrayList<DomainEvent>();
        while (out.size() < n) {
            var e = received.poll(10, TimeUnit.SECONDS);
            if (e == null) break;
            out.add(e);
        }
        return out;
    }

    void loadRace() {
        var open = LadbrokesMapper.event(Fixtures.json("event_open.json"));
        feed.saveEvent(open);
        raceId = open.id();
        runnerId =
                db.app.queryForObject(
                        """
                        SELECT runner_id FROM arion.runner_price WHERE race_id = ? AND win IS NOT NULL
                        ORDER BY runner_id LIMIT 1
                        """,
                        UUID.class,
                        raceId);
    }

    void movePrice(String win) {
        db.app.update(
                "UPDATE arion.runner_price SET win = ?::numeric WHERE runner_id = ?",
                win,
                runnerId);
    }

    @Test
    void deliversCommittedEventsInOrderAndSavesItsPlace() throws Exception {
        start();
        Thread.sleep(300); // listening
        loadRace();
        long accepted = db.count("SELECT count(*) FROM arion.runner WHERE race_id = ?", raceId);

        var events = await((int) accepted);

        assertThat(events).hasSize((int) accepted);
        assertThat(events).allMatch(e -> e.kind().equals("runner_accepted"));
        assertThat(events).extracting(DomainEvent::id).isSorted();
        assertThat(events.get(0).payload()).contains("horseId");
        stream.stop();
        assertThat(db.count("SELECT event_id FROM arion.event_cursor WHERE consumer = 'stream'"))
                .isEqualTo(db.count("SELECT max(event_id) FROM arion.domain_event"));
    }

    @Test
    void resumesAfterARestartWithoutRedelivering() throws Exception {
        loadRace();
        start();
        Thread.sleep(500);
        stream.stop();
        received.clear();

        movePrice("77.00"); // committed while nobody is listening
        start();

        var events = await(1);
        assertThat(events).extracting(DomainEvent::kind).containsExactly("price_moved");
        assertThat(received.poll(1, TimeUnit.SECONDS)).isNull();
    }

    @Test
    void aRolledBackTransactionLeavesAGapThatIsSkipped() throws Exception {
        loadRace();
        start();
        Thread.sleep(500);
        db.tx.executeWithoutResult(
                status -> {
                    movePrice("55.00"); // takes an event id, then rolls back
                    status.setRollbackOnly();
                });
        movePrice("66.00");

        var events = await(1);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).payload()).contains("66");
        // Delivered at once, and the position passes the hole once the grace has expired.
        Thread.sleep(EventStream.GRACE.toMillis() + 1_500);
        movePrice("67.00");
        assertThat(await(1)).hasSize(1);
        stream.stop();
        assertThat(db.count("SELECT event_id FROM arion.event_cursor WHERE consumer = 'stream'"))
                .isEqualTo(db.count("SELECT max(event_id) FROM arion.domain_event"));
    }

    @Test
    void retentionRemovesOnlyOldEventsThatWereRead() {
        loadRace();
        long all = db.count("SELECT count(*) FROM arion.domain_event");
        long max = db.count("SELECT max(event_id) FROM arion.domain_event");
        db.owner.update("UPDATE arion.domain_event SET created_at = now() - interval '20 days'");
        db.app.update(
                "INSERT INTO arion.event_cursor(consumer, event_id) VALUES ('stream', ?)", max - 2);

        new Retention(new EventRepository(db.app), new EventSettings(true, true, 14, 30)).prune();

        assertThat(db.count("SELECT count(*) FROM arion.domain_event")).isEqualTo(3);
        assertThat(all).isGreaterThan(3);
        assertThatThrownBy(
                        () ->
                                new Retention(
                                                new EventRepository(db.app),
                                                new EventSettings(true, true, 1, 30))
                                        .prune())
                .hasMessageContaining("retention below 2 days");
    }
}
