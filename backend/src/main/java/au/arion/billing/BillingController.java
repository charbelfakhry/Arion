package au.arion.billing;

import au.arion.accounts.Account;
import au.arion.billing.StripeClient.StripeException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/billing}: the client's membership, Checkout and the billing portal, and Stripe's
 * webhook. The webhook is the one unauthenticated, CSRF-exempt write in the API: Stripe's signature
 * is its authentication (see {@code Security}).
 */
@RestController
@RequestMapping("/api/v1/billing")
class BillingController {
    static final String WEBHOOK = "/api/v1/billing/webhook";

    private final BillingService billing;
    private final Entitlements entitlements;

    BillingController(BillingService billing, Entitlements entitlements) {
        this.billing = billing;
        this.entitlements = entitlements;
    }

    @GetMapping
    ResponseEntity<BillingDto.Status> status(@AuthenticationPrincipal Account me) {
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .body(
                        BillingMapper.status(
                                billing.enabled(),
                                entitlements.premium(me.id()),
                                billing.status(me.id()),
                                billing.plan()));
    }

    @PostMapping("/checkout")
    BillingDto.Redirect checkout(@AuthenticationPrincipal Account me) {
        return new BillingDto.Redirect(billing.checkout(me.id()));
    }

    @PostMapping("/portal")
    BillingDto.Redirect portal(@AuthenticationPrincipal Account me) {
        return new BillingDto.Redirect(billing.portal(me.id()));
    }

    @PostMapping("/webhook")
    ResponseEntity<Void> webhook(
            @RequestBody String payload,
            @RequestHeader(value = "Stripe-Signature", required = false) String signature) {
        if (!billing.enabled()) return ResponseEntity.notFound().build();
        return billing.webhook(payload, signature)
                ? ResponseEntity.ok().build()
                : ResponseEntity.badRequest().build();
    }

    // Stripe's own failure: the client can only try again later. Never echo Stripe's message.
    @ExceptionHandler(StripeException.class)
    ResponseEntity<ProblemDetail> stripe(StripeException e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(
                        ProblemDetail.forStatusAndDetail(
                                HttpStatus.BAD_GATEWAY,
                                "the payment service did not answer; try again shortly"));
    }
}
