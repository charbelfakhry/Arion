package au.arion;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.TreeSet;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The wire contract between this server and the app, as real responses kept in {@code contract/} at
 * the repository root. The app's tests parse every sample with its mappers ({@code
 * frontend/test/contract_test.dart}); these tests check that the server still answers in the same
 * shape. So a field renamed, added, removed or retyped on either side fails a build.
 *
 * <p>Shape means: the same keys in every object, the same kind of value (text, number, boolean,
 * object, list) for each, and list elements shaped like the sample's. A null on either side is
 * compatible with anything, since most fields are optional; keep samples rich (a settled race, a
 * selection, a result) so that few are null.
 *
 * <p>To change the contract on purpose, run the tests with {@code ARION_CONTRACT_WRITE=1}, which
 * rewrites the samples, then update the app's mappers until its contract test passes.
 */
public final class Contract {
    static final Path DIR = Path.of("..", "contract");
    static final String WRITE_ENV = "ARION_CONTRACT_WRITE";
    private static final ObjectMapper JSON =
            JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

    private Contract() {}

    /** Checks (or, when writing, records) one response body under {@code name}. */
    public static void check(String name, String body) {
        check(name, JSON.readTree(body));
    }

    public static void check(String name, JsonNode actual) {
        Path file = DIR.resolve(name + ".json");
        try {
            if ("1".equals(System.getenv(WRITE_ENV))) {
                Files.createDirectories(DIR);
                Files.writeString(file, JSON.writeValueAsString(actual) + "\n");
                return;
            }
            assertThat(file)
                    .as("no sample for %s; run with %s=1 to record it", name, WRITE_ENV)
                    .exists();
            var problems = new ArrayList<String>();
            compare("$", JSON.readTree(Files.readString(file)), actual, problems);
            assertThat(problems)
                    .as(
                            "%s no longer matches contract/%s.json. If the change is meant, run"
                                    + " with %s=1 and update the app's mappers",
                            name, name, WRITE_ENV)
                    .isEmpty();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The differences in shape between a sample and a fresh response, by JSON path. */
    static List<String> differences(JsonNode sample, JsonNode actual) {
        var problems = new ArrayList<String>();
        compare("$", sample, actual, problems);
        return problems;
    }

    private static void compare(String path, JsonNode sample, JsonNode actual, List<String> out) {
        if (sample.isNull() || actual.isNull()) return;
        String want = kind(sample), got = kind(actual);
        if (!want.equals(got)) {
            out.add(path + ": was " + want + ", now " + got);
            return;
        }
        if (sample.isObject()) {
            var keys = new TreeSet<String>();
            names(sample).forEachRemaining(keys::add);
            names(actual).forEachRemaining(keys::add);
            for (String k : keys) {
                if (!sample.has(k)) out.add(path + "." + k + ": new field");
                else if (!actual.has(k)) out.add(path + "." + k + ": gone");
                else compare(path + "." + k, sample.get(k), actual.get(k), out);
            }
        } else if (sample.isArray() && !actual.isEmpty()) {
            if (sample.isEmpty()) {
                out.add(path + ": the sample's list is empty, so its items are unchecked");
                return;
            }
            for (int i = 0; i < actual.size(); i++) {
                compare(path + "[" + i + "]", sample.get(0), actual.get(i), out);
            }
        }
    }

    private static Iterator<String> names(JsonNode n) {
        return n.propertyNames().iterator();
    }

    private static String kind(JsonNode n) {
        if (n.isObject()) return "object";
        if (n.isArray()) return "list";
        if (n.isNumber()) return "number";
        if (n.isBoolean()) return "boolean";
        return "text";
    }
}
