package au.arion;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The structure, checked on the sources. Inside a feature: SQL only in repositories, and
 * controllers answer with DTOs, never hand-built JSON strings or maps. Between features: each
 * package uses only the packages {@link #ALLOWED} lists for it, the list has no cycles, and the
 * selection engine stays free of frameworks.
 */
class ArchitectureTest {
    /**
     * Which feature packages each package may use. A new package, or a new edge, is a design
     * decision: add it here with the change, and keep the graph acyclic. {@code billing} is a leaf
     * that nothing imports: features ask {@code accounts.PaidAccess}, which billing implements.
     */
    static final Map<String, Set<String>> ALLOWED =
            Map.ofEntries(
                    Map.entry("", Set.of()), // ArionApplication, Database, Runtime
                    Map.entry("analysis", Set.of()),
                    Map.entry("accounts", Set.of()),
                    Map.entry("feed", Set.of("analysis")),
                    Map.entry("selection", Set.of("analysis")),
                    Map.entry("jobs", Set.of("feed", "selection")),
                    Map.entry("events", Set.of("accounts")),
                    Map.entry("alerts", Set.of("accounts", "events")),
                    Map.entry("blackbook", Set.of("accounts")),
                    Map.entry("racing", Set.of("accounts", "analysis", "selection")),
                    Map.entry("billing", Set.of("accounts")),
                    Map.entry("admin", Set.of("alerts", "events")));

    /** References to a class in a feature package, imported or written out in full. */
    private static final Pattern FEATURE_REF = Pattern.compile("\\bau\\.arion\\.([a-z]+)\\.[A-Z]");

    private static final Pattern IMPORT =
            Pattern.compile("^import (?:static )?([\\w.]+);", Pattern.MULTILINE);

    private static final Path MAIN = Path.of("src/main/java/au/arion");
    private static final Pattern DATA_ACCESS =
            Pattern.compile("JdbcTemplate|prepareStatement|createStatement|DataSource");
    private static final Pattern PREMIUM_CALL = Pattern.compile("\\.premium\\([^)]");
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

    /**
     * A handler learns whether its caller has paid from its {@code Viewer} parameter, resolved once
     * per request; features never ask {@code PaidAccess} about a client themselves.
     */
    @Test
    void featuresLearnWhoHasPaidFromTheViewer() throws IOException {
        var offenders =
                sources().stream()
                        .filter(p -> !Set.of("accounts", "billing").contains(packageOf(p)))
                        .filter(p -> PREMIUM_CALL.matcher(read(p)).find())
                        .toList();
        assertThat(offenders).isEmpty();
    }

    /**
     * Arion's settings bind to validated {@code *Settings} records, never one {@code @Value} at a
     * time.
     */
    @Test
    void settingsAreTypedRecords() throws IOException {
        var offenders =
                sources().stream().filter(p -> read(p).contains("@Value(\"${arion.")).toList();
        assertThat(offenders).isEmpty();
    }

    @Test
    void featuresUseOnlyThePackagesTheyAreAllowed() throws IOException {
        var offenders = new ArrayList<String>();
        for (Path p : sources()) {
            String from = packageOf(p);
            Set<String> allowed = ALLOWED.get(from);
            if (allowed == null) {
                offenders.add(from + ": a new package; list what it may use in ALLOWED");
                continue;
            }
            var m = FEATURE_REF.matcher(read(p));
            var seen = new TreeSet<String>();
            while (m.find()) {
                String to = m.group(1);
                if (!to.equals(from) && !allowed.contains(to) && seen.add(to)) {
                    offenders.add(MAIN.relativize(p) + " uses " + to);
                }
            }
        }
        assertThat(offenders).isEmpty();
    }

    @Test
    void theAllowedGraphHasNoCycles() {
        assertThat(cycle(ALLOWED)).isEmpty();
        // The check itself finds one.
        assertThat(cycle(Map.of("a", Set.of("b"), "b", Set.of("c"), "c", Set.of("a"))))
                .hasSize(4)
                .startsWith("a");
    }

    @Test
    void everyAllowedEdgeNamesAPackageThatExists() throws IOException {
        var packages = new TreeSet<String>();
        for (Path p : sources()) packages.add(packageOf(p));
        var known = new TreeSet<>(ALLOWED.keySet());
        assertThat(known).isEqualTo(packages);
        ALLOWED.values().forEach(deps -> assertThat(packages).containsAll(deps));
    }

    /** The engine decides from explicit inputs: no Spring, no database, no clock, no HTTP. */
    @Test
    void theSelectionEngineIsPlainJava() throws IOException {
        var offenders = new ArrayList<String>();
        for (Path p : sources()) {
            if (!packageOf(p).equals("analysis")) continue;
            var m = IMPORT.matcher(read(p));
            while (m.find()) {
                String i = m.group(1);
                boolean plain =
                        i.startsWith("au.arion.analysis.")
                                || i.startsWith("tools.jackson.") // reads its bundled tables
                                || (i.startsWith("java.")
                                        && !i.startsWith("java.sql.")
                                        && !i.startsWith("java.net.")
                                        && !i.equals("java.time.Clock"));
                if (!plain) offenders.add(MAIN.relativize(p) + " imports " + i);
            }
            if (read(p).contains("Instant.now()") || read(p).contains("LocalDate.now(")) {
                offenders.add(MAIN.relativize(p) + " reads the clock");
            }
        }
        assertThat(offenders).isEmpty();
    }

    /** A dependency cycle in the graph, as a path that ends where it starts; empty if none. */
    static List<String> cycle(Map<String, Set<String>> graph) {
        var done = new HashSet<String>();
        for (String start : new TreeSet<>(graph.keySet())) {
            var found = cycleFrom(graph, start, new ArrayList<>(), done);
            if (!found.isEmpty()) return found;
        }
        return List.of();
    }

    private static List<String> cycleFrom(
            Map<String, Set<String>> graph, String at, List<String> path, Set<String> done) {
        if (path.contains(at)) {
            var cycle = new ArrayList<>(path.subList(path.indexOf(at), path.size()));
            cycle.add(at);
            return cycle;
        }
        if (done.contains(at)) return List.of();
        path.add(at);
        for (String next : new TreeSet<>(graph.getOrDefault(at, Set.of()))) {
            var found = cycleFrom(graph, next, path, done);
            if (!found.isEmpty()) return found;
        }
        path.remove(path.size() - 1);
        done.add(at);
        return List.of();
    }

    /**
     * The feature package of a source file: its first folder under au/arion, or "" for the root.
     */
    private static String packageOf(Path p) {
        Path rel = MAIN.relativize(p);
        return rel.getNameCount() == 1 ? "" : rel.getName(0).toString();
    }

    private static String read(Path p) {
        try {
            return Files.readString(p);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
