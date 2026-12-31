package au.arion.selection;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * The ML scoring service ({@code arion.ml}). No URL means no model: selections come from the rules
 * and the market alone.
 *
 * @param url the service base, or empty
 * @param token the bearer token the service expects
 * @param weight the blend weight an active model gets, from 0 to 1
 */
@Validated
@ConfigurationProperties("arion.ml")
public record ModelSettings(
        @DefaultValue("") @Pattern(regexp = "|https?://\\S+") String url,
        @DefaultValue("") String token,
        @DefaultValue("0.35") @DecimalMin("0.0") @DecimalMax("1.0") double weight) {

    public ModelSettings {
        url = url == null ? "" : url.strip().replaceAll("/+$", "");
        token = token == null ? "" : token.strip();
    }

    /** Never prints the token. */
    @Override
    public String toString() {
        return "ModelSettings[url=%s, token=%s, weight=%s]"
                .formatted(url, token.isEmpty() ? "" : "***", weight);
    }
}
