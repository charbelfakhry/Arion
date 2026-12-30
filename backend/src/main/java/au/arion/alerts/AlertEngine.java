package au.arion.alerts;

import au.arion.alerts.AlertText.Draft;
import au.arion.alerts.AlertText.Follow;
import au.arion.alerts.AlertText.Trigger;
import au.arion.billing.Entitlements;
import au.arion.events.DomainEvent;
import au.arion.events.EventSink;
import au.arion.events.LiveHub;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Turns domain events into client alerts: blackbook entries (horse, jockey or trainer) on entry,
 * scratching, firming, the jump and the result, and high-confidence selections for clients who want
 * them. Alerts are written in a few set-based statements per batch and are idempotent through their
 * dedupe keys, then delivered in-app and handed to push.
 *
 * <p>Events from backfill, or replayed after a long outage, describe races that are over; the time
 * windows here keep them from alerting anyone.
 */
@Component
class AlertEngine implements EventSink {
    static final Duration MAX_AGE = Duration.ofMinutes(30);
    static final Duration JUMP_WINDOW = Duration.ofMinutes(30);
    static final Duration RESULT_WINDOW = Duration.ofHours(12);

    private final AlertRepository store;
    private final LiveHub hub;
    private final PushSender push;
    private final ObjectMapper mapper;
    private final boolean paywall;

    @Autowired
    AlertEngine(
            AlertRepository store,
            LiveHub hub,
            PushSender push,
            ObjectMapper mapper,
            Entitlements entitlements) {
        this(store, hub, push, mapper, entitlements.paywall());
    }

    /** {@code paywall}: selection alerts go only to clients with a subscription. */
    AlertEngine(
            AlertRepository store,
            LiveHub hub,
            PushSender push,
            ObjectMapper mapper,
            boolean paywall) {
        this.store = store;
        this.hub = hub;
        this.push = push;
        this.mapper = mapper;
        this.paywall = paywall;
    }

    @Override
    public void accept(List<DomainEvent> batch) {
        deliver(handle(batch, Instant.now()));
    }

    void deliver(List<Alert> alerts) {
        for (Alert a : alerts) {
            hub.alert(a.userId(), AlertMapper.json(a, mapper));
            push.enqueue(a);
        }
    }

    /** Writes the alerts a batch implies and returns the ones that are new. */
    List<Alert> handle(List<DomainEvent> batch, Instant now) {
        List<DomainEvent> recent = new ArrayList<>(batch.size());
        Set<UUID> runnerScoped = new HashSet<>();
        for (DomainEvent e : batch) {
            if (e.at().isBefore(now.minus(MAX_AGE))) continue;
            recent.add(e);
            if (e.runnerId() != null && runnerScoped(e.kind())) runnerScoped.add(e.runnerId());
        }
        // Most events (price moves above all) concern runners nobody follows: one query skips them.
        Set<UUID> followed = store.followed(runnerScoped);

        List<Draft> drafts = new ArrayList<>();
        List<Alert> saved = new ArrayList<>();
        for (DomainEvent e : recent) {
            switch (e.kind()) {
                case DomainEvent.RUNNER_ACCEPTED -> {
                    if (followed.contains(e.runnerId())) runner(e, Trigger.ENTRY, now, drafts);
                }
                case DomainEvent.RUNNER_SCRATCHED -> {
                    if (followed.contains(e.runnerId())) runner(e, Trigger.SCRATCH, now, drafts);
                }
                case DomainEvent.PRICE_MOVED -> {
                    if (followed.contains(e.runnerId())) firming(e, now, drafts);
                }
                case DomainEvent.RACE_STATUS -> jump(e, now, drafts);
                case DomainEvent.RESULT_POSTED -> result(e, now, drafts);
                case DomainEvent.SELECTION_PUBLISHED -> saved.addAll(selection(e, now));
                default -> {}
            }
        }
        saved.addAll(0, store.insert(drafts));
        return saved;
    }

    private static boolean runnerScoped(String kind) {
        return kind.equals(DomainEvent.RUNNER_ACCEPTED)
                || kind.equals(DomainEvent.RUNNER_SCRATCHED)
                || kind.equals(DomainEvent.PRICE_MOVED);
    }

    private void runner(DomainEvent e, Trigger t, Instant now, List<Draft> out) {
        for (Follow f : store.followersOfRunner(e.runnerId(), t)) {
            if (f.start().isAfter(now)) out.add(AlertText.draft(t, f, null));
        }
    }

    private void firming(DomainEvent e, Instant now, List<Draft> out) {
        JsonNode p = mapper.readTree(e.payload());
        BigDecimal from = decimal(p.path("from"));
        BigDecimal to = decimal(p.path("to"));
        if (to == null || (from != null && to.compareTo(from) >= 0)) return;
        for (Follow f : store.followersOfRunner(e.runnerId(), Trigger.FIRMING)) {
            if (f.start().isAfter(now) && AlertText.firmed(from, to, f.openWin())) {
                out.add(AlertText.draft(Trigger.FIRMING, f, null));
            }
        }
    }

    private void jump(DomainEvent e, Instant now, List<Draft> out) {
        JsonNode p = mapper.readTree(e.payload());
        String to = p.path("to").asString("");
        if (!p.path("from").asString("").equals("open")
                || !(to.equals("closed") || to.equals("interim") || to.equals("final"))) return;
        for (Follow f : store.followersInRace(e.raceId(), Trigger.JUMP)) {
            if (!f.start().isBefore(now.minus(JUMP_WINDOW)))
                out.add(AlertText.draft(Trigger.JUMP, f, null));
        }
    }

    private void result(DomainEvent e, Instant now, List<Draft> out) {
        JsonNode p = mapper.readTree(e.payload());
        String status = p.path("status").asString("");
        if (!status.equals("interim") && !status.equals("final")) return;
        Map<UUID, Integer> positions = new HashMap<>();
        for (JsonNode place : p.path("places")) {
            positions.put(
                    UUID.fromString(place.path("runnerId").asString()),
                    place.path("position").asInt());
        }
        if (positions.isEmpty()) return;
        for (Follow f : store.followersInRace(e.raceId(), Trigger.RESULT)) {
            if (f.start().isBefore(now.minus(RESULT_WINDOW))) continue;
            out.add(AlertText.draft(Trigger.RESULT, f, positions.get(f.runnerId())));
        }
    }

    private List<Alert> selection(DomainEvent e, Instant now) {
        JsonNode p = mapper.readTree(e.payload());
        // Only high-confidence picks interrupt a client; the rest are in the app.
        if (!p.path("confidence").asString("").equals("high")) return List.of();
        var pick = store.pick(e.runnerId()).orElse(null);
        if (pick == null || !pick.start().isAfter(now)) return List.of();
        return store.fanOutSelection(
                e.raceId(),
                e.runnerId(),
                AlertText.selectionTitle(pick.venue(), pick.raceNumber()),
                AlertText.selectionBody(
                        p.path("kind").asString(""),
                        pick.horse(),
                        pick.number(),
                        decimal(p.path("price")),
                        "high"),
                "selection:" + p.path("selectionId").asLong(),
                paywall);
    }

    private static BigDecimal decimal(JsonNode n) {
        return n.isNumber() ? n.decimalValue() : null;
    }
}
