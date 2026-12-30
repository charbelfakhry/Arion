package au.arion.billing;

import java.util.Optional;

/** Billing rows to the client's membership document. */
final class BillingMapper {
    private BillingMapper() {}

    static BillingDto.Status status(
            boolean enabled,
            boolean premium,
            Optional<BillingRepository.Row> row,
            Optional<StripeMapper.Plan> plan) {
        return new BillingDto.Status(
                enabled,
                premium,
                row.map(BillingRepository.Row::status).orElse("none"),
                row.map(BillingRepository.Row::currentPeriodEnd).orElse(null),
                row.map(BillingRepository.Row::cancelAtPeriodEnd).orElse(false),
                plan.map(p -> new BillingDto.Plan(p.amount(), p.currency(), p.interval()))
                        .orElse(null));
    }
}
