package au.arion.billing;

import static org.assertj.core.api.Assertions.assertThat;

import au.arion.TestDatabase;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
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
 * Paid access end to end, with Stripe replaced by a local fake: a free client sees selection
 * teasers, Checkout creates the customer once, only a correctly signed webhook grants access (after
 * re-reading the subscription from Stripe), and closing the account cancels the subscription.
 */
@EnabledIfEnvironmentVariable(named = TestDatabase.URL_ENV, matches = ".+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BillingApiTest {
    static final ZoneId SYDNEY = ZoneId.of("Australia/Sydney");
    static final String RACE = "00000000-0000-0000-0000-0000000000b2";
    static final String RUNNER = "00000000-0000-0000-0000-0000000000c2";
    static final String WEBHOOK_SECRET = "whsec_test_secret";
    static final String PASSWORD = "correct horse battery";
    static final FakeStripe stripe = new FakeStripe();
    static TestDatabase db;
    static final Client client = new Client();

    @Value("${local.server.port}")
    int port;

    @Autowired ObjectMapper mapper;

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
        r.add("arion.billing.webhook-secret", () -> WEBHOOK_SECRET);
        r.add("arion.billing.api", stripe::url);
        r.add("arion.billing.public-url", () -> "https://arion.test");
    }

    @BeforeAll
    static void seed() {
        db = TestDatabase.fresh();
        db.owner.update(
                "INSERT INTO arion.venue(name, state, country) VALUES ('Pay Park', 'VIC', 'AUS')");
        db.owner.update(
                """
                INSERT INTO arion.meeting(meeting_id, venue_id, meet_date)
                SELECT '00000000-0000-0000-0000-0000000000a2', venue_id, ? FROM arion.venue
                """,
                LocalDate.now(SYDNEY));
        db.owner.execute(
                """
                INSERT INTO arion.race(race_id, meeting_id, race_number, name, distance, start_time)
                VALUES ('%1$s', '00000000-0000-0000-0000-0000000000a2', 1, 'Paid Plate', 1200,
                        now() + interval '50 minutes');
                INSERT INTO arion.horse(source_id, name) VALUES ('p1', 'Gamma Ray');
                INSERT INTO arion.runner(runner_id, race_id, horse_id, number, barrier)
                SELECT '%2$s', '%1$s', horse_id, 1, 1 FROM arion.horse;
                INSERT INTO arion.selection_run(race_id, cutoff_at, engine_version, model_mode)
                VALUES ('%1$s', now(), 'test', 'off');
                INSERT INTO arion.rule_outcome(run_id, rule, runner_id, score, reason)
                SELECT run_id, 'speed_edge', '%2$s', 1, 'fastest figure' FROM arion.selection_run;
                INSERT INTO arion.selection(race_id, run_id, kind, runner_id, confidence, price,
                                            probability, rationale)
                SELECT '%1$s', run_id, 'top', '%2$s', 'high', 3.40, 0.35, 'clear on figures'
                FROM arion.selection_run;
                """
                        .formatted(RACE, RUNNER));
    }

    @AfterAll
    static void stopStripe() {
        stripe.stop();
    }

    @Test
    @Order(1)
    void aFreeClientSeesThatASelectionExistsButNotWhichRunner() throws Exception {
        client.csrf();
        var reg =
                client.post(
                        "/api/v1/auth/register",
                        "{\"email\":\"payer@example.com\",\"password\":\""
                                + PASSWORD
                                + "\",\"displayName\":\"Payer\"}");
        assertThat(reg.statusCode()).isEqualTo(201);
        assertThat(json(reg).get("premium").asBoolean()).isFalse();

        JsonNode status = json(client.get("/api/v1/billing"));
        assertThat(status.get("enabled").asBoolean()).isTrue();
        assertThat(status.get("premium").asBoolean()).isFalse();
        assertThat(status.get("status").asString()).isEqualTo("none");
        assertThat(status.get("plan").get("amount").asLong()).isEqualTo(1999);
        assertThat(status.get("plan").get("interval").asString()).isEqualTo("month");

        var card = client.get("/api/v1/races/" + RACE);
        assertThat(card.body()).doesNotContain("clear on figures", "fastest figure");
        JsonNode pick = json(card).get("selections").get(0);
        assertThat(pick.get("locked").asBoolean()).isTrue();
        assertThat(pick.get("confidence").asString()).isEqualTo("high");
        assertThat(pick.get("runnerId").isNull()).isTrue();
        assertThat(json(card).get("analysis").isNull()).isTrue();

        String day = LocalDate.now(SYDNEY).toString();
        var selections = client.get("/api/v1/selections?date=" + day);
        assertThat(selections.body()).doesNotContain("Gamma Ray", "clear on figures");
        assertThat(json(selections).get("selections").get(0).get("locked").asBoolean()).isTrue();
    }

    @Test
    @Order(2)
    void checkoutCreatesTheCustomerOnceAndSendsTheClientToStripe() throws Exception {
        var first = client.post("/api/v1/billing/checkout", null);
        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(json(first).get("url").asString()).isEqualTo("https://checkout.stripe.test/c1");
        var again = client.post("/api/v1/billing/checkout", null);
        assertThat(again.statusCode()).isEqualTo(200);

        assertThat(stripe.calls("POST /v1/customers")).hasSize(1);
        var customer = stripe.calls("POST /v1/customers").get(0);
        assertThat(customer.form()).containsEntry("email", "payer@example.com");
        assertThat(customer.idempotencyKey()).startsWith("arion-customer-");
        assertThat(customer.authorization()).isEqualTo("Bearer sk_test_fake");
        var checkout = stripe.calls("POST /v1/checkout/sessions").get(0);
        assertThat(checkout.form())
                .containsEntry("mode", "subscription")
                .containsEntry("customer", "cus_test1")
                .containsEntry("line_items[0][price]", "price_test")
                .containsEntry("success_url", "https://arion.test/?checkout=success#/account");
        assertThat(
                        db.owner.queryForObject(
                                "SELECT customer_id FROM arion.subscription", String.class))
                .isEqualTo("cus_test1");

        var portal = client.post("/api/v1/billing/portal", null);
        assertThat(json(portal).get("url").asString()).isEqualTo("https://billing.stripe.test/p1");
    }

    @Test
    @Order(3)
    void onlyACorrectlySignedWebhookIsAccepted() throws Exception {
        var anon = new Client();
        String body = event("evt_forged");
        assertThat(anon.webhook(body, "t=1,v1=00").statusCode()).isEqualTo(400);
        String stale =
                WebhookSignature.header(body, WEBHOOK_SECRET, Instant.now().minusSeconds(900));
        assertThat(anon.webhook(body, stale).statusCode()).isEqualTo(400);
        assertThat(anon.webhook(body, null).statusCode()).isEqualTo(400);
        assertThat(stripe.calls("GET /v1/subscriptions/sub_test1")).isEmpty();
        assertThat(json(client.get("/api/v1/me")).get("premium").asBoolean()).isFalse();
    }

    @Test
    @Order(4)
    void aSignedWebhookGrantsAccessOnceFromStripesOwnRecord() throws Exception {
        var anon = new Client();
        String body = event("evt_paid");
        String signature = WebhookSignature.header(body, WEBHOOK_SECRET, Instant.now());
        assertThat(anon.webhook(body, signature).statusCode()).isEqualTo(200);
        assertThat(anon.webhook(body, signature).statusCode()).isEqualTo(200);
        // The event's own body is never trusted for status; Stripe is asked, and only once.
        assertThat(stripe.calls("GET /v1/subscriptions/sub_test1")).hasSize(1);

        assertThat(json(client.get("/api/v1/me")).get("premium").asBoolean()).isTrue();
        JsonNode status = json(client.get("/api/v1/billing"));
        assertThat(status.get("status").asString()).isEqualTo("active");
        assertThat(status.get("renewsAt").isNull()).isFalse();

        JsonNode pick = json(client.get("/api/v1/races/" + RACE)).get("selections").get(0);
        assertThat(pick.get("locked").asBoolean()).isFalse();
        assertThat(pick.get("runnerId").asString()).isEqualTo(RUNNER);
        assertThat(pick.get("rationale").asString()).isEqualTo("clear on figures");

        assertThat(client.post("/api/v1/billing/checkout", null).statusCode()).isEqualTo(409);
    }

    @Test
    @Order(5)
    void closingTheAccountCancelsTheSubscriptionFirst() throws Exception {
        var res = client.send("DELETE", "/api/v1/me", "{\"password\":\"" + PASSWORD + "\"}", true);
        assertThat(res.statusCode()).isEqualTo(204);
        assertThat(stripe.calls("DELETE /v1/subscriptions/sub_test1")).hasSize(1);
        assertThat(db.count("SELECT count(*) FROM arion.subscription")).isZero();
        assertThat(db.count("SELECT count(*) FROM arion.app_user")).isZero();
    }

    static String event(String id) {
        return """
               {"id":"%s","object":"event","type":"customer.subscription.created",
                "data":{"object":{"object":"subscription","id":"sub_test1",
                                  "customer":"cus_test1","status":"canceled"}}}
               """
                .formatted(id);
    }

    JsonNode json(HttpResponse<String> res) {
        assertThat(res.statusCode()).as(res.body()).isBetween(200, 299);
        return mapper.readTree(res.body());
    }

    /** Stripe's API as far as Arion uses it, recording every call. */
    static final class FakeStripe {
        record Call(String authorization, String idempotencyKey, Map<String, String> form) {}

        final Map<String, List<Call>> calls = new ConcurrentHashMap<>();
        HttpServer server;

        void start() throws IOException {
            if (server != null) return;
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", this::handle);
            server.start();
        }

        void stop() {
            server.stop(0);
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        List<Call> calls(String key) {
            return calls.getOrDefault(key, List.of());
        }

        private void handle(HttpExchange x) throws IOException {
            String key = x.getRequestMethod() + " " + x.getRequestURI().getPath();
            String body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            calls.computeIfAbsent(key, k -> new CopyOnWriteArrayList<>())
                    .add(
                            new Call(
                                    x.getRequestHeaders().getFirst("Authorization"),
                                    x.getRequestHeaders().getFirst("Idempotency-Key"),
                                    form(body)));
            long periodEnd = Instant.now().plus(Duration.ofDays(30)).getEpochSecond();
            String subscription =
                    """
                    {"id":"sub_test1","object":"subscription","customer":"cus_test1",
                     "status":"%s","cancel_at_period_end":false,
                     "items":{"data":[{"current_period_end":%d,"price":{"id":"price_test"}}]}}
                    """;
            String reply =
                    switch (key) {
                        case "POST /v1/customers" -> "{\"id\":\"cus_test1\"}";
                        case "POST /v1/checkout/sessions" ->
                                "{\"url\":\"https://checkout.stripe.test/c1\"}";
                        case "POST /v1/billing_portal/sessions" ->
                                "{\"url\":\"https://billing.stripe.test/p1\"}";
                        case "GET /v1/subscriptions/sub_test1" ->
                                subscription.formatted("active", periodEnd);
                        case "DELETE /v1/subscriptions/sub_test1" ->
                                subscription.formatted("canceled", periodEnd);
                        case "GET /v1/prices/price_test" ->
                                """
                                {"id":"price_test","unit_amount":1999,"currency":"aud",
                                 "recurring":{"interval":"month"}}
                                """;
                        default -> null;
                    };
            byte[] out =
                    (reply == null ? "{\"error\":{\"message\":\"no such route\"}}" : reply)
                            .getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().add("Content-Type", "application/json");
            x.sendResponseHeaders(reply == null ? 404 : 200, out.length);
            x.getResponseBody().write(out);
            x.close();
        }

        private static Map<String, String> form(String body) {
            var out = new java.util.LinkedHashMap<String, String>();
            if (body.isEmpty()) return out;
            for (String pair : body.split("&")) {
                int eq = pair.indexOf('=');
                out.put(
                        URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
            }
            return out;
        }
    }

    /** A browser-like client: cookies, and the CSRF header on changes. */
    static final class Client {
        static int port;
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
        }

        String csrfToken() {
            return cookies.getCookieStore().getCookies().stream()
                    .filter(k -> k.getName().equals("XSRF-TOKEN"))
                    .map(HttpCookie::getValue)
                    .filter(v -> !v.isEmpty())
                    .findFirst()
                    .orElse(null);
        }

        HttpResponse<String> get(String path) throws Exception {
            return http.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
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

        /** As Stripe sends it: no session, no CSRF token. */
        HttpResponse<String> webhook(String body, String signature) throws Exception {
            var b =
                    request("/api/v1/billing/webhook")
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(body));
            if (signature != null) b.header("Stripe-Signature", signature);
            return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @org.junit.jupiter.api.BeforeEach
    void port() {
        Client.port = port;
    }
}
