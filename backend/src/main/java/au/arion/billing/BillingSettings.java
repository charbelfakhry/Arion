package au.arion.billing;

import jakarta.validation.constraints.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.annotation.Configuration;
import org.springframework.validation.annotation.Validated;

/**
 * Stripe settings ({@code arion.billing}), from env vars. Billing is on only when the secret key,
 * the price and the webhook secret are all set; with billing off there is no paywall and every
 * client has every feature, which is what local development and the tests without Stripe get.
 *
 * @param secretKey the restricted or secret API key ({@code sk_…} or {@code rk_…})
 * @param price the recurring price clients subscribe to ({@code price_…})
 * @param webhookSecret the endpoint's signing secret ({@code whsec_…})
 * @param api Stripe's API base, overridable for tests
 * @param publicUrl where clients reach Arion, for Checkout's and the portal's return links
 */
@Validated
@ConfigurationProperties("arion.billing")
public record BillingSettings(
        @DefaultValue("") String secretKey,
        @DefaultValue("") String price,
        @DefaultValue("") String webhookSecret,
        @DefaultValue("https://api.stripe.com") @Pattern(regexp = "https?://\\S+") String api,
        @DefaultValue("http://127.0.0.1:8180") @Pattern(regexp = "https?://\\S+")
                String publicUrl) {

    public BillingSettings {
        secretKey = strip(secretKey);
        price = strip(price);
        webhookSecret = strip(webhookSecret);
        api = api == null ? null : api.replaceAll("/+$", "");
        publicUrl = publicUrl == null ? null : publicUrl.replaceAll("/+$", "");
    }

    public boolean enabled() {
        return !secretKey.isEmpty() && !price.isEmpty() && !webhookSecret.isEmpty();
    }

    /** Never prints the key or the webhook secret. */
    @Override
    public String toString() {
        return "BillingSettings[secretKey=%s, price=%s, webhookSecret=%s, api=%s, publicUrl=%s]"
                .formatted(
                        secretKey.isEmpty() ? "" : "***",
                        price,
                        webhookSecret.isEmpty() ? "" : "***",
                        api,
                        publicUrl);
    }

    private static String strip(String s) {
        return s == null ? "" : s.strip();
    }

    @Configuration
    static class Wiring {
        private static final Logger log = LoggerFactory.getLogger(BillingSettings.class);

        Wiring(BillingSettings settings) {
            if (settings.enabled()) log.info("billing on: selections need a subscription");
            else log.info("billing off: no Stripe settings, so every feature is free");
        }
    }
}
