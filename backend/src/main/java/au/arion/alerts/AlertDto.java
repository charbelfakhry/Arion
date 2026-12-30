package au.arion.alerts;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Request and response bodies for the inbox and browser push. */
final class AlertDto {
    private AlertDto() {}

    static final int MAX_PAGE = 100;

    /** Marks the given ids read, or everything up to and including {@code upTo}. */
    record Read(@Size(max = MAX_PAGE) List<Long> ids, Long upTo) {}

    /** A browser's {@code PushSubscription.toJSON()}. */
    record PushSubscription(
            @NotBlank @Size(max = 1024) String endpoint, @NotNull @Valid Keys keys) {
        record Keys(
                @NotBlank @Size(max = 128) String p256dh, @NotBlank @Size(max = 64) String auth) {}
    }

    record Endpoint(@NotBlank @Size(max = 1024) String endpoint) {}

    /**
     * One alert, the same in the inbox, on the live stream (event {@code alert}) and in a push
     * payload, which {@code web/push-sw.js} reads. {@code url} is the app route it opens.
     */
    record Item(
            long id,
            String kind,
            UUID raceId,
            UUID runnerId,
            String title,
            String body,
            Instant createdAt,
            boolean read,
            String url) {}

    /** A page of the inbox, newest first; {@code next} is the cursor for the page after. */
    record Page(long unread, List<Item> alerts, Long next) {}

    record Unread(long unread) {}

    record PushKey(String publicKey) {}

    record Subscribed(long id) {}
}
