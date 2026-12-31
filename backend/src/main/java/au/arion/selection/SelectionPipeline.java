package au.arion.selection;

import au.arion.analysis.Engine;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Load, decide, consult the model, decide again if it is active, persist. No feed I/O here. */
@Component
public class SelectionPipeline {
    private final SelectionRepository store;
    private final ModelClient model;

    SelectionPipeline(SelectionRepository store, ModelClient model) {
        this.store = store;
        this.model = model;
    }

    /** Returns the run id, or -1 when the race is unknown. */
    public long select(UUID raceId, Instant cutoff, boolean publish) {
        var race = store.load(raceId, cutoff).orElse(null);
        if (race == null) return -1;
        int places = store.placesPaid(raceId, race.active().size());
        var settings = Engine.Settings.DEFAULT;
        var decision = Engine.decide(race, null, places, settings);
        var scores =
                decision.assessments().isEmpty()
                        ? ModelClient.Scores.off()
                        : model.score(raceId, decision.assessments());
        if (scores.active()) {
            decision = Engine.decide(race, scores.probs(), places, settings.withMl(model.weight()));
        }
        return store.save(raceId, cutoff, scores, decision, publish);
    }
}
