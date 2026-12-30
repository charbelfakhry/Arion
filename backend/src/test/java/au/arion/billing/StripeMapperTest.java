package au.arion.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class StripeMapperTest {
    static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void readsTheSubscriptionPeriodFromItsItemsOnNewerApiVersions() {
        var s =
                StripeMapper.subscription(
                        JSON.readTree(
                                """
                                {"id":"sub_1","object":"subscription","customer":"cus_1",
                                 "status":"active","cancel_at_period_end":true,
                                 "items":{"data":[{"current_period_end":1798675200,
                                                   "price":{"id":"price_1"}}]}}
                                """));

        assertThat(s)
                .isEqualTo(
                        new StripeMapper.Subscription(
                                "sub_1",
                                "cus_1",
                                "active",
                                "price_1",
                                Instant.ofEpochSecond(1798675200),
                                true));
    }

    @Test
    void readsTheTopLevelPeriodAndAnExpandedCustomerOnOlderOnes() {
        var s =
                StripeMapper.subscription(
                        JSON.readTree(
                                """
                                {"id":"sub_1","customer":{"id":"cus_1","object":"customer"},
                                 "status":"past_due","current_period_end":1798675200,
                                 "items":{"data":[]}}
                                """));

        assertThat(s.customerId()).isEqualTo("cus_1");
        assertThat(s.currentPeriodEnd()).isEqualTo(Instant.ofEpochSecond(1798675200));
        assertThat(s.priceId()).isNull();
        assertThat(s.cancelAtPeriodEnd()).isFalse();
    }

    @Test
    void takesTheSubscriptionFromASubscriptionOrACheckoutSessionOnly() {
        var fromSubscription =
                StripeMapper.event(
                        JSON.readTree(
                                """
                                {"id":"evt_1","type":"customer.subscription.updated",
                                 "data":{"object":{"object":"subscription","id":"sub_1",
                                                   "customer":"cus_1"}}}
                                """));
        var fromCheckout =
                StripeMapper.event(
                        JSON.readTree(
                                """
                                {"id":"evt_2","type":"checkout.session.completed",
                                 "data":{"object":{"object":"checkout.session","id":"cs_1",
                                                   "customer":"cus_1","subscription":"sub_2"}}}
                                """));
        var other =
                StripeMapper.event(
                        JSON.readTree(
                                """
                                {"id":"evt_3","type":"invoice.paid",
                                 "data":{"object":{"object":"invoice","id":"in_1",
                                                   "customer":"cus_1","subscription":"sub_3"}}}
                                """));

        assertThat(fromSubscription)
                .isEqualTo(
                        new StripeMapper.Event(
                                "evt_1", "customer.subscription.updated", "cus_1", "sub_1"));
        assertThat(fromCheckout.subscriptionId()).isEqualTo("sub_2");
        assertThat(other.subscriptionId()).isNull();
        assertThat(StripeMapper.event(JSON.readTree("{}")))
                .isEqualTo(new StripeMapper.Event(null, null, null, null));
    }

    @Test
    void readsThePlan() {
        assertThat(
                        StripeMapper.plan(
                                JSON.readTree(
                                        """
                                        {"id":"price_1","unit_amount":1999,"currency":"aud",
                                         "recurring":{"interval":"month"}}
                                        """)))
                .isEqualTo(new StripeMapper.Plan(1999, "aud", "month"));
    }
}
