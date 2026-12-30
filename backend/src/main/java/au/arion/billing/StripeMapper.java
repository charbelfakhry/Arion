package au.arion.billing;

import java.time.Instant;
import tools.jackson.databind.JsonNode;

/** Stripe's JSON to Arion's records; pure. Tolerates both older and newer API versions. */
final class StripeMapper {
    private StripeMapper() {}

    /** What Arion keeps of a subscription. */
    record Subscription(
            String id,
            String customerId,
            String status,
            String priceId,
            Instant currentPeriodEnd,
            boolean cancelAtPeriodEnd) {}

    /** What a webhook event says, before Arion asks Stripe for the current state. */
    record Event(String id, String type, String customerId, String subscriptionId) {}

    /** The plan as the app shows it: amount in minor units (cents). */
    record Plan(long amount, String currency, String interval) {}

    static Subscription subscription(JsonNode s) {
        JsonNode item = s.path("items").path("data").path(0);
        // The period moved from the subscription to its items in API version 2025-03-31.
        long end = s.path("current_period_end").asLong(item.path("current_period_end").asLong(0));
        return new Subscription(
                text(s, "id"),
                idOf(s.path("customer")),
                text(s, "status"),
                text(item.path("price"), "id"),
                end > 0 ? Instant.ofEpochSecond(end) : null,
                s.path("cancel_at_period_end").asBoolean(false));
    }

    static Event event(JsonNode e) {
        JsonNode o = e.path("data").path("object");
        String type = text(e, "type");
        String subscription =
                switch (o.path("object").asString("")) {
                    case "subscription" -> text(o, "id");
                    case "checkout.session" -> idOf(o.path("subscription"));
                    default -> null;
                };
        return new Event(text(e, "id"), type, idOf(o.path("customer")), subscription);
    }

    static Plan plan(JsonNode price) {
        return new Plan(
                price.path("unit_amount").asLong(0),
                text(price, "currency"),
                text(price.path("recurring"), "interval"));
    }

    /** An expandable field: either the id itself or the expanded object. */
    private static String idOf(JsonNode n) {
        if (n.isString()) return n.asString();
        if (n.isObject()) return text(n, "id");
        return null;
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.path(field);
        return v.isString() ? v.asString() : null;
    }
}
