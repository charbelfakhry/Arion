package au.arion;

import static org.assertj.core.api.Assertions.assertThat;

import au.arion.events.LiveHub;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.math.BigInteger;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The client API end to end: the real server on a random port, sessions in Postgres, CSRF, the
 * login throttle, roles, every read model, the blackbook, the inbox, push registration and the
 * alert stream, driven over HTTP the way the web app drives it.
 */
@EnabledIfEnvironmentVariable(named = TestDatabase.URL_ENV, matches = ".+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ApiTest {
    static final ZoneId SYDNEY = ZoneId.of("Australia/Sydney");
    static final UUID RACE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
    static final String PASSWORD = "correct horse battery";
    static TestDatabase db;

    @Value("${local.server.port}")
    int port;

    @Autowired ObjectMapper mapper;
    @Autowired LiveHub hub;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) throws Exception {
        r.add("spring.datasource.url", () -> System.getenv(TestDatabase.URL_ENV));
        r.add("spring.datasource.username", () -> System.getenv("ARION_TEST_APP_USER"));
        r.add("spring.datasource.password", () -> System.getenv("ARION_TEST_APP_PASSWORD"));
        r.add("ARION_MIGRATOR_USER", () -> System.getenv("ARION_TEST_OWNER_USER"));
        r.add("ARION_MIGRATOR_PASSWORD", () -> System.getenv("ARION_TEST_OWNER_PASSWORD"));
        r.add("arion.jobs.enabled", () -> "false");
        r.add("arion.events.enabled", () -> "false");
        var g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        var vapid = g.generateKeyPair();
        r.add("arion.push.public-key", () -> b64(raw((ECPublicKey) vapid.getPublic())));
        r.add(
                "arion.push.private-key",
                () -> b64(fixed(((ECPrivateKey) vapid.getPrivate()).getS())));
        r.add("arion.push.subject", () -> "https://arion.test");
    }

    @BeforeAll
    static void seed() {
        db = TestDatabase.fresh();
        db.owner.update(
                "INSERT INTO arion.venue(name, state, country) VALUES ('Test Park', 'NSW', 'AUS')");
        db.owner.update(
                """
                INSERT INTO arion.meeting(meeting_id, venue_id, meet_date)
                SELECT '00000000-0000-0000-0000-0000000000a1', venue_id, ? FROM arion.venue
                """,
                LocalDate.now(SYDNEY));
        db.owner.execute(
                """
                INSERT INTO arion.race(race_id, meeting_id, race_number, name, distance, start_time)
                VALUES ('00000000-0000-0000-0000-0000000000b1',
                        '00000000-0000-0000-0000-0000000000a1', 1, 'Test Plate', 1200,
                        now() + interval '2 hours');
                INSERT INTO arion.horse(source_id, name) VALUES ('h1', 'Alpha Centauri'), ('h2', 'Beta Max');
                INSERT INTO arion.jockey(name) VALUES ('Jo Rider');
                INSERT INTO arion.runner(runner_id, race_id, horse_id, jockey_id, number, barrier,
                                         settle_lengths)
                SELECT ('00000000-0000-0000-0000-0000000000c' || n)::uuid,
                       '00000000-0000-0000-0000-0000000000b1', horse_id,
                       (SELECT jockey_id FROM arion.jockey), n, n, n * 0.5
                FROM arion.horse, LATERAL (SELECT right(source_id, 1)::int AS n) x;
                INSERT INTO arion.runner_price(runner_id, race_id, win, place, open_win)
                VALUES ('00000000-0000-0000-0000-0000000000c1',
                        '00000000-0000-0000-0000-0000000000b1', 3.5, 1.5, 4.0);
                """);
        // A separate transaction, so the second tick has its own timestamp.
        db.owner.update("UPDATE arion.runner_price SET win = 3.2");
    }

    @Test
    @Order(1)
    void everyApiNeedsASessionAndEveryChangeACsrfToken() throws Exception {
        var anon = new Client();
        assertThat(anon.get("/api/v1/me").statusCode()).isEqualTo(401);
        assertThat(anon.get("/api/v1/meetings").statusCode()).isEqualTo(401);
        assertThat(anon.get("/api/v1/stream").statusCode()).isEqualTo(401);
        // No token: refused before any account is made.
        var noToken =
                anon.send("POST", "/api/v1/auth/register", register("first@example.com"), false);
        assertThat(noToken.statusCode()).isEqualTo(403);
        assertThat(db.count("SELECT count(*) FROM arion.app_user")).isZero();
    }

    @Test
    @Order(1)
    void everyResponseLocksThePageToArionsOwnFiles() throws Exception {
        var res = new Client().get("/api/v1/auth/csrf");
        var csp = res.headers().firstValue("Content-Security-Policy").orElseThrow();
        assertThat(csp)
                .contains("default-src 'self'")
                .contains("script-src 'self' 'wasm-unsafe-eval';")
                .contains("connect-src 'self'")
                .contains("frame-ancestors 'none'")
                .doesNotContain(" 'unsafe-eval'", "*");
        assertThat(res.headers().firstValue("Permissions-Policy").orElseThrow())
                .contains("camera=()");
        assertThat(res.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
    }

    @Test
    @Order(2)
    void registeringSignsInWithAHardenedSessionCookie() throws Exception {
        var c = new Client();
        c.csrf();
        String before = c.csrfToken();
        var res = c.post("/api/v1/auth/register", register("Punter@Example.com"));
        assertThat(res.statusCode()).isEqualTo(201);
        JsonNode me = mapper.readTree(res.body());
        assertThat(me.get("email").asString()).isEqualTo("Punter@Example.com");
        assertThat(me.get("role").asString()).isEqualTo("USER");
        assertThat(me.has("password_hash") || res.body().contains("argon2")).isFalse();

        String cookie =
                res.headers().allValues("Set-Cookie").stream()
                        .filter(h -> h.startsWith("arion_session="))
                        .findFirst()
                        .orElseThrow();
        assertThat(cookie).contains("HttpOnly").containsIgnoringCase("SameSite=Lax");
        // Sign-in rotates the CSRF token.
        assertThat(c.csrfToken()).isNotNull().isNotEqualTo(before);
        assertThat(
                        db.count(
                                "SELECT count(*) FROM arion.spring_session WHERE principal_name = ?",
                                Long.toString(me.get("id").asLong())))
                .isEqualTo(1);
        assertThat(
                        db.owner.queryForObject(
                                "SELECT password_hash FROM arion.app_user", String.class))
                .startsWith("$argon2id$");

        assertThat(c.get("/api/v1/me").statusCode()).isEqualTo(200);
        var dup = new Client();
        dup.csrf();
        assertThat(dup.post("/api/v1/auth/register", register("punter@example.com")).statusCode())
                .isEqualTo(409);
        var weak = new Client();
        weak.csrf();
        assertThat(
                        weak.post(
                                        "/api/v1/auth/register",
                                        "{\"email\":\"weak@example.com\",\"password\":\"short\",\"displayName\":\"W\"}")
                                .statusCode())
                .isEqualTo(400);

        var patched = c.send("PATCH", "/api/v1/me", "{\"notifySelections\":false}", true);
        assertThat(mapper.readTree(patched.body()).get("notifySelections").asBoolean()).isFalse();

        assertThat(c.post("/api/v1/auth/logout", "").statusCode()).isEqualTo(204);
        assertThat(c.get("/api/v1/me").statusCode()).isEqualTo(401);
    }

    @Test
    @Order(3)
    void wrongPasswordsAreThrottledPerAccount() throws Exception {
        var c = new Client();
        c.csrf();
        for (int i = 0; i < 5; i++) {
            var res = c.post("/api/v1/auth/login", login("punter@example.com", "wrong password!"));
            assertThat(res.statusCode()).isEqualTo(401);
        }
        var locked = c.post("/api/v1/auth/login", login("punter@example.com", PASSWORD));
        assertThat(locked.statusCode()).isEqualTo(429);
        assertThat(locked.headers().firstValue("Retry-After")).isPresent();
        // An unknown account gets the same answer as a wrong password.
        var unknown = c.post("/api/v1/auth/login", login("nobody@example.com", PASSWORD));
        assertThat(unknown.statusCode()).isEqualTo(401);
    }

    @Test
    @Order(4)
    void raceDayReadsCarryTheClientsBlackbook() throws Exception {
        var c = signUp("reader@example.com");
        String day = LocalDate.now(SYDNEY).toString();

        JsonNode meetings = mapper.readTree(c.get("/api/v1/meetings?date=" + day).body());
        assertThat(meetings).hasSize(1);
        assertThat(meetings.get(0).get("venue").asString()).isEqualTo("Test Park");
        assertThat(meetings.get(0).get("races").get(0).get("id").asString())
                .isEqualTo(RACE.toString());

        // Search is a case-insensitive prefix, and LIKE wildcards are literal.
        JsonNode found = mapper.readTree(c.get("/api/v1/blackbook/search?type=horse&q=alp").body());
        assertThat(found).hasSize(1);
        assertThat(mapper.readTree(c.get("/api/v1/blackbook/search?type=horse&q=%25a").body()))
                .isEmpty();
        long horseId = found.get(0).get("id").asLong();
        var follow =
                c.post(
                        "/api/v1/blackbook",
                        "{\"type\":\"horse\",\"subjectId\":"
                                + horseId
                                + ",\"note\":\" maps well \",\"alerts\":{\"jump\":true}}");
        assertThat(follow.statusCode()).isEqualTo(201);
        JsonNode entry = mapper.readTree(follow.body());
        assertThat(entry.get("note").asString()).isEqualTo("maps well");
        assertThat(entry.get("alerts").get("jump").asBoolean()).isTrue();
        assertThat(entry.get("next").get("raceId").asString()).isEqualTo(RACE.toString());
        assertThat(
                        c.post(
                                        "/api/v1/blackbook",
                                        "{\"type\":\"horse\",\"subjectId\":" + horseId + "}")
                                .statusCode())
                .isEqualTo(409);
        assertThat(
                        c.post("/api/v1/blackbook", "{\"type\":\"trainer\",\"subjectId\":999999}")
                                .statusCode())
                .isEqualTo(404);

        var card = c.get("/api/v1/races/" + RACE);
        assertThat(card.statusCode()).isEqualTo(200);
        JsonNode race = mapper.readTree(card.body());
        JsonNode first = race.get("runners").get(0);
        assertThat(first.get("horse").asString()).isEqualTo("Alpha Centauri");
        assertThat(first.get("followed").get(0).asString()).isEqualTo("horse");
        assertThat(first.get("price").get("win").decimalValue()).isEqualByComparingTo("3.2");
        assertThat(first.get("flucs")).hasSize(2);
        assertThat(race.get("runners").get(1).get("followed")).isEmpty();

        // Unchanged card: revalidates to a 304 with no body.
        String etag = card.headers().firstValue("ETag").orElseThrow();
        var again = c.get("/api/v1/races/" + RACE, "If-None-Match", etag);
        assertThat(again.statusCode()).isEqualTo(304);
        assertThat(c.get("/api/v1/races/" + UUID.randomUUID()).statusCode()).isEqualTo(404);

        JsonNode map = mapper.readTree(c.get("/api/v1/races/" + RACE + "/speedmap").body());
        assertThat(map.get("pace").asString()).isEqualTo("genuine");
        assertThat(map.get("runners").get(0).get("order").asInt()).isEqualTo(1);

        JsonNode selections = mapper.readTree(c.get("/api/v1/selections?date=" + day).body());
        assertThat(selections.get("summary").get("count").asInt()).isZero();
        assertThat(mapper.readTree(c.get("/api/v1/results?date=" + day).body())).isEmpty();

        long entryId = entry.get("id").asLong();
        var changed =
                c.send(
                        "PATCH",
                        "/api/v1/blackbook/" + entryId,
                        "{\"note\":\"\",\"alerts\":{\"scratch\":false}}",
                        true);
        JsonNode after = mapper.readTree(changed.body());
        assertThat(after.get("note").isNull()).isTrue();
        assertThat(after.get("alerts").get("scratch").asBoolean()).isFalse();
        assertThat(after.get("alerts").get("jump").asBoolean()).isTrue();

        // Another client can neither see nor change it.
        var other = signUp("other@example.com");
        assertThat(mapper.readTree(other.get("/api/v1/blackbook").body())).isEmpty();
        assertThat(other.send("DELETE", "/api/v1/blackbook/" + entryId, null, true).statusCode())
                .isEqualTo(404);
        assertThat(c.send("DELETE", "/api/v1/blackbook/" + entryId, null, true).statusCode())
                .isEqualTo(204);
    }

    @Test
    @Order(5)
    void theInboxPagesAndMarksRead() throws Exception {
        var c = signUp("inbox@example.com");
        long id = userId("inbox@example.com");
        for (int i = 0; i < 3; i++) {
            // Already pushed, so the push sweep leaves them alone.
            db.app.update(
                    """
                    INSERT INTO arion.alert(user_id, kind, race_id, title, body, dedupe_key, pushed_at)
                    VALUES (?, 'entry', ?, 'Title', 'Body', ?, now())
                    """,
                    id,
                    RACE,
                    "entry:" + i);
        }
        JsonNode page = mapper.readTree(c.get("/api/v1/alerts?limit=2").body());
        assertThat(page.get("unread").asInt()).isEqualTo(3);
        assertThat(page.get("alerts")).hasSize(2);
        assertThat(page.get("alerts").get(0).get("url").asString()).isEqualTo("/races/" + RACE);
        long next = page.get("next").asLong();
        JsonNode rest = mapper.readTree(c.get("/api/v1/alerts?limit=2&before=" + next).body());
        assertThat(rest.get("alerts")).hasSize(1);
        assertThat(rest.get("next").isNull()).isTrue();

        long newest = page.get("alerts").get(0).get("id").asLong();
        var read = c.post("/api/v1/alerts/read", "{\"upTo\":" + newest + "}");
        assertThat(mapper.readTree(read.body()).get("unread").asInt()).isZero();
        // Someone else's alerts are untouched by this client's "mark all read".
        assertThat(db.count("SELECT count(*) FROM arion.alert WHERE read_at IS NULL")).isZero();
    }

    @Test
    @Order(6)
    void pushRegistrationAcceptsOnlyBrowserPushServices() throws Exception {
        var c = signUp("push@example.com");
        JsonNode key = mapper.readTree(c.get("/api/v1/push/key").body());
        assertThat(Base64.getUrlDecoder().decode(key.get("publicKey").asString())).hasSize(65);

        var g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        String p256dh = b64(raw((ECPublicKey) g.generateKeyPair().getPublic()));
        String auth = b64(new byte[16]);
        String good =
                "{\"endpoint\":\"https://fcm.googleapis.com/fcm/send/abc\",\"keys\":{\"p256dh\":\""
                        + p256dh
                        + "\",\"auth\":\""
                        + auth
                        + "\"}}";
        assertThat(c.post("/api/v1/push/subscriptions", good).statusCode()).isEqualTo(201);
        String internal = good.replace("fcm.googleapis.com", "169.254.169.254");
        assertThat(c.post("/api/v1/push/subscriptions", internal).statusCode()).isEqualTo(400);
        assertThat(
                        c.send(
                                        "DELETE",
                                        "/api/v1/push/subscriptions",
                                        "{\"endpoint\":\"https://fcm.googleapis.com/fcm/send/abc\"}",
                                        true)
                                .statusCode())
                .isEqualTo(204);
        assertThat(db.count("SELECT count(*) FROM arion.push_subscription")).isZero();
    }

    @Test
    @Order(7)
    void theStreamCarriesTheClientsOwnAlerts() throws Exception {
        var c = signUp("live@example.com");
        long id = userId("live@example.com");
        // Async: the response may not start until the first frame, which this test triggers.
        var pending =
                c.http.sendAsync(
                        c.request("/api/v1/stream")
                                .header("Accept", "text/event-stream")
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofInputStream());
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (hub.subscribers() == 0 && System.nanoTime() < deadline) Thread.sleep(20);
        assertThat(hub.subscribers()).isEqualTo(1);
        hub.alert(id + 1000, "{\"title\":\"for-someone-else\"}");
        hub.alert(id, "{\"title\":\"for-live\"}");
        var stream = pending.get(5, TimeUnit.SECONDS);
        assertThat(stream.statusCode()).isEqualTo(200);
        try (var lines =
                new BufferedReader(new InputStreamReader(stream.body(), StandardCharsets.UTF_8))) {
            var seen =
                    CompletableFuture.supplyAsync(
                            () -> {
                                try {
                                    String line;
                                    while ((line = lines.readLine()) != null) {
                                        if (line.startsWith("data:")) return line;
                                    }
                                    return null;
                                } catch (Exception e) {
                                    return null;
                                }
                            });
            // The first frame is this client's alert, not the other one's.
            assertThat(seen.get(5, TimeUnit.SECONDS)).contains("for-live");
        }
    }

    @Test
    @Order(8)
    void onlyAdministratorsSeeHealthAndARoleChangeSignsOut() throws Exception {
        var c = signUp("ops@example.com");
        assertThat(c.get("/api/v1/admin/health").statusCode()).isEqualTo(403);
        assertThat(
                        db.owner.queryForObject(
                                "SELECT arion.set_role('ops@example.com', 'ADMIN')", Boolean.class))
                .isTrue();
        assertThat(c.get("/api/v1/me").statusCode()).isEqualTo(401);

        var admin = new Client();
        admin.csrf();
        assertThat(
                        admin.post("/api/v1/auth/login", login("ops@example.com", PASSWORD))
                                .statusCode())
                .isEqualTo(200);
        var health = admin.get("/api/v1/admin/health");
        assertThat(health.statusCode()).isEqualTo(200);
        JsonNode h = mapper.readTree(health.body());
        assertThat(h.get("status").asString()).isIn("ok", "degraded");
        assertThat(h.get("push").get("enabled").asBoolean()).isTrue();
        assertThat(h.get("races").get("upcoming24h").asInt()).isEqualTo(1);
    }

    @Test
    @Order(9)
    void aPasswordChangeEndsOtherSessionsAndClosingRemovesEverything() throws Exception {
        var phone = signUp("owner@example.com");
        var laptop = new Client();
        laptop.csrf();
        assertThat(
                        laptop.post("/api/v1/auth/login", login("owner@example.com", PASSWORD))
                                .statusCode())
                .isEqualTo(200);

        String change = "{\"current\":\"" + PASSWORD + "\",\"next\":\"a much longer passphrase\"}";
        assertThat(phone.post("/api/v1/me/password", change).statusCode()).isEqualTo(204);
        assertThat(phone.get("/api/v1/me").statusCode()).isEqualTo(200);
        assertThat(laptop.get("/api/v1/me").statusCode()).isEqualTo(401);

        assertThat(
                        phone.send("DELETE", "/api/v1/me", "{\"password\":\"wrong one\"}", true)
                                .statusCode())
                .isEqualTo(403);
        assertThat(
                        phone.send(
                                        "DELETE",
                                        "/api/v1/me",
                                        "{\"password\":\"a much longer passphrase\"}",
                                        true)
                                .statusCode())
                .isEqualTo(204);
        assertThat(
                        db.count(
                                "SELECT count(*) FROM arion.app_user WHERE email = 'owner@example.com'"))
                .isZero();
        var gone = new Client();
        gone.csrf();
        assertThat(
                        gone.post(
                                        "/api/v1/auth/login",
                                        login("owner@example.com", "a much longer passphrase"))
                                .statusCode())
                .isEqualTo(401);
    }

    // Helpers ----------------------------------------------------------------------------------

    Client signUp(String email) throws Exception {
        var c = new Client();
        c.csrf();
        var res = c.post("/api/v1/auth/register", register(email));
        assertThat(res.statusCode()).as(res.body()).isEqualTo(201);
        return c;
    }

    long userId(String email) {
        return db.app.queryForObject(
                "SELECT user_id FROM arion.app_user WHERE email = ?", Long.class, email);
    }

    static String register(String email) {
        return "{\"email\":\""
                + email
                + "\",\"password\":\""
                + PASSWORD
                + "\",\"displayName\":\"Tester\"}";
    }

    static String login(String email, String password) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    static String b64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static byte[] raw(ECPublicKey key) {
        var out = new byte[65];
        out[0] = 4;
        System.arraycopy(fixed(key.getW().getAffineX()), 0, out, 1, 32);
        System.arraycopy(fixed(key.getW().getAffineY()), 0, out, 33, 32);
        return out;
    }

    static byte[] fixed(BigInteger v) {
        byte[] b = v.toByteArray();
        var out = new byte[32];
        int n = Math.min(32, b.length);
        System.arraycopy(b, b.length - n, out, 32 - n, n);
        return out;
    }

    /** A browser: its own cookie jar, echoing the XSRF-TOKEN cookie on unsafe requests. */
    final class Client {
        final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        final HttpClient http =
                HttpClient.newBuilder()
                        .cookieHandler(cookies)
                        .connectTimeout(Duration.ofSeconds(5))
                        .build();

        HttpRequest.Builder request(String path) {
            return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .timeout(Duration.ofSeconds(10));
        }

        void csrf() throws Exception {
            assertThat(get("/api/v1/auth/csrf").statusCode()).isEqualTo(204);
            assertThat(csrfToken()).isNotNull();
        }

        String csrfToken() {
            return cookies.getCookieStore().getCookies().stream()
                    .filter(k -> k.getName().equals("XSRF-TOKEN"))
                    .map(HttpCookie::getValue)
                    .filter(v -> !v.isEmpty())
                    .findFirst()
                    .orElse(null);
        }

        HttpResponse<String> get(String path, String... headers) throws Exception {
            var b = request(path).GET();
            if (headers.length > 0) b.headers(headers);
            return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> post(String path, String json) throws Exception {
            return send("POST", path, json, true);
        }

        HttpResponse<String> send(String method, String path, String json, boolean withToken)
                throws Exception {
            var b =
                    request(path)
                            .method(
                                    method,
                                    json == null
                                            ? HttpRequest.BodyPublishers.noBody()
                                            : HttpRequest.BodyPublishers.ofString(json));
            if (json != null) b.header("Content-Type", "application/json");
            String token = csrfToken();
            if (withToken && token != null) b.header("X-XSRF-TOKEN", token);
            return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
