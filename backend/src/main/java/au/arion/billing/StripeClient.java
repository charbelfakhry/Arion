package au.arion.billing;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The only HTTP to Stripe: form-encoded requests with the secret key, a 10 s timeout, and an
 * idempotency key on every create so a retried request never makes a second customer. Card details
 * never pass through Arion; clients pay on Stripe's own Checkout page.
 */
@Component
class StripeClient {
    static final Duration TIMEOUT = Duration.ofSeconds(10);

    /** Stripe answered with an error, or could not be reached. */
    static final class StripeException extends RuntimeException {
        final int status;

        StripeException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final BillingSettings settings;
    private final ObjectMapper json;

    StripeClient(BillingSettings settings, ObjectMapper json) {
        this.settings = settings;
        this.json = json;
    }

    /** A customer for this client, created once whatever the retries. */
    String createCustomer(long userId, String email, String name) {
        var form = new LinkedHashMap<String, String>();
        form.put("email", email);
        form.put("name", name);
        form.put("metadata[user_id]", Long.toString(userId));
        // Retries of this call reuse the key; a reused user id (a reset database) does not.
        String key = "arion-customer-" + userId + "-" + Integer.toHexString(email.hashCode());
        return post("/v1/customers", form, key).path("id").asString();
    }

    /** A Checkout page for the subscription; returns its URL. */
    String checkout(long userId, String customerId, String successUrl, String cancelUrl) {
        var form = new LinkedHashMap<String, String>();
        form.put("mode", "subscription");
        form.put("customer", customerId);
        form.put("client_reference_id", Long.toString(userId));
        form.put("line_items[0][price]", settings.priceId());
        form.put("line_items[0][quantity]", "1");
        form.put("subscription_data[metadata][user_id]", Long.toString(userId));
        form.put("allow_promotion_codes", "true");
        form.put("success_url", successUrl);
        form.put("cancel_url", cancelUrl);
        return post("/v1/checkout/sessions", form, null).path("url").asString();
    }

    /** Stripe's billing portal for this customer; returns its URL. */
    String portal(String customerId, String returnUrl) {
        var form = new LinkedHashMap<String, String>();
        form.put("customer", customerId);
        form.put("return_url", returnUrl);
        return post("/v1/billing_portal/sessions", form, null).path("url").asString();
    }

    StripeMapper.Subscription subscription(String id) {
        return StripeMapper.subscription(send(get("/v1/subscriptions/" + path(id))));
    }

    /** Cancels at once (closing an account must stop the charges). */
    StripeMapper.Subscription cancel(String id) {
        var req = base("/v1/subscriptions/" + path(id)).DELETE().build();
        return StripeMapper.subscription(send(req));
    }

    StripeMapper.Plan plan() {
        return StripeMapper.plan(send(get("/v1/prices/" + path(settings.priceId()))));
    }

    private HttpRequest get(String path) {
        return base(path).GET().build();
    }

    private JsonNode post(String path, Map<String, String> form, String idempotencyKey) {
        var b =
                base(path)
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(encode(form)));
        if (idempotencyKey != null) b.header("Idempotency-Key", idempotencyKey);
        return send(b.build());
    }

    private HttpRequest.Builder base(String path) {
        return HttpRequest.newBuilder(URI.create(settings.api() + path))
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + settings.secretKey());
    }

    private JsonNode send(HttpRequest req) {
        HttpResponse<String> res;
        try {
            res = http.send(req, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new StripeException(0, "Stripe unreachable: " + e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StripeException(0, "interrupted calling Stripe");
        }
        JsonNode body = json.readTree(res.body().isEmpty() ? "{}" : res.body());
        if (res.statusCode() / 100 != 2) {
            // Stripe's message names the problem without echoing secrets.
            throw new StripeException(
                    res.statusCode(), body.path("error").path("message").asString("Stripe error"));
        }
        return body;
    }

    static String encode(Map<String, String> form) {
        return form.entrySet().stream()
                .filter(e -> e.getValue() != null)
                .map(e -> url(e.getKey()) + "=" + url(e.getValue()))
                .collect(Collectors.joining("&"));
    }

    private static String url(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    // Ids come from Stripe or config; refuse anything that is not a plain id in a path.
    private static String path(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_]+")) {
            throw new IllegalArgumentException("not a Stripe id");
        }
        return id;
    }
}
