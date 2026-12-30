package au.arion.billing;

import au.arion.accounts.AccountClosing;
import au.arion.billing.StripeClient.StripeException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/**
 * Subscriptions: starting one through Checkout, managing it through Stripe's portal, and keeping
 * Arion's copy in step from webhooks. A webhook only says that something changed; Arion then asks
 * Stripe for the subscription as it stands, so retries and out-of-order deliveries cannot leave a
 * stale status behind.
 */
@Service
class BillingService implements AccountClosing {
    private static final Logger log = LoggerFactory.getLogger(BillingService.class);
    static final Duration PLAN_CACHE = Duration.ofHours(1);

    static final Set<String> STATUSES =
            Set.of(
                    "incomplete",
                    "incomplete_expired",
                    "trialing",
                    "active",
                    "past_due",
                    "canceled",
                    "unpaid",
                    "paused");

    // Events that can change a subscription; others are acknowledged and ignored.
    static final Set<String> RELEVANT =
            Set.of(
                    "checkout.session.completed",
                    "customer.subscription.created",
                    "customer.subscription.updated",
                    "customer.subscription.deleted",
                    "customer.subscription.paused",
                    "customer.subscription.resumed");

    /** The client's request cannot be met (already subscribed, nothing to manage, billing off). */
    static final class Refused extends ResponseStatusException {
        Refused(int status, String message) {
            super(HttpStatusCode.valueOf(status), message);
        }
    }

    private final BillingSettings settings;
    private final BillingRepository billing;
    private final StripeClient stripe;
    private final ObjectMapper json;
    private final AtomicReference<CachedPlan> plan = new AtomicReference<>();

    private record CachedPlan(StripeMapper.Plan plan, Instant at) {}

    BillingService(
            BillingSettings settings,
            BillingRepository billing,
            StripeClient stripe,
            ObjectMapper json) {
        this.settings = settings;
        this.billing = billing;
        this.stripe = stripe;
        this.json = json;
    }

    boolean enabled() {
        return settings.enabled();
    }

    Optional<BillingRepository.Row> status(long userId) {
        return billing.find(userId);
    }

    /** The plan on offer, cached for an hour; empty when Stripe cannot say. */
    Optional<StripeMapper.Plan> plan() {
        if (!settings.enabled()) return Optional.empty();
        var cached = plan.get();
        if (cached != null && cached.at().plus(PLAN_CACHE).isAfter(Instant.now())) {
            return Optional.of(cached.plan());
        }
        try {
            var fresh = stripe.plan();
            plan.set(new CachedPlan(fresh, Instant.now()));
            return Optional.of(fresh);
        } catch (StripeException e) {
            log.warn("could not read the plan from Stripe: {}", e.getMessage());
            return cached == null ? Optional.empty() : Optional.of(cached.plan());
        }
    }

    /** A Checkout URL for this client. */
    String checkout(long userId) {
        requireEnabled();
        var row = billing.find(userId);
        if (row.isPresent() && row.get().premium()) {
            throw new Refused(409, "you already have a subscription; manage it from your account");
        }
        String customer =
                row.map(BillingRepository.Row::customerId).orElseGet(() -> customer(userId));
        return stripe.checkout(
                userId,
                customer,
                settings.publicUrl() + "/?checkout=success#/account",
                settings.publicUrl() + "/#/account");
    }

    /** A billing-portal URL, to change the card, see invoices or cancel. */
    String portal(long userId) {
        requireEnabled();
        var row =
                billing.find(userId)
                        .orElseThrow(() -> new Refused(404, "there is no subscription to manage"));
        return stripe.portal(row.customerId(), settings.publicUrl() + "/#/account");
    }

    private String customer(long userId) {
        var who = billing.contact(userId).orElseThrow(() -> new Refused(404, "no such client"));
        return billing.saveCustomer(userId, stripe.createCustomer(userId, who.email(), who.name()));
    }

    /**
     * Applies a signed webhook. Returns false when the signature is wrong (answer 400, so a forger
     * learns nothing). Throws when Stripe cannot be read, so the delivery fails and Stripe retries.
     */
    boolean webhook(String payload, String signature) {
        if (!WebhookSignature.valid(signature, payload, settings.webhookSecret(), Instant.now())) {
            return false;
        }
        var event = StripeMapper.event(json.readTree(payload));
        if (event.id() == null || billing.seen(event.id())) return true;
        if (RELEVANT.contains(event.type()) && event.subscriptionId() != null) {
            var current = stripe.subscription(event.subscriptionId());
            String status = STATUSES.contains(current.status()) ? current.status() : "incomplete";
            var safe =
                    new StripeMapper.Subscription(
                            current.id(),
                            current.customerId(),
                            status,
                            current.priceId(),
                            current.currentPeriodEnd(),
                            current.cancelAtPeriodEnd());
            if (billing.apply(safe) == 0) {
                log.info(
                        "Stripe event {} changed nothing (unknown customer or superseded)",
                        event.id());
            }
        }
        billing.firstDelivery(event.id(), event.type());
        return true;
    }

    /**
     * Stops the charges before an account is closed: cancels a live subscription at once. Throws
     * when Stripe cannot confirm, so the account is not deleted while still being billed.
     */
    @Override
    public void beforeClose(long userId) {
        if (!settings.enabled()) return;
        var row = billing.find(userId).orElse(null);
        if (row == null || row.subscriptionId() == null) return;
        if (Set.of("canceled", "incomplete_expired").contains(row.status())) return;
        try {
            stripe.cancel(row.subscriptionId());
        } catch (StripeException e) {
            if (e.status == 404) return; // already gone at Stripe
            throw new Refused(503, "your subscription could not be cancelled; try again shortly");
        }
    }

    private void requireEnabled() {
        if (!settings.enabled()) throw new Refused(404, "billing is not configured");
    }
}
