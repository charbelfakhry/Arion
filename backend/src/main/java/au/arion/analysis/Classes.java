package au.arion.analysis;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import tools.jackson.databind.json.JsonMapper;

/** Race classes and distance bands: reference knowledge shared by the rules and the rating. */
public final class Classes {
    private Classes() {}

    private static final Pattern MAIDEN = Pattern.compile("\\b(mdn|maiden)\\b");
    private static final Pattern LOW_CLASS = Pattern.compile("\\b(?:cls|class|cl)\\s*([12])\\b");
    private static final Pattern BENCHMARK =
            Pattern.compile("\\b(?:bm|benchmark|rating|rtg)\\s*(\\d{2,3})\\b");
    private static final Pattern CLASS_N = Pattern.compile("\\b(?:cls|class|cl)\\s*(\\d)\\b");
    private static final Pattern LISTED = Pattern.compile("\\blr\\b");
    private static final Pattern GROUP = Pattern.compile("\\b(?:g|group|grp)\\s*([123])\\b");

    public record Band(int from, int to, int compareFrom, int compareTo) {}

    private static final List<Band> BANDS = loadBands();

    /** The distances comparable with a race of this distance, or null outside every band. */
    public static Band band(int distance) {
        for (var b : BANDS) if (distance >= b.from() && distance <= b.to()) return b;
        return null;
    }

    public static boolean inBand(Band band, int distance) {
        return band != null && distance >= band.compareFrom() && distance <= band.compareTo();
    }

    /** Maiden, Class 1 and Class 2 races are too thin on form to analyse; null when fine. */
    public static String excluded(String raceClass, String raceName) {
        String text =
                ((raceClass == null ? "" : raceClass) + " | " + (raceName == null ? "" : raceName))
                        .toLowerCase(Locale.ROOT);
        if (MAIDEN.matcher(text).find()) return "Maiden";
        var m = LOW_CLASS.matcher(text);
        if (m.find()) return "Class " + m.group(1);
        return null;
    }

    /**
     * A rough ability scale for comparing classes: maidens 30, Class n 40+5n, benchmarks their
     * number, listed 95, Group 3/2/1 100/110/120. Null when the class cannot be read.
     */
    public static Integer level(String raceClass) {
        if (raceClass == null) return null;
        String s = raceClass.toLowerCase(Locale.ROOT).replace("-", " ");
        if (MAIDEN.matcher(s).find()) return 30;
        var g = GROUP.matcher(s);
        if (g.find()) return 130 - 10 * Integer.parseInt(g.group(1));
        if (s.contains("listed") || LISTED.matcher(s).find()) return 95;
        var bm = BENCHMARK.matcher(s);
        if (bm.find()) return Integer.parseInt(bm.group(1));
        var cl = CLASS_N.matcher(s);
        if (cl.find()) return 40 + 5 * Integer.parseInt(cl.group(1));
        if (s.contains("hcp") || s.contains("handicap") || s.contains("open")) return 80;
        return null;
    }

    private static List<Band> loadBands() {
        try (InputStream in = Classes.class.getResourceAsStream("/analysis/distance-bands.json")) {
            var tree = JsonMapper.builder().build().readTree(in);
            var list = new ArrayList<Band>();
            for (var b : tree) {
                list.add(
                        new Band(
                                b.path("from").asInt(),
                                b.path("to").asInt(),
                                b.path("compareFrom").asInt(),
                                b.path("compareTo").asInt()));
            }
            return List.copyOf(list);
        } catch (IOException e) {
            throw new IllegalStateException("distance bands missing", e);
        }
    }
}
