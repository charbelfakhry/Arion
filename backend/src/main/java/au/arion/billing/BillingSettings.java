package au.arion.billing;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Stripe settings, from env vars. Billing is on only when the secret key, the price and the webhook
 * secret are all set; with billing off there is no paywall and every client has every feature,
 * which is what local development and the tests without Stripe get.
 *
 * @param secretKey the restricted or secret API key ({@code sk_…} or {@code rk_…})
 * @param priceId the recurring price clients subscribe to ({@code price_…})
 * @param webhookSecret the endpoint's signing secret ({@code whsec_…})
 * @param api Stripe's API base, overridable for tests
 * @param publicUrl where clients reach Arion, for Checkout's and the portal's return links
 */
public record BillingSettings(
        String secretKey, String priceId, String webhookSecret, String api, String publicUrl) {

    public boolean enabled() {
        return !secretKey.isBlank() && !priceId.isBlank() && !webhookSecret.isBlank();
    }

    @Configuration
    static class Wiring {
        private static final Logger log = LoggerFactory.getLogger(BillingSettings.class);

        @Bean
        BillingSettings billingSettings(
                @Value("${arion.billing.secret-key:}") String secretKey,
                @Value("${arion.billing.price:}") String priceId,
                @Value("${arion.billing.webhook-secret:}") String webhookSecret,
                @Value("${arion.billing.api:https://api.stripe.com}") String api,
                @Value("${arion.billing.public-url:http://127.0.0.1:8180}") String publicUrl) {
            var s =
                    new BillingSettings(
                            secretKey.strip(),
                            priceId.strip(),
                            webhookSecret.strip(),
                            api.replaceAll("/+$", ""),
                            publicUrl.replaceAll("/+$", ""));
            if (s.enabled()) log.info("billing on: selections need a subscription");
            else log.info("billing off: no Stripe settings, so every feature is free");
            return s;
        }
    }
}
