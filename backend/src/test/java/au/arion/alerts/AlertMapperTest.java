package au.arion.alerts;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class AlertMapperTest {
    private static Alert alert(long id, UUID race) {
        return new Alert(
                id, 7, "jump", race, null, "Jumped", "Body", Instant.parse("2026-12-30T03:00:00Z"));
    }

    @Test
    void anAlertOpensItsRaceOrTheInbox() {
        UUID race = UUID.randomUUID();
        assertThat(AlertMapper.item(alert(1, race), true).url()).isEqualTo("/races/" + race);
        assertThat(AlertMapper.item(alert(2, null), false).url()).isEqualTo("/alerts");
    }

    @Test
    void liveAndPushBodiesAreTheInboxItemUnread() throws Exception {
        var mapper = JsonMapper.builder().build();
        var json = mapper.readTree(AlertMapper.json(alert(3, null), mapper));
        assertThat(json.get("id").asLong()).isEqualTo(3);
        assertThat(json.get("read").asBoolean()).isFalse();
        assertThat(json.get("createdAt").asString()).isEqualTo("2026-12-30T03:00:00Z");
        assertThat(json.has("userId")).as("never sent to the client").isFalse();
    }

    @Test
    void aPageKeepsItsCursor() {
        var page =
                AlertMapper.page(
                        new InboxRepository.Page(
                                1, List.of(new InboxRepository.Row(alert(9, null), false)), 9L));
        assertThat(page.unread()).isEqualTo(1);
        assertThat(page.next()).isEqualTo(9);
        assertThat(page.alerts()).extracting(AlertDto.Item::read).containsExactly(false);
    }
}
