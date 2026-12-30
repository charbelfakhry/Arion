package au.arion.billing;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Stripe's webhook signature: {@code Stripe-Signature: t=<unix>,v1=<hex>[,v1=…]}, where each v1 is
 * HMAC-SHA256 of {@code "<t>.<raw body>"} under the endpoint secret. Anything unsigned, signed with
 * another secret, or older than {@link #TOLERANCE} (a replay) is refused.
 */
final class WebhookSignature {
    static final Duration TOLERANCE = Duration.ofMinutes(5);

    private WebhookSignature() {}

    static boolean valid(String header, String payload, String secret, Instant now) {
        if (header == null || payload == null || secret.isBlank()) return false;
        Long t = null;
        var candidates = new java.util.ArrayList<String>();
        for (String part : header.split(",")) {
            int eq = part.indexOf('=');
            if (eq < 0) continue;
            String k = part.substring(0, eq).strip(), v = part.substring(eq + 1).strip();
            if (k.equals("t") && v.matches("\\d{1,12}")) t = Long.parseLong(v);
            else if (k.equals("v1")) candidates.add(v);
        }
        if (t == null || candidates.isEmpty()) return false;
        if (Duration.between(Instant.ofEpochSecond(t), now).abs().compareTo(TOLERANCE) > 0) {
            return false;
        }
        byte[] expected = sign(t + "." + payload, secret);
        for (String c : candidates) {
            byte[] given;
            try {
                given = HexFormat.of().parseHex(c);
            } catch (IllegalArgumentException e) {
                continue;
            }
            if (MessageDigest.isEqual(expected, given)) return true;
        }
        return false;
    }

    static byte[] sign(String signedPayload, String secret) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(signedPayload.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The header Stripe would send, for tests and local replays. */
    static String header(String payload, String secret, Instant at) {
        long t = at.getEpochSecond();
        return "t=" + t + ",v1=" + HexFormat.of().formatHex(sign(t + "." + payload, secret));
    }
}
