package au.arion;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Captured Ladbrokes responses under {@code src/test/resources/ladbrokes/}. */
public final class Fixtures {
    private Fixtures() {}

    public static String text(String name) {
        try (var in = Fixtures.class.getResourceAsStream("/ladbrokes/" + name)) {
            if (in == null) throw new IllegalArgumentException("no fixture " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static JsonNode json(String name) {
        return JsonMapper.builder().build().readTree(text(name));
    }
}
