package au.arion.events;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Fans committed events out to live clients. Each event becomes one {@link Frame}, built once and
 * shared by every subscriber of its race. Every subscriber has a small bounded queue drained by a
 * shared sender pool, at most one drain per subscriber at a time, so a slow client never delays the
 * stream thread or other clients. A subscriber whose queue overflows is dropped: its client
 * reconnects with Last-Event-ID and replays what it missed from the database.
 *
 * <p>Selections are a paid feature: a subscriber without a subscription gets a {@link #teaser} of
 * each {@code selection_published} event, which says a selection exists and how confident it is,
 * but not the runner or the price. Entitlement is fixed when the stream opens; the app reconnects
 * when it changes.
 */
@Component
public class LiveHub implements EventSink, SmartLifecycle {
    static final int MAX_RACES = 24;
    static final int QUEUE = 256;
    static final int MAX_SUBSCRIBERS = 5_000;
    static final Frame HEARTBEAT = new Frame(0, null, null);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** A frame on the wire. {@code id} 0 means no SSE id; a null event is a heartbeat comment. */
    public record Frame(long id, String event, String data) {}

    /** The transport of one client. */
    public interface Channel {
        void send(Frame frame) throws IOException;

        void close();
    }

    public static final class Subscriber {
        final Set<UUID> races;
        final Long userId;
        final boolean premium;
        final Channel channel;
        final ArrayBlockingQueue<Frame> queue = new ArrayBlockingQueue<>(QUEUE);
        final AtomicBoolean draining = new AtomicBoolean();
        final AtomicBoolean closed = new AtomicBoolean();
        volatile boolean paused = true;
        volatile long floor;

        Subscriber(Set<UUID> races, Long userId, boolean premium, Channel channel) {
            this.races = Set.copyOf(races);
            this.userId = userId;
            this.premium = premium;
            this.channel = channel;
        }
    }

    private final Map<UUID, Set<Subscriber>> byRace = new ConcurrentHashMap<>();
    private final Map<Long, Set<Subscriber>> byUser = new ConcurrentHashMap<>();
    private final Set<Subscriber> all = ConcurrentHashMap.newKeySet();
    private final AtomicInteger count = new AtomicInteger();
    private final Executor senders;
    private volatile boolean running;

    public LiveHub() {
        this(defaultSenders());
    }

    LiveHub(Executor senders) {
        this.senders = senders;
    }

    private static Executor defaultSenders() {
        AtomicInteger n = new AtomicInteger();
        // One task per subscriber at most (see draining), so the queue is bounded by the cap.
        return new ThreadPoolExecutor(
                4,
                4,
                0,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(MAX_SUBSCRIBERS + 64),
                r -> {
                    var t = new Thread(r, "live-" + n.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                });
    }

    /** Registers a paused subscriber, or empty when the hub is full or stopping. */
    public Optional<Subscriber> subscribe(
            Set<UUID> races, Long userId, boolean premium, Channel channel) {
        if (races.size() > MAX_RACES) throw new IllegalArgumentException("too many races");
        if (count.incrementAndGet() > MAX_SUBSCRIBERS) {
            count.decrementAndGet();
            return Optional.empty();
        }
        var s = new Subscriber(races, userId, premium, channel);
        all.add(s);
        for (UUID race : s.races) index(byRace, race, s);
        if (userId != null) index(byUser, userId, s);
        return Optional.of(s);
    }

    /**
     * Sends the replayed frames on the caller's thread, then starts live delivery, skipping any
     * queued frame the replay already covered. Call once per subscriber.
     */
    public void open(Subscriber s, List<Frame> replay) {
        try {
            for (Frame f : replay) {
                s.channel.send(f);
                s.floor = Math.max(s.floor, f.id());
            }
        } catch (IOException | RuntimeException e) {
            remove(s);
            return;
        }
        s.paused = false;
        schedule(s);
    }

    public void remove(Subscriber s) {
        if (!s.closed.compareAndSet(false, true)) return;
        all.remove(s);
        count.decrementAndGet();
        for (UUID race : s.races) unindex(byRace, race, s);
        if (s.userId != null) unindex(byUser, s.userId, s);
        s.queue.clear();
        s.channel.close();
    }

    public int subscribers() {
        return count.get();
    }

    @Override
    public void accept(List<DomainEvent> batch) {
        for (DomainEvent e : batch) {
            Set<Subscriber> subs = byRace.get(e.raceId());
            if (subs == null) continue;
            Frame frame = frame(e);
            Frame teaser = null; // built at most once per event, and only if someone needs it
            for (Subscriber s : subs) {
                if (s.premium || !locked(e)) {
                    offer(s, frame);
                } else {
                    if (teaser == null) teaser = teaser(e);
                    offer(s, teaser);
                }
            }
        }
    }

    /** In-app delivery of a client's alert to their open streams. */
    public void alert(long userId, String json) {
        Set<Subscriber> subs = byUser.get(userId);
        if (subs == null) return;
        Frame frame = new Frame(0, "alert", json);
        for (Subscriber s : subs) offer(s, frame);
    }

    // Keeps proxies from idling the connection out and finds dead clients.
    @Scheduled(fixedRate = 15_000)
    void heartbeat() {
        for (Subscriber s : all) offer(s, HEARTBEAT);
    }

    /** The frame a subscriber with the given entitlement receives for an event. */
    public static Frame frameFor(DomainEvent e, boolean premium) {
        return premium || !locked(e) ? frame(e) : teaser(e);
    }

    static boolean locked(DomainEvent e) {
        return DomainEvent.SELECTION_PUBLISHED.equals(e.kind());
    }

    /**
     * A selection without what it selects: same id and kind, no runner, and only the selection id,
     * kind and confidence from the payload.
     */
    static Frame teaser(DomainEvent e) {
        var full = JSON.readTree(e.payload());
        ObjectNode data = JSON.createObjectNode();
        for (String field : List.of("selectionId", "kind", "confidence")) {
            if (full.has(field)) data.set(field, full.get(field));
        }
        data.put("locked", true);
        return frame(new DomainEvent(e.id(), e.kind(), e.raceId(), null, data.toString(), e.at()));
    }

    static Frame frame(DomainEvent e) {
        String runner = e.runnerId() == null ? "null" : "\"" + e.runnerId() + "\"";
        String data =
                "{\"id\":"
                        + e.id()
                        + ",\"kind\":\""
                        + e.kind()
                        + "\",\"raceId\":\""
                        + e.raceId()
                        + "\",\"runnerId\":"
                        + runner
                        + ",\"at\":\""
                        + e.at()
                        + "\",\"data\":"
                        + e.payload()
                        + "}";
        return new Frame(e.id(), e.kind(), data);
    }

    private void offer(Subscriber s, Frame f) {
        if (s.closed.get()) return;
        if (!s.queue.offer(f)) {
            remove(s);
            return;
        }
        schedule(s);
    }

    private void schedule(Subscriber s) {
        if (s.paused || s.closed.get()) return;
        if (!s.draining.compareAndSet(false, true)) return;
        try {
            senders.execute(() -> drain(s));
        } catch (RejectedExecutionException e) {
            s.draining.set(false);
            remove(s);
        }
    }

    private void drain(Subscriber s) {
        try {
            Frame f;
            while (!s.closed.get() && (f = s.queue.poll()) != null) {
                if (f.id() > 0 && f.id() <= s.floor) continue;
                s.channel.send(f);
            }
        } catch (IOException | RuntimeException e) {
            s.draining.set(false);
            remove(s);
            return;
        }
        s.draining.set(false);
        if (!s.queue.isEmpty()) schedule(s);
    }

    private static <K> void index(Map<K, Set<Subscriber>> map, K key, Subscriber s) {
        map.compute(
                key,
                (k, set) -> {
                    if (set == null) set = ConcurrentHashMap.newKeySet();
                    set.add(s);
                    return set;
                });
    }

    private static <K> void unindex(Map<K, Set<Subscriber>> map, K key, Subscriber s) {
        map.computeIfPresent(
                key,
                (k, set) -> {
                    set.remove(s);
                    return set.isEmpty() ? null : set;
                });
    }

    @Override
    public void start() {
        running = true;
    }

    // Closes every stream first, so graceful shutdown is not held open by SSE connections.
    @Override
    public void stop() {
        running = false;
        for (Subscriber s : all) remove(s);
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
