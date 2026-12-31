package au.arion.selection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import au.arion.analysis.Engine;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class ModelClientTest {
    static final ObjectMapper MAPPER = JsonMapper.builder().build();
    static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    static final List<Engine.Assessment> FIELD = List.of(assessment(A), assessment(B));

    static Engine.Assessment assessment(UUID id) {
        return new Engine.Assessment(
                id, 0.1, 0.5, null, 0.5, 0.5, -0.1, 0, Map.of("speed_recent", 0.3));
    }

    static ModelClient.Scores parse(String json) {
        return ModelClient.parse(MAPPER.readTree(json), FIELD);
    }

    @Test
    void activeScoresAreRenormalised() {
        var s =
                parse(
                        "{\"version\":\"v1\",\"status\":\"active\",\"probs\":{\""
                                + A
                                + "\":0.6,\""
                                + B
                                + "\":0.6}}");
        assertThat(s.active()).isTrue();
        assertThat(s.version()).isEqualTo("v1");
        assertThat(s.probs().get(A)).isCloseTo(0.5, within(1e-12));
    }

    @Test
    void shadowScoresAreRecordedButNotActive() {
        var s =
                parse(
                        "{\"version\":\"v1\",\"status\":\"shadow\",\"probs\":{\""
                                + A
                                + "\":0.7,\""
                                + B
                                + "\":0.3}}");
        assertThat(s.mode()).isEqualTo("shadow");
        assertThat(s.active()).isFalse();
        assertThat(s.probs()).hasSize(2);
    }

    @Test
    void incompleteOrMalformedScoresAreUnavailable() {
        assertThat(parse("{\"status\":\"active\",\"probs\":{\"" + A + "\":1.0}}").mode())
                .isEqualTo("unavailable");
        assertThat(
                        parse(
                                        "{\"status\":\"active\",\"probs\":{\""
                                                + A
                                                + "\":\"x\",\""
                                                + B
                                                + "\":0.1}}")
                                .mode())
                .isEqualTo("unavailable");
        assertThat(parse("{\"status\":\"retired\",\"probs\":{}}").mode()).isEqualTo("unavailable");
        assertThat(
                        parse(
                                        "{\"status\":\"active\",\"probs\":{\""
                                                + A
                                                + "\":-1,\""
                                                + B
                                                + "\":0.1}}")
                                .mode())
                .isEqualTo("unavailable");
    }

    @Test
    void featuresSentMatchFeaturesStored() {
        var f = SelectionRepository.features(assessment(A));
        assertThat(f).containsKeys("speed_recent", "rating", "rules_prob", "market_prob");
    }

    @Test
    void withoutAUrlTheModelIsOff() {
        var client = new ModelClient(MAPPER, new ModelSettings("", "", 0.35));
        assertThat(client.score(A, FIELD).mode()).isEqualTo("off");
    }
}
