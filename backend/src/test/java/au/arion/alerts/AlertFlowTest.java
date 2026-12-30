package au.arion.alerts;

import static org.assertj.core.api.Assertions.assertThat;

import au.arion.Fixtures;
import au.arion.TestDatabase;
import au.arion.events.DomainEvent;
import au.arion.events.LiveHub;
import au.arion.feed.FeedRepository;
import au.arion.feed.LadbrokesMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Changes are made through the real tables, so the triggers write the events the engine sees, as in
 * production. Alice follows a horse; Bob follows its jockey, with entry alerts off and jump alerts
 * on, and has selection alerts off.
 */
@EnabledIfEnvironmentVariable(named = TestDatabase.URL_ENV, matches = ".+")
class AlertFlowTest {
    static final ObjectMapper MAPPER = JsonMapper.builder().build();

    TestDatabase db;
    AlertEngine engine;
    UUID race;
    UUID runner;
    Instant now;
    long alice;
    long bob;
    long cursor;

    @BeforeEach
    void setUp() {
        db = TestDatabase.fresh();
        var feed = new FeedRepository(db.app, db.tx);
        feed.saveMeetings(LadbrokesMapper.meetings(Fixtures.json("meetings.json")));
        var open = LadbrokesMapper.event(Fixtures.json("event_open.json"));
        feed.saveEvent(open);
        race = open.id();
        var row =
                db.app.queryForMap(
                        """
                        SELECT ru.runner_id, ru.horse_id, ru.jockey_id, r.start_time
                        FROM arion.runner ru JOIN arion.race r USING (race_id)
                        JOIN arion.runner_price p USING (runner_id)
                        WHERE ru.race_id = ? AND ru.jockey_id IS NOT NULL AND p.win IS NOT NULL
                          AND ru.scratched_at IS NULL
                        ORDER BY ru.number LIMIT 1
                        """,
                        race);
        runner = (UUID) row.get("runner_id");
        now = ((java.sql.Timestamp) row.get("start_time")).toInstant().minus(Duration.ofHours(2));
        alice = user("alice@example.com", true);
        bob = user("bob@example.com", false);
        db.app.update(
                "INSERT INTO arion.blackbook_entry(user_id, subject_type, subject_id) VALUES (?, 'horse', ?)",
                alice,
                row.get("horse_id"));
        db.app.update(
                """
                INSERT INTO arion.blackbook_entry(user_id, subject_type, subject_id, on_entry, on_jump)
                VALUES (?, 'jockey', ?, false, true)
                """,
                bob,
                row.get("jockey_id"));
        engine = engine(false);
    }

    long user(String email, boolean selections) {
        Long id =
                db.app.queryForObject(
                        """
                        INSERT INTO arion.app_user(email, display_name, password_hash, notify_selections)
                        VALUES (?, 'T', 'x', ?) RETURNING user_id
                        """,
                        Long.class,
                        email,
                        selections);
        return id == null ? 0 : id;
    }

    /** New events, stamped as just happened at {@link #now}. */
    AlertEngine engine(boolean paywall) {
        var push = new PushSender(new PushRepository(db.app), MAPPER, null, (u, h, b) -> 500);
        return new AlertEngine(new AlertRepository(db.app), new LiveHub(), push, MAPPER, paywall);
    }

    List<DomainEvent> newEvents() {
        var events =
                db.app.query(
                        """
                        SELECT event_id, kind::text, race_id, runner_id, payload::text
                        FROM arion.domain_event WHERE event_id > ? ORDER BY event_id
                        """,
                        (rs, i) ->
                                new DomainEvent(
                                        rs.getLong(1),
                                        rs.getString(2),
                                        rs.getObject(3, UUID.class),
                                        rs.getObject(4, UUID.class),
                                        rs.getString(5),
                                        now),
                        cursor);
        if (!events.isEmpty()) cursor = events.get(events.size() - 1).id();
        return events;
    }

    List<Alert> step() {
        return engine.handle(newEvents(), now);
    }

    @Test
    void entryAlertsFollowPreferencesAndAreDeliveredOnce() {
        var events = newEvents();
        var alerts = engine.handle(events, now);

        assertThat(alerts)
                .singleElement()
                .satisfies(
                        a -> {
                            assertThat(a.userId()).isEqualTo(alice);
                            assertThat(a.kind()).isEqualTo("entry");
                            assertThat(a.runnerId()).isEqualTo(runner);
                            assertThat(a.body()).contains("is entered in").contains(" R");
                        });
        assertThat(engine.handle(events, now)).as("replayed").isEmpty();
        assertThat(db.count("SELECT count(*) FROM arion.alert")).isEqualTo(1);
    }

    @Test
    void firmingAlertsOnceWhenThePriceShortensFifteenPercent() {
        newEvents();
        db.owner.update(
                "UPDATE arion.runner_price SET open_win = 10, win = 9.50 WHERE runner_id = ?",
                runner);
        assertThat(step()).isEmpty();

        db.owner.update("UPDATE arion.runner_price SET win = 8.40 WHERE runner_id = ?", runner);
        var alerts = step();
        assertThat(alerts).extracting(Alert::userId).containsExactlyInAnyOrder(alice, bob);
        assertThat(alerts).allMatch(a -> a.body().contains("firmed from $10.00 to $8.40"));
        assertThat(alerts)
                .filteredOn(a -> a.userId() == bob)
                .singleElement()
                .satisfies(a -> assertThat(a.title()).endsWith("(jockey)"));

        db.owner.update("UPDATE arion.runner_price SET win = 7.00 WHERE runner_id = ?", runner);
        assertThat(step()).isEmpty();
    }

    @Test
    void jumpAndResultReachTheRightFollowers() {
        newEvents();
        db.owner.update("UPDATE arion.race SET status = 'closed' WHERE race_id = ?", race);
        assertThat(step())
                .singleElement()
                .satisfies(
                        a -> {
                            assertThat(a.userId()).isEqualTo(bob);
                            assertThat(a.kind()).isEqualTo("jump");
                        });

        db.tx.executeWithoutResult(
                s -> {
                    db.app.update(
                            "INSERT INTO arion.result(race_id, revision, status) VALUES (?, 1, 'interim')",
                            race);
                    db.app.update(
                            "INSERT INTO arion.result_place(race_id, revision, runner_id, position) VALUES (?, 1, ?, 1)",
                            race,
                            runner);
                });
        var results = step();
        assertThat(results).extracting(Alert::userId).containsExactlyInAnyOrder(alice, bob);
        assertThat(results).allMatch(a -> a.body().contains("finished 1st"));

        // A second revision with the same placing is not news.
        db.tx.executeWithoutResult(
                s -> {
                    db.app.update(
                            "INSERT INTO arion.result(race_id, revision, status) VALUES (?, 2, 'final')",
                            race);
                    db.app.update(
                            "INSERT INTO arion.result_place(race_id, revision, runner_id, position) VALUES (?, 2, ?, 1)",
                            race,
                            runner);
                });
        assertThat(step()).isEmpty();
    }

    @Test
    void scratchingsReachEveryFollower() {
        newEvents();
        db.owner.update("UPDATE arion.runner SET scratched_at = now() WHERE runner_id = ?", runner);
        assertThat(step())
                .extracting(Alert::kind, Alert::userId)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("scratch", alice),
                        org.assertj.core.groups.Tuple.tuple("scratch", bob));
    }

    void publishSelections() {
        Long run =
                db.app.queryForObject(
                        """
                        INSERT INTO arion.selection_run(race_id, cutoff_at, engine_version, model_mode)
                        VALUES (?, now(), 't', 'off') RETURNING run_id
                        """,
                        Long.class,
                        race);
        db.app.update(
                """
                INSERT INTO arion.selection(race_id, run_id, kind, runner_id, confidence, price,
                                            probability, rationale)
                VALUES (?, ?, 'top', ?, 'high', 4.20, 0.31, 'r'), (?, ?, 'value', ?, 'medium', 4.20, 0.31, 'r')
                """,
                race,
                run,
                runner,
                race,
                run,
                runner);
    }

    @Test
    void onlyHighConfidenceSelectionsAlertClientsWhoWantThem() {
        newEvents();
        publishSelections();

        assertThat(step())
                .singleElement()
                .satisfies(
                        a -> {
                            assertThat(a.userId()).isEqualTo(alice);
                            assertThat(a.kind()).isEqualTo("selection");
                            assertThat(a.title()).startsWith("Arion selection: ");
                            assertThat(a.body())
                                    .startsWith("Top pick: ")
                                    .endsWith("at $4.20, high confidence.");
                        });
    }

    @Test
    void withAPaywallOnlySubscribersGetSelectionAlerts() {
        newEvents();
        publishSelections();
        var events = newEvents();
        assertThat(engine(true).handle(events, now)).isEmpty();

        db.app.update(
                """
                INSERT INTO arion.subscription(user_id, customer_id, subscription_id, status,
                                               current_period_end)
                VALUES (?, 'cus_alice', 'sub_alice', 'active', now() + interval '20 days')
                """,
                alice);
        assertThat(engine(true).handle(events, now))
                .singleElement()
                .satisfies(a -> assertThat(a.userId()).isEqualTo(alice));
    }

    @Test
    void staleEventsAndFinishedRacesAlertNobody() {
        var events = newEvents();
        var old =
                events.stream()
                        .map(
                                e ->
                                        new DomainEvent(
                                                e.id(),
                                                e.kind(),
                                                e.raceId(),
                                                e.runnerId(),
                                                e.payload(),
                                                now.minus(Duration.ofHours(1))))
                        .toList();
        assertThat(engine.handle(old, now)).isEmpty();
        var afterTheJump = now.plus(Duration.ofHours(3));
        var late =
                events.stream()
                        .map(
                                e ->
                                        new DomainEvent(
                                                e.id(),
                                                e.kind(),
                                                e.raceId(),
                                                e.runnerId(),
                                                e.payload(),
                                                afterTheJump))
                        .toList();
        assertThat(engine.handle(late, afterTheJump)).isEmpty();
    }
}
