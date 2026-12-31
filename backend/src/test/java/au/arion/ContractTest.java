package au.arion;

import static org.assertj.core.api.Assertions.assertThat;

import au.arion.events.DomainEvent;
import au.arion.events.LiveHub;
import au.arion.feed.Feed;
import au.arion.feed.FeedRepository;
import au.arion.feed.FormGuideMapper;
import au.arion.feed.FormRepository;
import au.arion.feed.LadbrokesMapper;
import au.arion.selection.SelectionPipeline;
import au.arion.selection.SelectionRepository;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Records every response the app reads, from a race day built the real way (the Ladbrokes fixtures
 * loaded by the feed, analysed by the selection pipeline, then resulted and settled), as a member
 * and as a free client, and checks each against {@code contract/} (see {@link Contract}).
 */
@EnabledIfEnvironmentVariable(named = TestDatabase.URL_ENV, matches = ".+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ContractTest {
    static final String PASSWORD = "correct horse battery";
    static final FakeStripe stripe = new FakeStripe();

    @Value("${local.server.port}")
    int port;

    @Autowired ObjectMapper mapper;
    @Autowired FeedRepository feed;
    @Autowired FormRepository form;
    @Autowired SelectionRepository selections;
    @Autowired SelectionPipeline pipeline;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) throws IOException {
        stripe.start();
        r.add("spring.datasource.url", () -> System.getenv(TestDatabase.URL_ENV));
        r.add("spring.datasource.username", () -> System.getenv("ARION_TEST_APP_USER"));
        r.add("spring.datasource.password", () -> System.getenv("ARION_TEST_APP_PASSWORD"));
        r.add("ARION_MIGRATOR_USER", () -> System.getenv("ARION_TEST_OWNER_USER"));
        r.add("ARION_MIGRATOR_PASSWORD", () -> System.getenv("ARION_TEST_OWNER_PASSWORD"));
        r.add("arion.jobs.enabled", () -> "false");
        r.add("arion.events.enabled", () -> "false");
        r.add("arion.billing.secret-key", () -> "sk_test_fake");
        r.add("arion.billing.price", () -> "price_test");
        r.add("arion.billing.webhook-secret", () -> "whsec_test");
        r.add("arion.billing.api", stripe::url);
    }

    @AfterAll
    static void stopStripe() {
        stripe.stop();
    }

    static String fixture(String name) {
        try (InputStream in = ContractTest.class.getResourceAsStream("/ladbrokes/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void everyResponseTheAppReadsKeepsItsShape() throws Exception {
        var db = TestDatabase.fresh();
        Feed.Event open = LadbrokesMapper.event(mapper.readTree(fixture("event_open.json")));
        UUID race = open.id();
        feed.saveMeetings(LadbrokesMapper.meetings(mapper.readTree(fixture("meetings.json"))));
        feed.saveEvent(open);
        LocalDate day =
                db.owner.queryForObject(
                        """
                        SELECT m.meet_date FROM arion.race r JOIN arion.meeting m USING (meeting_id)
                        WHERE r.race_id = ?
                        """,
                        LocalDate.class,
                        race);
        form.saveForm(race, day, FormGuideMapper.page(fixture("form_page.html"), mapper));
        assertThat(pipeline.select(race, open.advertisedStart().minus(Duration.ofHours(1)), true))
                .isPositive();
        UUID top =
                db.owner.queryForObject(
                        "SELECT runner_id FROM arion.selection WHERE race_id = ? AND kind = 'top'",
                        UUID.class,
                        race);
        feed.saveEvent(resulted(open, top));
        selections.settle(race);
        // A price move and a scratching, so their live frames are recorded too.
        db.owner.update("UPDATE arion.runner_price SET win = win + 0.4 WHERE runner_id = ?", top);
        db.owner.update(
                """
                UPDATE arion.runner SET scratched_at = now() WHERE runner_id = (
                  SELECT runner_id FROM arion.runner WHERE race_id = ? AND scratched_at IS NULL
                    AND runner_id NOT IN (SELECT runner_id FROM arion.result_place WHERE race_id = ?)
                  ORDER BY number DESC LIMIT 1)
                """,
                race,
                race);
        assertThat(db.count("SELECT count(*) FROM arion.selection_settlement")).isPositive();

        var member = signUp("member@example.com");
        long memberId =
                db.owner.queryForObject(
                        "SELECT user_id FROM arion.app_user WHERE email = 'member@example.com'",
                        Long.class);
        db.owner.update(
                """
                INSERT INTO arion.subscription(user_id, customer_id, subscription_id, status,
                                               price_id, current_period_end)
                VALUES (?, 'cus_member', 'sub_member', 'active', 'price_test',
                        now() + interval '30 days')
                """,
                memberId);
        long horse =
                db.owner.queryForObject(
                        "SELECT horse_id FROM arion.runner WHERE race_id = ? ORDER BY number LIMIT 1",
                        Long.class,
                        race);
        String horseName =
                db.owner.queryForObject(
                        "SELECT name FROM arion.horse WHERE horse_id = ?", String.class, horse);
        ok(
                member.post(
                        "/api/v1/blackbook",
                        "{\"type\":\"horse\",\"subjectId\":" + horse + ",\"note\":\"Watch\"}"));
        db.app.update(
                """
                INSERT INTO arion.alert(user_id, kind, race_id, title, body, dedupe_key)
                VALUES (?, 'entry', ?, 'Entered', 'Your horse is entered.', 'contract:1')
                """,
                memberId,
                race);

        var free = signUp("free@example.com");
        String q = horseName.substring(0, 3).toLowerCase();

        var samples = new LinkedHashMap<String, HttpResponse<String>>();
        samples.put("profile", member.get("/api/v1/me"));
        samples.put("profile-free", free.get("/api/v1/me"));
        samples.put("meetings", member.get("/api/v1/meetings?date=" + day));
        samples.put("race-card", member.get("/api/v1/races/" + race));
        samples.put("race-card-free", free.get("/api/v1/races/" + race));
        samples.put("speed-map", member.get("/api/v1/races/" + race + "/speedmap"));
        samples.put("selections", member.get("/api/v1/selections?date=" + day));
        samples.put("selections-free", free.get("/api/v1/selections?date=" + day));
        samples.put("results", member.get("/api/v1/results?date=" + day));
        samples.put("blackbook", member.get("/api/v1/blackbook"));
        samples.put("blackbook-search", member.get("/api/v1/blackbook/search?type=horse&q=" + q));
        samples.put("alerts", member.get("/api/v1/alerts"));
        samples.put("billing", member.get("/api/v1/billing"));
        samples.put("billing-free", free.get("/api/v1/billing"));
        samples.put("billing-redirect", free.post("/api/v1/billing/checkout", null));

        db.owner.queryForObject(
                "SELECT arion.set_role('member@example.com', 'ADMIN')", Boolean.class);
        var admin = new TestClient(port);
        admin.csrf();
        ok(admin.post("/api/v1/auth/login", login("member@example.com")));
        samples.put("admin-health", admin.get("/api/v1/admin/health"));

        for (var s : samples.entrySet()) {
            Contract.check(s.getKey(), ok(s.getValue()).body());
        }

        // Live frames: one of each kind this race day produced, as the stream sends them, plus
        // the teaser a free client gets. The `alert` frame carries an inbox item.
        Map<String, ObjectNode> frames = new LinkedHashMap<>();
        for (DomainEvent e : events(db, race)) {
            frames.computeIfAbsent(e.kind(), k -> frame(LiveHub.frameFor(e, true)));
            if (e.kind().equals(DomainEvent.SELECTION_PUBLISHED)) {
                frames.computeIfAbsent(
                        "selection_published-free", k -> frame(LiveHub.frameFor(e, false)));
            }
        }
        var inboxItem = mapper.readTree(samples.get("alerts").body()).get("alerts").get(0);
        frames.put("alert", frame(new LiveHub.Frame(0, "alert", inboxItem.toString())));
        assertThat(frames)
                .containsKeys(
                        "price_moved",
                        "runner_scratched",
                        "runner_accepted",
                        "race_status",
                        "result_posted",
                        "selection_published",
                        "selection_published-free",
                        "alert");
        for (var f : frames.entrySet()) Contract.check("frame-" + f.getKey(), f.getValue());
    }

    /**
     * The same race, run: the top pick wins (so settlement pays), with places and dividends. Built
     * from the open event, as the fixtures' final event is a different race.
     */
    private static Feed.Event resulted(Feed.Event open, UUID top) {
        var others =
                open.entrants().stream()
                        .filter(e -> !e.scratched() && !e.id().equals(top))
                        .toList();
        return new Feed.Event(
                open.id(),
                open.meetingId(),
                open.meetingName(),
                open.number(),
                open.name(),
                Feed.Status.FINAL,
                open.advertisedStart(),
                open.advertisedStart(),
                open.distance(),
                open.trackCondition(),
                open.rail(),
                open.prizeTotal(),
                3,
                null,
                open.entrants(),
                List.of(
                        new Feed.Placing(top, 1, BigDecimal.ZERO),
                        new Feed.Placing(others.get(0).id(), 2, new BigDecimal("0.5")),
                        new Feed.Placing(others.get(1).id(), 3, new BigDecimal("1.75"))),
                List.of(
                        new Feed.Dividend("win", "NSW", "1", new BigDecimal("3.40")),
                        new Feed.Dividend("place", "NSW", "1", new BigDecimal("1.50")),
                        new Feed.Dividend("quinella", "NSW", "1-2", new BigDecimal("12.80"))));
    }

    private TestClient signUp(String email) throws Exception {
        var c = new TestClient(port);
        c.csrf();
        ok(
                c.post(
                        "/api/v1/auth/register",
                        "{\"email\":\""
                                + email
                                + "\",\"password\":\""
                                + PASSWORD
                                + "\",\"displayName\":\"Contract Client\"}"));
        return c;
    }

    private static String login(String email) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}";
    }

    private static HttpResponse<String> ok(HttpResponse<String> res) {
        assertThat(res.statusCode()).as(res.uri() + ": " + res.body()).isBetween(200, 299);
        return res;
    }

    private List<DomainEvent> events(TestDatabase db, UUID race) {
        return db.owner.query(
                """
                SELECT event_id, kind::text, race_id, runner_id, payload::text, created_at
                FROM arion.domain_event WHERE race_id = ? ORDER BY event_id
                """,
                (rs, i) ->
                        new DomainEvent(
                                rs.getLong(1),
                                rs.getString(2),
                                rs.getObject(3, UUID.class),
                                rs.getObject(4, UUID.class),
                                rs.getString(5),
                                rs.getTimestamp(6).toInstant()),
                race);
    }

    /** A frame as the app receives it: the event name, and its data parsed. */
    private ObjectNode frame(LiveHub.Frame f) {
        var node = mapper.createObjectNode();
        node.put("event", f.event());
        node.set("data", mapper.readTree(f.data()));
        return node;
    }
}
