package au.arion;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The layering rules, checked on the sources: SQL only in repositories, and controllers answer with
 * DTOs, never hand-built JSON strings or maps.
 */
class ArchitectureTest {
    private static final Path MAIN = Path.of("src/main/java/au/arion");
    private static final Pattern DATA_ACCESS =
            Pattern.compile("JdbcTemplate|prepareStatement|createStatement|DataSource");
    private static final Pattern RAW_BODY =
            Pattern.compile(
                    "ResponseEntity<(String|Map|Object)|^\\s+Map<String, \\w+> \\w+\\(",
                    Pattern.MULTILINE);

    private static List<Path> sources() throws IOException {
        try (Stream<Path> files = Files.walk(MAIN)) {
            return files.filter(p -> p.toString().endsWith(".java")).sorted().toList();
        }
    }

    @Test
    void onlyRepositoriesTouchTheDatabase() throws IOException {
        var offenders =
                sources().stream()
                        .filter(p -> !p.getFileName().toString().endsWith("Repository.java"))
                        .filter(p -> DATA_ACCESS.matcher(read(p)).find())
                        .toList();
        assertThat(offenders).isEmpty();
    }

    @Test
    void controllersAnswerWithDtos() throws IOException {
        var offenders =
                sources().stream()
                        .filter(p -> p.getFileName().toString().endsWith("Controller.java"))
                        .filter(p -> RAW_BODY.matcher(read(p)).find())
                        .toList();
        assertThat(offenders).isEmpty();
    }

    @Test
    void sqlBuiltJsonStaysOutOfTheApi() throws IOException {
        var offenders =
                sources().stream()
                        .filter(
                                p ->
                                        read(p).contains("json_build_object")
                                                || read(p).contains("json_agg"))
                        .toList();
        assertThat(offenders).isEmpty();
    }

    private static String read(Path p) {
        try {
            return Files.readString(p);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
