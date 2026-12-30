package au.arion.accounts;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class AccountRulesTest {
    /** A clock the test moves by hand. */
    static final class Manual extends Clock {
        Instant now = Instant.parse("2026-12-30T00:00:00Z");

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }
    }

    @Test
    void anAccountLocksAfterFiveFailuresUntilTheWindowEnds() {
        var clock = new Manual();
        var throttle = new LoginThrottle(clock);
        for (int i = 0; i < LoginThrottle.PER_ACCOUNT; i++) {
            assertThat(throttle.attempt("10.0.0." + i, "Punter@Example.com")).isEmpty();
            throttle.failed("punter@example.com ");
        }
        // Spread across addresses and spelled differently, it is still the same account.
        var wait = throttle.attempt("10.0.0.99", "PUNTER@example.com");
        assertThat(wait).isPresent();
        assertThat(wait.get()).isBetween(Duration.ofMinutes(14), LoginThrottle.WINDOW);
        assertThat(throttle.attempt("10.0.0.99", "other@example.com")).isEmpty();

        clock.now = clock.now.plus(LoginThrottle.WINDOW);
        assertThat(throttle.attempt("10.0.0.99", "punter@example.com")).isEmpty();
    }

    @Test
    void successClearsTheAccountButNotTheAddress() {
        var throttle = new LoginThrottle(new Manual());
        for (int i = 0; i < LoginThrottle.PER_ACCOUNT - 1; i++) throttle.failed("a@example.com");
        throttle.succeeded("a@example.com");
        throttle.failed("a@example.com");
        assertThat(throttle.attempt("1.1.1.1", "a@example.com")).isEmpty();

        var spray = new LoginThrottle(new Manual());
        for (int i = 0; i < LoginThrottle.PER_ADDRESS; i++) {
            assertThat(spray.attempt("2.2.2.2", "user" + i + "@example.com")).isEmpty();
        }
        assertThat(spray.attempt("2.2.2.2", "next@example.com")).isPresent();
        assertThat(spray.attempt("3.3.3.3", "next@example.com")).isEmpty();
    }

    @Test
    void theTableStaysBoundedUnderAFlood() {
        var throttle = new LoginThrottle(new Manual());
        for (int i = 0; i < LoginThrottle.MAX_KEYS * 2; i++) throttle.attempt("ip" + i, "x");
        assertThat(throttle.size()).isLessThanOrEqualTo(LoginThrottle.MAX_KEYS);
    }

    @Test
    void passwordsNeedLengthNotComposition() {
        assertThat(Passwords.problem("short", null)).isPresent();
        assertThat(Passwords.problem("aaaaaaaaaaaa", null))
                .hasValueSatisfying(p -> assertThat(p).contains("simple"));
        assertThat(Passwords.problem("x".repeat(129), null)).isPresent();
        assertThat(Passwords.problem("me@example.com", "ME@example.com")).isPresent();
        assertThat(Passwords.problem("correct horse battery", "me@example.com")).isEmpty();
    }

    @Test
    void hashesAreArgon2idAndSalted() {
        var passwords = new Passwords();
        String a = passwords.hash("correct horse battery");
        String b = passwords.hash("correct horse battery");
        assertThat(a).startsWith("$argon2id$").isNotEqualTo(b);
        assertThat(passwords.matches("correct horse battery", a)).isTrue();
        assertThat(passwords.matches("correct horse batterY", a)).isFalse();
    }
}
