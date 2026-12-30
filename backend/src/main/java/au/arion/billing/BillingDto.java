package au.arion.billing;

import java.time.Instant;

/** Response bodies of {@code /api/v1/billing}. */
final class BillingDto {
    private BillingDto() {}

    /**
     * The client's membership. {@code enabled} is false when Arion takes no payments, in which case
     * every feature is free. {@code status} is Stripe's ("active", "past_due", …), or "none".
     */
    record Status(
            boolean enabled,
            boolean premium,
            String status,
            Instant renewsAt,
            boolean cancelAtPeriodEnd,
            Plan plan) {}

    /** The price on offer, in minor units (cents) of {@code currency}, per {@code interval}. */
    record Plan(long amount, String currency, String interval) {}

    /** Where to send the browser next: Stripe Checkout or the billing portal. */
    record Redirect(String url) {}
}
