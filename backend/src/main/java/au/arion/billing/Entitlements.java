package au.arion.billing;

import org.springframework.stereotype.Component;

/**
 * Who may see paid features (selections, their reasons and analysis, selection alerts). With
 * billing off there is no paywall. Checked on the server for every response; the app only uses it
 * to choose between the full view and the teaser.
 */
@Component
public class Entitlements {
    private final boolean paywall;
    private final BillingRepository billing;

    Entitlements(BillingSettings settings, BillingRepository billing) {
        this.paywall = settings.enabled();
        this.billing = billing;
    }

    /** Whether paid features need a subscription at all. */
    public boolean paywall() {
        return paywall;
    }

    public boolean premium(long userId) {
        return !paywall || billing.premium(userId);
    }
}
