package au.arion.accounts;

import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fixed-window limits on sign-in and sign-up. Each address gets {@value #PER_ADDRESS} attempts per
 * window, which slows password spraying from one host. Each account gets {@value #PER_ACCOUNT}
 * failures per window, which stops guessing one password from many hosts. A success clears the
 * account's count. State is in memory and per node, and the table is capped so a flood of addresses
 * cannot exhaust the heap.
 */
final class LoginThrottle {
    static final Duration WINDOW = Duration.ofMinutes(15);
    static final int PER_ADDRESS = 30;
    static final int PER_ACCOUNT = 5;
    static final int MAX_KEYS = 50_000;

    private record Window(long start, int count) {}

    private final Clock clock;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    LoginThrottle(Clock clock) {
        this.clock = clock;
    }

    /** How long the caller must wait, if either limit is spent. Counts this attempt. */
    Optional<Duration> attempt(String address, String email) {
        long now = clock.millis();
        Optional<Duration> account = spent("u:" + key(email), PER_ACCOUNT, now);
        if (account.isPresent()) return account;
        Window w = bump("a:" + address, now);
        return w.count() > PER_ADDRESS ? Optional.of(remaining(w, now)) : Optional.empty();
    }

    void failed(String email) {
        bump("u:" + key(email), clock.millis());
    }

    void succeeded(String email) {
        windows.remove("u:" + key(email));
    }

    int size() {
        return windows.size();
    }

    private Optional<Duration> spent(String key, int limit, long now) {
        Window w = windows.get(key);
        if (w == null || expired(w, now) || w.count() < limit) return Optional.empty();
        return Optional.of(remaining(w, now));
    }

    private Window bump(String key, long now) {
        if (windows.size() >= MAX_KEYS) evict(now);
        return windows.compute(
                key,
                (k, w) ->
                        w == null || expired(w, now)
                                ? new Window(now, 1)
                                : new Window(w.start(), w.count() + 1));
    }

    private void evict(long now) {
        windows.values().removeIf(w -> expired(w, now));
        // Still full means a flood of distinct keys: forget half rather than grow or refuse all.
        if (windows.size() >= MAX_KEYS) {
            var it = windows.keySet().iterator();
            for (int i = 0; i < MAX_KEYS / 2 && it.hasNext(); i++) {
                it.next();
                it.remove();
            }
        }
    }

    private static boolean expired(Window w, long now) {
        return now - w.start() >= WINDOW.toMillis();
    }

    private static Duration remaining(Window w, long now) {
        return Duration.ofMillis(Math.max(1000, w.start() + WINDOW.toMillis() - now));
    }

    private static String key(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }
}
