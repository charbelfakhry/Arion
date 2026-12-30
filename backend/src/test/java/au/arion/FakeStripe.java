package au.arion;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Stripe's API as far as Arion uses it, recording every call. */
public final class FakeStripe {
    public record Call(String authorization, String idempotencyKey, Map<String, String> form) {}

    final Map<String, List<Call>> calls = new ConcurrentHashMap<>();
    HttpServer server;

    public void start() throws IOException {
        if (server != null) return;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    public void stop() {
        server.stop(0);
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public List<Call> calls(String key) {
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
