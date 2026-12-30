package au.arion;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** A browser-like client: cookies, and the CSRF header on changes. */
public final class TestClient {
    private final int port;

    public TestClient(int port) {
        this.port = port;
    }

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

    public void csrf() throws Exception {
        assertThat(get("/api/v1/auth/csrf").statusCode()).isEqualTo(204);
    }

    public String csrfToken() {
        return cookies.getCookieStore().getCookies().stream()
                .filter(k -> k.getName().equals("XSRF-TOKEN"))
                .map(HttpCookie::getValue)
                .filter(v -> !v.isEmpty())
                .findFirst()
                .orElse(null);
    }

    public HttpResponse<String> get(String path) throws Exception {
        return http.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    public HttpResponse<String> post(String path, String json) throws Exception {
        return send("POST", path, json, true);
    }

    public HttpResponse<String> send(String method, String path, String json, boolean withToken)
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
    public HttpResponse<String> webhook(String body, String signature) throws Exception {
        var b =
                request("/api/v1/billing/webhook")
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body));
        if (signature != null) b.header("Stripe-Signature", signature);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }
}
