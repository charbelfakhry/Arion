package au.arion.events;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.postgresql.PGConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * The single reader of {@code arion.domain_event}. One dedicated connection (outside the pool, so a
 * long-lived LISTEN never starves requests) waits for {@code arion_event} notifications, then reads
 * committed rows past the cursor in id order and hands each batch to every {@link EventSink}.
 * NOTIFY is only a wake-up: rows are re-read on reconnect and every few seconds, so a lost
 * notification delays an event but never drops it. The position is saved in {@code
 * arion.event_cursor} and resumed after a restart, at most {@link #MAX_REPLAY} events back.
 */
@Component
public class EventStream implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(EventStream.class);
    static final String CONSUMER = "stream";
    static final int BATCH = 1000;
    static final long MAX_REPLAY = 10_000;
    static final Duration GRACE = Duration.ofSeconds(5);
    static final Duration IDLE_READ = Duration.ofSeconds(5);
    static final Duration SAVE_EVERY = Duration.ofSeconds(2);

    @FunctionalInterface
    public interface ConnectionSource {
        Connection open() throws SQLException;
    }

    private final ConnectionSource source;
    private final List<EventSink> sinks;
    private final boolean enabled;
    private volatile boolean running;
    private volatile Thread thread;
    // Owned by the stream thread.
    private Sequencer sequencer;
    // No saved position and no events yet: identities are not reset by truncation or pruning, so
    // the first id seen, not 0, is where the stream starts.
    private boolean startAtFirstSeen;
    private long savedPosition = -1;
    private Instant savedAt = Instant.EPOCH;

    @Autowired
    EventStream(
            @Value("${spring.datasource.url}") String url,
            @Value("${spring.datasource.username}") String user,
            @Value("${spring.datasource.password}") String password,
            List<EventSink> sinks,
            @Value("${arion.events.enabled:true}") boolean enabled) {
        this(() -> DriverManager.getConnection(url, user, password), sinks, enabled);
    }

    public EventStream(ConnectionSource source, List<EventSink> sinks, boolean enabled) {
        this.source = source;
        this.sinks = List.copyOf(sinks);
        this.enabled = enabled;
    }

    @Override
    public void start() {
        if (!enabled || running) return;
        running = true;
        var t = new Thread(this::run, "event-stream");
        t.setDaemon(true);
        thread = t;
        t.start();
    }

    @Override
    public void stop() {
        running = false;
        var t = thread;
        if (t == null) return;
        try {
            // The wait for notifications is at most a second: let the loop end and save its place.
            // Interrupting would break the connection mid-read and lose the final save.
            t.join(2_500);
            if (t.isAlive()) {
                t.interrupt(); // stuck in the reconnect backoff
                t.join(2_500);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        thread = null;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void run() {
        long backoff = 1_000;
        while (running) {
            try (Connection c = source.open()) {
                EventRepository.listen(c);
                var pg = c.unwrap(PGConnection.class);
                if (sequencer == null) sequencer = new Sequencer(startPosition(c), GRACE);
                backoff = 1_000;
                Instant lastRead = Instant.EPOCH;
                boolean wake = true; // read on (re)connect: notifications may have been missed
                while (running) {
                    Instant now = Instant.now();
                    if (wake
                            || sequencer.waiting()
                            || Duration.between(lastRead, now).compareTo(IDLE_READ) >= 0) {
                        drain(c);
                        lastRead = now;
                    }
                    var notes = pg.getNotifications(sequencer.waiting() ? 250 : 1_000);
                    wake = notes != null && notes.length > 0;
                }
                save(c, true);
            } catch (SQLException e) {
                if (!running) break;
                log.warn(
                        "event stream connection failed, retrying in {} ms: {}",
                        backoff,
                        e.toString());
                try {
                    Thread.sleep(backoff);
                } catch (InterruptedException ie) {
                    break;
                }
                backoff = Math.min(backoff * 2, 30_000);
            }
        }
    }

    private long startPosition(Connection c) throws SQLException {
        var at = EventRepository.position(c, CONSUMER);
        long max = at.latest();
        long position = at.saved() == null ? max : Math.max(at.saved(), max - MAX_REPLAY);
        savedPosition = at.saved() == null ? -1 : at.saved();
        startAtFirstSeen = at.saved() == null && max == 0;
        log.info("event stream starting after event {} (latest {})", position, max);
        return position;
    }

    /** Reads and delivers everything committed past the cursor. */
    void drain(Connection c) throws SQLException {
        while (running) {
            List<DomainEvent> rows = read(c, sequencer.position());
            if (startAtFirstSeen && !rows.isEmpty()) {
                sequencer = new Sequencer(rows.get(0).id() - 1, GRACE);
                startAtFirstSeen = false;
            }
            List<DomainEvent> fresh = new ArrayList<>(rows.size());
            for (var e : rows) if (sequencer.admit(e.id())) fresh.add(e);
            if (!fresh.isEmpty()) dispatch(fresh);
            sequencer.advance(Instant.now());
            save(c, false);
            if (rows.size() < BATCH || fresh.isEmpty()) return;
        }
    }

    private void dispatch(List<DomainEvent> batch) {
        var view = List.copyOf(batch);
        for (var sink : sinks) {
            try {
                sink.accept(view);
            } catch (RuntimeException e) {
                log.error(
                        "event sink {} failed on {} events",
                        sink.getClass().getSimpleName(),
                        view.size(),
                        e);
            }
        }
    }

    static List<DomainEvent> read(Connection c, long after) throws SQLException {
        return EventRepository.after(c, after, BATCH);
    }

    private void save(Connection c, boolean force) throws SQLException {
        long position = sequencer.position();
        Instant now = Instant.now();
        if (position == savedPosition) return;
        if (!force && Duration.between(savedAt, now).compareTo(SAVE_EVERY) < 0) return;
        EventRepository.saveCursor(c, CONSUMER, position);
        savedPosition = position;
        savedAt = now;
    }
}
