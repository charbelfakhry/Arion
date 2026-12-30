package au.arion.billing;

import au.arion.accounts.PaidAccess;
import org.springframework.stereotype.Component;

/**
 * {@link PaidAccess} from the subscription records. With billing off there is no paywall. Checked
 * on the server for every response; the app only uses it to choose between the full view and the
 * teaser.
 */
@Component
class Entitlements implements PaidAccess {
    private final boolean paywall;
    private final BillingRepository billing;

    Entitlements(BillingSettings settings, BillingRepository billing) {
        this.paywall = settings.enabled();
        this.billing = billing;
    }

    @Override
    public boolean paywall() {
        return paywall;
    }

    @Override
    public boolean premium(long userId) {
        return !paywall || billing.premium(userId);
    }
}
