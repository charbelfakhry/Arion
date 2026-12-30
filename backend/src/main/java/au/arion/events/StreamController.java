package au.arion.events;

import au.arion.accounts.Account;
import au.arion.billing.Entitlements;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * {@code GET /api/v1/stream?races=a,b}: server-sent events for up to {@value LiveHub#MAX_RACES}
 * races, plus the signed-in client's own alerts (as {@code alert} events). With no races it carries
 * alerts only. A reconnecting client sends Last-Event-ID and first receives what it missed; when
 * that is more than {@value #REPLAY_LIMIT} events it gets a {@code resync} event instead and
 * reloads the race cards.
 */
@RestController
@RequestMapping("/api/v1")
class StreamController {
    static final long TIMEOUT_MS = 30 * 60 * 1000L;
    static final int REPLAY_LIMIT = 500;

    private final LiveHub hub;
    private final EventRepository events;
    private final Entitlements entitlements;

    StreamController(LiveHub hub, EventRepository events, Entitlements entitlements) {
        this.hub = hub;
        this.events = events;
        this.entitlements = entitlements;
    }

    @GetMapping(path = "/stream", produces = "text/event-stream")
    ResponseEntity<SseEmitter> stream(
            @RequestParam(value = "races", required = false) String races,
            @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId,
            @AuthenticationPrincipal Account me) {
        Set<UUID> ids = races(races);
        long after = lastEventId(lastEventId);
        boolean premium = entitlements.premium(me.id());
        // Replay is read before subscribing would lose events committed in between; subscribing
        // first queues them, and the floor drops whatever the replay already sent.
        var emitter = new SseEmitter(TIMEOUT_MS);
        var sub =
                hub.subscribe(ids, me.id(), premium, new EmitterChannel(emitter))
                        .orElseThrow(
                                () -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
        emitter.onCompletion(() -> hub.remove(sub));
        emitter.onTimeout(() -> hub.remove(sub));
        emitter.onError(e -> hub.remove(sub));
        hub.open(sub, after > 0 && !ids.isEmpty() ? replay(ids, after, premium) : List.of());
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .header("X-Accel-Buffering", "no")
                .body(emitter);
    }

    /** The races to follow; none is allowed (an alerts-only stream). */
    static Set<UUID> races(String csv) {
        var out = new LinkedHashSet<UUID>();
        if (csv == null) return out;
        for (String part : csv.split(",")) {
            if (part.isBlank()) continue;
            try {
                out.add(UUID.fromString(part.strip()));
            } catch (IllegalArgumentException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid race id");
            }
        }
        if (out.size() > LiveHub.MAX_RACES) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "at most " + LiveHub.MAX_RACES + " races");
        }
        return out;
    }

    static long lastEventId(String header) {
        if (header == null || header.isBlank()) return 0;
        try {
            return Math.max(0, Long.parseLong(header.strip()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private List<LiveHub.Frame> replay(Set<UUID> races, long after, boolean premium) {
        List<LiveHub.Frame> frames =
                events.forRaces(races, after, REPLAY_LIMIT + 1).stream()
                        .map(e -> LiveHub.frameFor(e, premium))
                        .toList();
        if (frames.size() <= REPLAY_LIMIT) return frames;
        return List.of(new LiveHub.Frame(0, "resync", "{}"));
    }

    /** Adapts an {@link SseEmitter}; completing twice is harmless. */
    static final class EmitterChannel implements LiveHub.Channel {
        private final SseEmitter emitter;
        private final AtomicBoolean done = new AtomicBoolean();

        EmitterChannel(SseEmitter emitter) {
            this.emitter = emitter;
        }

        @Override
        public void send(LiveHub.Frame f) throws IOException {
            if (f.event() == null) {
                emitter.send(SseEmitter.event().comment(""));
                return;
            }
            var event = SseEmitter.event().name(f.event()).data(f.data());
            if (f.id() > 0) event.id(Long.toString(f.id()));
            emitter.send(event);
        }

        @Override
        public void close() {
            if (done.compareAndSet(false, true)) emitter.complete();
        }
    }
}
