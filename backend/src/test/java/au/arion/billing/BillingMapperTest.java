package au.arion.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class BillingMapperTest {
    @Test
    void aClientWhoHasNeverPaidHasStatusNone() {
        assertThat(BillingMapper.status(true, false, Optional.empty(), Optional.empty()))
                .isEqualTo(new BillingDto.Status(true, false, "none", null, false, null));
    }

    @Test
    void aSubscriberSeesTheirRenewalAndThePlan() {
        Instant end = Instant.parse("2027-01-30T00:00:00Z");
        var row = new BillingRepository.Row(1, "cus_1", "sub_1", "active", end, true, true);
        assertThat(
                        BillingMapper.status(
                                true,
                                true,
                                Optional.of(row),
                                Optional.of(new StripeMapper.Plan(1999, "aud", "month"))))
                .isEqualTo(
                        new BillingDto.Status(
                                true,
                                true,
                                "active",
                                end,
                                true,
                                new BillingDto.Plan(1999, "aud", "month")));
    }
}
