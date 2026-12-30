package au.arion.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class WebhookSignatureTest {
    static final String SECRET = "whsec_test";
    static final String BODY = "{\"id\":\"evt_1\"}";
    static final Instant NOW = Instant.parse("2026-12-30T01:00:00Z");

    @Test
    void acceptsStripesSignatureWithinTheTolerance() {
        String header = WebhookSignature.header(BODY, SECRET, NOW);
        assertThat(WebhookSignature.valid(header, BODY, SECRET, NOW)).isTrue();
        assertThat(WebhookSignature.valid(header, BODY, SECRET, NOW.plus(Duration.ofMinutes(4))))
                .isTrue();
    }

    @Test
    void acceptsAnyOfSeveralV1SignaturesDuringSecretRotation() {
        String good = WebhookSignature.header(BODY, SECRET, NOW);
        String rotated = good.replace(",v1=", ",v1=" + "00".repeat(32) + ",v0=abc,v1=");
        assertThat(WebhookSignature.valid(rotated, BODY, SECRET, NOW)).isTrue();
    }

    @Test
    void rejectsTamperingReplayAndJunk() {
        String header = WebhookSignature.header(BODY, SECRET, NOW);
        assertThat(WebhookSignature.valid(header, BODY + " ", SECRET, NOW)).isFalse();
        assertThat(WebhookSignature.valid(header, BODY, "whsec_other", NOW)).isFalse();
        assertThat(WebhookSignature.valid(header, BODY, SECRET, NOW.plus(Duration.ofMinutes(6))))
                .isFalse();
        assertThat(WebhookSignature.valid(header, BODY, SECRET, NOW.minus(Duration.ofMinutes(6))))
                .isFalse();
        assertThat(WebhookSignature.valid(null, BODY, SECRET, NOW)).isFalse();
        assertThat(WebhookSignature.valid("", BODY, SECRET, NOW)).isFalse();
        assertThat(WebhookSignature.valid("t=abc,v1=zz", BODY, SECRET, NOW)).isFalse();
        assertThat(WebhookSignature.valid("v1=" + "00".repeat(32), BODY, SECRET, NOW)).isFalse();
        assertThat(WebhookSignature.valid(header, BODY, "", NOW)).isFalse();
    }
}
