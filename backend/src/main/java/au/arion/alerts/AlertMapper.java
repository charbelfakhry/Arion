package au.arion.alerts;

import java.nio.charset.StandardCharsets;
import tools.jackson.databind.ObjectMapper;

/** Alerts to their client-facing body. */
final class AlertMapper {
    private AlertMapper() {}

    static AlertDto.Item item(Alert a, boolean read) {
        return new AlertDto.Item(
                a.id(),
                a.kind(),
                a.raceId(),
                a.runnerId(),
                a.title(),
                a.body(),
                a.createdAt(),
                read,
                a.raceId() == null ? "/alerts" : "/races/" + a.raceId());
    }

    static AlertDto.Page page(InboxRepository.Page p) {
        return new AlertDto.Page(
                p.unread(),
                p.rows().stream().map(r -> item(r.alert(), r.read())).toList(),
                p.next());
    }

    /** A new alert as the live stream and push send it: just created, so unread. */
    static String json(Alert a, ObjectMapper mapper) {
        return mapper.writeValueAsString(item(a, false));
    }

    static byte[] pushPayload(Alert a, ObjectMapper mapper) {
        return json(a, mapper).getBytes(StandardCharsets.UTF_8);
    }
}
