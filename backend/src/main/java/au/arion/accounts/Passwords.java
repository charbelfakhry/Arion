package au.arion.accounts;

import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Argon2id hashing. Each hash costs about 16 MiB and tens of milliseconds by design, so at most
 * {@value #CONCURRENT} run at once: a burst of logins waits briefly or gets a 503 instead of
 * exhausting memory. Unknown emails are checked against a dummy hash so a login takes the same time
 * whether or not the account exists.
 */
@Component
class Passwords {
    static final int CONCURRENT = 4;
    static final int MIN_LENGTH = 10;
    static final int MAX_LENGTH = 128;

    private final Argon2PasswordEncoder encoder =
            Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    private final Semaphore permits = new Semaphore(CONCURRENT);
    private final String dummy = encoder.encode("arion-timing-equaliser");

    String hash(String raw) {
        return guarded(() -> encoder.encode(raw));
    }

    boolean matches(String raw, String hash) {
        return guarded(() -> encoder.matches(raw, hash));
    }

    /** Spends the same work as a real check, for accounts that do not exist. */
    void burn(String raw) {
        guarded(() -> encoder.matches(raw, dummy));
    }

    /**
     * Why a new password is unacceptable, if it is. Length beats composition rules (NIST 800-63B).
     */
    static Optional<String> problem(String password, String email) {
        if (password == null || password.length() < MIN_LENGTH) {
            return Optional.of("password must be at least " + MIN_LENGTH + " characters");
        }
        if (password.length() > MAX_LENGTH) {
            return Optional.of("password must be at most " + MAX_LENGTH + " characters");
        }
        if (password.isBlank() || password.chars().distinct().count() < 4) {
            return Optional.of("password is too simple");
        }
        if (email != null && password.equalsIgnoreCase(email)) {
            return Optional.of("password must not be the email address");
        }
        return Optional.empty();
    }

    private <T> T guarded(Supplier<T> work) {
        boolean acquired = false;
        try {
            acquired = permits.tryAcquire(3, TimeUnit.SECONDS);
            if (!acquired) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
            return work.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        } finally {
            if (acquired) permits.release();
        }
    }
}
