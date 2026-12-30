package au.arion.alerts;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Delivers alerts by Web Push on two workers behind a bounded queue, so the event stream never
 * waits on a push service. An alert is marked pushed once every subscription of its client has been
 * tried. A full queue drops the alert for now, and the sweep re-queues anything recent that was
 * never pushed. Push is off unless VAPID keys are configured.
 */
@Component
public class PushSender {
    private static final Logger log = LoggerFactory.getLogger(PushSender.class);
    static final int QUEUE = 5_000;
    static final Duration TTL = Duration.ofHours(1);
    static final Duration SWEEP_WINDOW = Duration.ofMinutes(10);
    static final Duration SWEEP_SETTLE = Duration.ofSeconds(30);

    /** The HTTP boundary, replaceable in tests. Returns the status code. */
    @FunctionalInterface
    interface Transport {
        int post(URI endpoint, Map<String, String> headers, byte[] body)
                throws IOException, InterruptedException;
    }

    private record Token(String header, Instant renewAt) {}

    private final PushRepository store;
    private final ObjectMapper mapper;
    private final WebPush.Vapid vapid;
    private final Transport transport;
    private final ThreadPoolExecutor workers;
    private final Set<Long> queued = ConcurrentHashMap.newKeySet();
    private final Map<String, Token> tokens = new ConcurrentHashMap<>();

    @Autowired
    PushSender(
            PushRepository store,
            ObjectMapper mapper,
            @Value("${arion.push.public-key:}") String publicKey,
            @Value("${arion.push.private-key:}") String privateKey,
            @Value("${arion.push.subject:}") String subject) {
        this(store, mapper, vapid(publicKey, privateKey, subject), httpTransport());
    }

    PushSender(
            PushRepository store, ObjectMapper mapper, WebPush.Vapid vapid, Transport transport) {
        this.store = store;
        this.mapper = mapper;
        this.vapid = vapid;
        this.transport = transport;
        AtomicInteger n = new AtomicInteger();
        this.workers =
                new ThreadPoolExecutor(
                        2,
                        2,
                        0,
                        TimeUnit.SECONDS,
                        new ArrayBlockingQueue<>(QUEUE),
                        r -> {
                            var t = new Thread(r, "push-" + n.incrementAndGet());
                            t.setDaemon(true);
                            return t;
                        });
        if (vapid == null) log.info("web push is off: no VAPID keys configured");
    }

    private static WebPush.Vapid vapid(String publicKey, String privateKey, String subject) {
        if (publicKey.isBlank() && privateKey.isBlank()) return null;
        // Half a configuration is a mistake, not a choice: fail at startup.
        return WebPush.vapid(publicKey, privateKey, subject);
    }

    private static Transport httpTransport() {
        HttpClient http =
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(5))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build();
        return (endpoint, headers, body) -> {
            var request =
                    HttpRequest.newBuilder(endpoint)
                            .timeout(Duration.ofSeconds(10))
                            .POST(HttpRequest.BodyPublishers.ofByteArray(body));
            headers.forEach(request::header);
            return http.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
        };
    }

    public boolean enabled() {
        return vapid != null;
    }

    /** The key browsers subscribe with ({@code applicationServerKey}). */
    public Optional<String> publicKey() {
        return vapid == null ? Optional.empty() : Optional.of(vapid.publicKeyB64());
    }

    void enqueue(Alert alert) {
        if (vapid == null || !queued.add(alert.id())) return;
        try {
            workers.execute(() -> deliver(alert));
        } catch (RejectedExecutionException e) {
            queued.remove(alert.id());
            log.warn("push queue full; alert {} left for the sweep", alert.id());
        }
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
    void sweep() {
        if (vapid == null) return;
        Instant now = Instant.now();
        for (Alert a : store.unpushed(now.minus(SWEEP_WINDOW), now.minus(SWEEP_SETTLE), 500)) {
            enqueue(a);
        }
    }

    void deliver(Alert alert) {
        try {
            byte[] payload = AlertMapper.pushPayload(alert, mapper);
            for (var s : store.forUser(alert.userId())) {
                if (Thread.currentThread().isInterrupted()) return;
                int status = send(s, payload);
                if (status >= 200 && status < 300) store.ok(s.id());
                else if (status == 404 || status == 410) store.remove(s.id());
                else store.failed(s.id());
            }
            store.pushed(alert.id());
        } catch (RuntimeException e) {
            log.warn("push of alert {} failed: {}", alert.id(), e.toString());
        } finally {
            queued.remove(alert.id());
        }
    }

    private int send(PushRepository.Subscription s, byte[] payload) {
        URI endpoint = URI.create(s.endpoint());
        // Checked again at send time: a row must never turn this server into a proxy.
        if (!WebPush.allowedEndpoint(s.endpoint())) return 410;
        byte[] body;
        try {
            body = WebPush.encrypt(payload, WebPush.decode(s.p256dh()), WebPush.decode(s.auth()));
        } catch (IllegalArgumentException e) {
            return 410; // unusable keys: drop the subscription
        }
        try {
            return transport.post(
                    endpoint,
                    Map.of(
                            "Authorization", authorization(WebPush.audience(endpoint)),
                            "TTL", Long.toString(TTL.toSeconds()),
                            "Urgency", "high",
                            "Content-Encoding", "aes128gcm",
                            "Content-Type", "application/octet-stream"),
                    body);
        } catch (IOException e) {
            return -1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
    }

    // A token is valid for 12 hours; reuse it for an hour per push service.
    private String authorization(String audience) {
        Instant now = Instant.now();
        Token t = tokens.get(audience);
        if (t == null || now.isAfter(t.renewAt())) {
            t =
                    new Token(
                            WebPush.authorization(vapid, audience, now.plus(Duration.ofHours(12))),
                            now.plus(Duration.ofHours(1)));
            tokens.put(audience, t);
        }
        return t.header();
    }

    @PreDestroy
    void shutdown() {
        workers.shutdownNow();
    }
}
