package au.arion.feed;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * The Ladbrokes feed ({@code arion.feed}). Checked at startup: a bad URL or rate stops Arion from
 * starting rather than failing every poll.
 *
 * @param api the Affiliates API base
 * @param form the form-guide site
 * @param key an optional Affiliates key, sent as a Bearer token
 * @param formEnabled whether to load the form guide at all
 * @param requestsPerSecond the shared rate limit across every Ladbrokes request
 */
@Validated
@ConfigurationProperties("arion.feed")
public record FeedSettings(
        @NotNull @Pattern(regexp = "https?://\\S+") String api,
        @NotNull @Pattern(regexp = "https?://\\S+") String form,
        @DefaultValue("") String key,
        @DefaultValue("true") boolean formEnabled,
        @DefaultValue("4") @DecimalMin("0.1") @DecimalMax("20") double requestsPerSecond) {

    public FeedSettings {
        api = trimSlash(api);
        form = trimSlash(form);
        key = key == null ? "" : key.strip();
    }

    static String trimSlash(String url) {
        return url == null ? null : url.replaceAll("/+$", "");
    }

    /** Never prints the key. */
    @Override
    public String toString() {
        return "FeedSettings[api=%s, form=%s, key=%s, formEnabled=%s, requestsPerSecond=%s]"
                .formatted(api, form, key.isEmpty() ? "" : "***", formEnabled, requestsPerSecond);
    }
}
