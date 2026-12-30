package au.arion.alerts;

import au.arion.accounts.Account;
import au.arion.alerts.AlertDto.Endpoint;
import au.arion.alerts.AlertDto.Page;
import au.arion.alerts.AlertDto.PushKey;
import au.arion.alerts.AlertDto.PushSubscription;
import au.arion.alerts.AlertDto.Read;
import au.arion.alerts.AlertDto.Subscribed;
import au.arion.alerts.AlertDto.Unread;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The alerts inbox and browser push registration. */
@RestController
@RequestMapping("/api/v1")
class AlertController {
    private final InboxRepository inbox;
    private final PushRepository push;
    private final PushSender sender;

    AlertController(InboxRepository inbox, PushRepository push, PushSender sender) {
        this.inbox = inbox;
        this.push = push;
        this.sender = sender;
    }

    @GetMapping("/alerts")
    ResponseEntity<Page> alerts(
            @AuthenticationPrincipal Account me,
            @RequestParam(defaultValue = "0") long before,
            @RequestParam(defaultValue = "50") int limit) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(AlertMapper.page(inbox.page(me.id(), Math.max(0, before), limit)));
    }

    @PostMapping("/alerts/read")
    Unread read(@AuthenticationPrincipal Account me, @Valid @RequestBody Read body) {
        return new Unread(inbox.markRead(me.id(), body.ids(), body.upTo()));
    }

    /** The VAPID public key the browser subscribes with; 404 when push is not configured. */
    @GetMapping("/push/key")
    PushKey key() {
        return new PushKey(sender.publicKey().orElseThrow(AlertController::pushOff));
    }

    @PostMapping("/push/subscriptions")
    ResponseEntity<Subscribed> subscribe(
            @AuthenticationPrincipal Account me,
            @Valid @RequestBody PushSubscription body,
            @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String agent) {
        if (!sender.enabled()) throw pushOff();
        try {
            long id =
                    push.subscribe(
                            me.id(),
                            body.endpoint(),
                            body.keys().p256dh(),
                            body.keys().auth(),
                            agent);
            return ResponseEntity.status(HttpStatus.CREATED).body(new Subscribed(id));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    /** Idempotent: removing a subscription that is already gone is not an error. */
    @DeleteMapping("/push/subscriptions")
    ResponseEntity<Void> unsubscribe(
            @AuthenticationPrincipal Account me, @Valid @RequestBody Endpoint body) {
        push.unsubscribe(me.id(), body.endpoint());
        return ResponseEntity.noContent().build();
    }

    private static ResponseStatusException pushOff() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "push is not configured");
    }
}
