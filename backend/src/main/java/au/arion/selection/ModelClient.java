package au.arion.selection;

import au.arion.analysis.Engine;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Scores a race with the ML service. The service decides whether its model is in shadow or active;
 * only active scores reach the blend. Any failure degrades to "unavailable" and the engine
 * continues on rules and market alone, so selections never wait on the model.
 */
@Component
public class ModelClient {
    private static final Logger log = LoggerFactory.getLogger(ModelClient.class);

    /** Feature schema shared with ml/features.py; bump both together. */
    static final String SCHEMA = "arion-features-v1";

    public record Scores(String mode, String version, Map<UUID, Double> probs) {
        public static Scores off() {
            return new Scores("off", null, Map.of());
        }

        static Scores unavailable() {
            return new Scores("unavailable", null, Map.of());
        }

        public boolean active() {
            return "active".equals(mode) && !probs.isEmpty();
        }
    }

    private final ObjectMapper mapper;
    private final String url;
    private final String token;
    private final double weight;
    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();

    ModelClient(
            ObjectMapper mapper,
            @Value("${arion.ml.url:}") String url,
            @Value("${arion.ml.token:}") String token,
            @Value("${arion.ml.weight:0.35}") double weight) {
        this.mapper = mapper;
        this.url = url.replaceAll("/+$", "");
        this.token = token;
        this.weight = weight;
    }

    /** Blend weight given to an active model. */
    public double weight() {
        return weight;
    }

    public Scores score(UUID race, List<Engine.Assessment> field) {
        if (url.isBlank()) return Scores.off();
        try {
            var runners =
                    field.stream()
                            .map(
                                    a ->
                                            Map.of(
                                                    "id",
                                                    a.runner().toString(),
                                                    "features",
                                                    SelectionRepository.features(a)))
                            .toList();
            var body =
                    mapper.writeValueAsString(
                            Map.of("race", race.toString(), "schema", SCHEMA, "runners", runners));
            var request =
                    HttpRequest.newBuilder(URI.create(url + "/score"))
                            .timeout(Duration.ofSeconds(2))
                            .header("Content-Type", "application/json")
                            .header("Authorization", "Bearer " + token)
                            .POST(HttpRequest.BodyPublishers.ofString(body))
                            .build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            // 503 means no model is registered yet: the expected state before the first training.
            if (response.statusCode() == 503) return Scores.off();
            if (response.statusCode() != 200) {
                log.warn("Model service returned {}", response.statusCode());
                return Scores.unavailable();
            }
            return parse(mapper.readTree(response.body()), field);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Scores.unavailable();
        } catch (Exception e) {
            log.warn("Model service failed: {}", e.toString());
            return Scores.unavailable();
        }
    }

    /** Accepts only a complete, finite score for every runner, renormalised to sum to one. */
    static Scores parse(tools.jackson.databind.JsonNode root, List<Engine.Assessment> field) {
        String mode = root.path("status").asString("");
        if (!mode.equals("shadow") && !mode.equals("active")) return Scores.unavailable();
        var probs = new LinkedHashMap<UUID, Double>();
        double total = 0;
        for (var a : field) {
            var node = root.path("probs").path(a.runner().toString());
            if (!node.isNumber()) return Scores.unavailable();
            double p = node.asDouble();
            if (!Double.isFinite(p) || p < 0) return Scores.unavailable();
            probs.put(a.runner(), p);
            total += p;
        }
        if (total <= 0) return Scores.unavailable();
        for (var e : probs.entrySet()) e.setValue(e.getValue() / total);
        return new Scores(mode, root.path("version").asString(null), probs);
    }
}
