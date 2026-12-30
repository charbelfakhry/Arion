package au.arion.admin;

import au.arion.alerts.PushSender;
import au.arion.events.LiveHub;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/v1/admin/health} (administrators only): feed latency and failures, stalled races,
 * jobs, event-stream lag, the model and delivery, as one document.
 */
@RestController
@RequestMapping("/api/v1/admin")
class AdminController {
    private final HealthRepository health;
    private final LiveHub hub;
    private final PushSender push;

    AdminController(HealthRepository health, LiveHub hub, PushSender push) {
        this.health = health;
        this.hub = hub;
        this.push = push;
    }

    @GetMapping("/health")
    ResponseEntity<AdminDto.Health> health() {
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .body(AdminMapper.health(health.snapshot(), hub.subscribers(), push.enabled()));
    }
}
