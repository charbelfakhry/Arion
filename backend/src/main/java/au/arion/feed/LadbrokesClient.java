package au.arion.feed;

import au.arion.feed.Feed.Event;
import au.arion.feed.Feed.FormRace;
import au.arion.feed.Feed.Meeting;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * The only class that talks to Ladbrokes. Every request passes one shared rate limit, has a bounded
 * timeout and retry budget, and is recorded in {@code fetch_log}. Never call it inside a database
 * transaction.
 */
@Component
public class LadbrokesClient {
    private static final Logger log = LoggerFactory.getLogger(LadbrokesClient.class);
    static final String AGENT = "Arion/1.0 (race analysis; low-rate polling)";
    private static final int ATTEMPTS = 3;
    private static final Duration MAX_RETRY_AFTER = Duration.ofSeconds(20);

    private final HttpClient http;
    private final ObjectMapper mapper;
    private final FetchLogRepository fetchLog;
    private final RateLimiter limiter;
    private final String api;
    private final String form;
    private final String key;
    private final boolean formEnabled;

    LadbrokesClient(
            ObjectMapper mapper,
            FetchLogRepository fetchLog,
            @Value("${arion.feed.api}") String api,
            @Value("${arion.feed.form}") String form,
            @Value("${arion.feed.key:}") String key,
            @Value("${arion.feed.form-enabled:true}") boolean formEnabled,
            @Value("${arion.feed.requests-per-second:4}") double rate) {
        this.http =
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(5))
                        .followRedirects(HttpClient.Redirect.NORMAL)
                        .build();
        this.mapper = mapper;
        this.fetchLog = fetchLog;
        this.limiter = new RateLimiter(rate, Math.max(1, (int) rate));
        this.api = api.replaceAll("/+$", "");
        this.form = form.replaceAll("/+$", "");
        this.key = key;
        this.formEnabled = formEnabled;
    }

    public List<Meeting> meetings(LocalDate from, LocalDate to) {
        var uri =
                URI.create(
                        api
                                + "/racing/meetings?enc=json&country=AUS&category=T&date_from="
                                + from
                                + "&date_to="
                                + to);
        return LadbrokesMapper.meetings(mapper.readTree(get("meetings", from + ".." + to, uri)));
    }

    public Event event(UUID id) {
        var uri = URI.create(api + "/racing/events/" + id + "?enc=json");
        return LadbrokesMapper.event(mapper.readTree(get("event", id.toString(), uri)));
    }

    /** The form guide for a race, or empty when scraping is switched off or the page has none. */
    public Optional<FormRace> form(UUID id) {
        if (!formEnabled) return Optional.empty();
        String html = get("form", id.toString(), URI.create(form + "/form/" + id));
        return Optional.ofNullable(FormGuideMapper.page(html, mapper));
    }

    private String get(String source, String target, URI uri) {
        var builder =
                HttpRequest.newBuilder(uri)
                        .timeout(Duration.ofSeconds(10))
                        .header("User-Agent", AGENT)
                        .header("Accept", source.equals("form") ? "text/html" : "application/json");
        if (!key.isBlank() && !source.equals("form")) {
            builder.header("Authorization", "Bearer " + key);
        }
        var request = builder.GET().build();
        FeedException last = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            limiter.acquire();
            long started = System.nanoTime();
            try {
                var response = http.send(request, HttpResponse.BodyHandlers.ofString());
                int status = response.statusCode();
                record(source, target, status, started, null);
                if (status == 200) return response.body();
                last = new FeedException(source + " " + target + " returned " + status);
                if (status != 429 && status < 500) throw last;
                sleep(retryAfter(response, attempt));
            } catch (IOException e) {
                record(source, target, 0, started, e.getClass().getSimpleName());
                last = new FeedException(source + " " + target + " failed: " + e.getMessage(), e);
                sleep(backoff(attempt));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new FeedException("Interrupted fetching " + source + " " + target, e);
            }
        }
        throw last;
    }

    static Duration retryAfter(HttpResponse<?> response, int attempt) {
        return response.headers()
                .firstValue("Retry-After")
                .filter(v -> v.matches("\\d{1,4}"))
                .map(v -> Duration.ofSeconds(Long.parseLong(v)))
                .map(d -> d.compareTo(MAX_RETRY_AFTER) > 0 ? MAX_RETRY_AFTER : d)
                .orElse(backoff(attempt));
    }

    static Duration backoff(int attempt) {
        return Duration.ofMillis(500L << (attempt - 1));
    }

    private static void sleep(Duration d) {
        try {
            Thread.sleep(d.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FeedException("Interrupted while backing off", e);
        }
    }

    // A failed log write must never fail the fetch it describes.
    private void record(String source, String target, int status, long started, String error) {
        int millis = (int) Math.min(Integer.MAX_VALUE, (System.nanoTime() - started) / 1_000_000);
        try {
            fetchLog.record(source, target, status, millis, error);
        } catch (RuntimeException e) {
            log.warn("fetch_log write failed: {}", e.getMessage());
        }
    }

    /** Token bucket shared by every caller; blocks the calling thread until a token is free. */
    static final class RateLimiter {
        private final double perNano;
        private final double capacity;
        private double tokens;
        private long last = System.nanoTime();

        RateLimiter(double perSecond, int burst) {
            this.perNano = perSecond / 1e9;
            this.capacity = burst;
            this.tokens = burst;
        }

        void acquire() {
            long wait;
            synchronized (this) {
                long now = System.nanoTime();
                tokens = Math.min(capacity, tokens + (now - last) * perNano);
                last = now;
                tokens -= 1;
                wait = tokens >= 0 ? 0 : (long) (-tokens / perNano);
            }
            if (wait > 0) sleep(Duration.ofNanos(wait));
        }
    }
}
