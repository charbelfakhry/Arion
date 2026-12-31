package au.arion.alerts;

import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Web Push ({@code arion.push}): VAPID keys as unpadded base64url P-256. Both keys empty turns push
 * off; a half or mismatched pair is refused at startup by {@link WebPush#vapid}.
 *
 * @param publicKey the application server key the browser subscribes with
 * @param privateKey the signing key
 * @param subject the contact push services see, a {@code mailto:} or {@code https:} URL
 */
@Validated
@ConfigurationProperties("arion.push")
public record PushSettings(
        @DefaultValue("") String publicKey,
        @DefaultValue("") String privateKey,
        @DefaultValue("") @Pattern(regexp = "|mailto:\\S+|https://\\S+") String subject) {

    public PushSettings {
        publicKey = publicKey == null ? "" : publicKey.strip();
        privateKey = privateKey == null ? "" : privateKey.strip();
        subject = subject == null ? "" : subject.strip();
    }

    public boolean enabled() {
        return !publicKey.isEmpty() || !privateKey.isEmpty();
    }

    /** Never prints the private key. */
    @Override
    public String toString() {
        return "PushSettings[publicKey=%s, privateKey=%s, subject=%s]"
                .formatted(publicKey, privateKey.isEmpty() ? "" : "***", subject);
    }
}
