package au.arion.selection;

import au.arion.analysis.Engine;
import au.arion.analysis.Inputs;
import au.arion.selection.BacktestReport.Bet;
import au.arion.selection.Settlement.Outcome;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

/**
 * Replays the selection engine over finished races already loaded (by the backfill), each as it
 * stood at the selection cutoff, and settles its picks as published selections settle. Nothing is
 * written: the published record only ever holds picks made before the jump. The model is left out,
 * as it is live while in shadow, so this measures what clients would have been given.
 */
@Component
public class Backtest {
    private static final Logger log = LoggerFactory.getLogger(Backtest.class);
    private static final ZoneId SYDNEY = ZoneId.of("Australia/Sydney");

    private final SelectionRepository store;
    private final ObjectMapper json;
    private final BacktestSettings settings;
    private final ConfigurableApplicationContext app;

    Backtest(
            SelectionRepository store,
            ObjectMapper json,
            BacktestSettings settings,
            ConfigurableApplicationContext app) {
        this.store = store;
        this.json = json;
        this.settings = settings;
        this.app = app;
    }

    /** In backtest mode only: report, then stop the app, as a batch job does. */
    @EventListener(ApplicationReadyEvent.class)
    void onStart() {
        if (settings.days() <= 0) return;
        int code = 0;
        try {
            LocalDate to = LocalDate.now(SYDNEY).minusDays(1);
            var report = run(to.minusDays(settings.days() - 1L), to);
            log.info("\n{}", report.text());
            if (!settings.report().isBlank()) {
                Path file = Path.of(settings.report());
                Files.writeString(
                        file,
                        json.writer(SerializationFeature.INDENT_OUTPUT).writeValueAsString(report));
                log.info("Backtest report written to {}", file);
            }
        } catch (IOException | RuntimeException e) {
            log.error("Backtest failed", e);
            code = 1;
        }
        int exit = code;
        System.exit(SpringApplication.exit(app, () -> exit));
    }

    public BacktestReport run(LocalDate from, LocalDate to) {
        var lead = Duration.ofMinutes(settings.leadMinutes());
        var picks = new ArrayList<Bet>();
        var favourites = new ArrayList<Bet>();
        var races = store.finishedRaces(from, to);
        var raceDays = new ArrayList<LocalDate>();
        int withPicks = 0;
        for (var r : races) {
            UUID id = r.id();
            var finish = store.finish(id).orElse(null);
            var atCutoff = store.load(id, r.start().minus(lead)).orElse(null);
            if (finish == null || atCutoff == null) continue;
            raceDays.add(atCutoff.date());
            int places = store.placesPaid(id, atCutoff.active().size());
            var decision = Engine.decide(atCutoff, null, places, Engine.Settings.DEFAULT);
            if (!decision.picks().isEmpty()) withPicks++;
            for (var p : decision.picks()) {
                picks.add(
                        bet(
                                atCutoff.date(),
                                p.kind(),
                                p.confidence(),
                                p.price(),
                                p.runner(),
                                finish));
            }
            favourite(atCutoff)
                    .ifPresent(
                            fav ->
                                    favourites.add(
                                            bet(
                                                    atCutoff.date(),
                                                    Engine.Kind.TOP,
                                                    Engine.Confidence.HIGH,
                                                    fav.winPrice(),
                                                    fav.id(),
                                                    finish)));
        }
        return BacktestReport.of(
                from, to, settings.leadMinutes(), raceDays, withPicks, picks, favourites);
    }

    /** The shortest-priced runner still in the field at the cutoff. */
    static Optional<Inputs.Runner> favourite(Inputs.Race race) {
        return race.active().stream()
                .filter(r -> r.winPrice() != null && r.winPrice() > 1)
                .min(Comparator.comparingDouble(Inputs.Runner::winPrice));
    }

    static Bet bet(
            LocalDate day,
            Engine.Kind kind,
            Engine.Confidence confidence,
            Double price,
            UUID runner,
            SelectionRepository.Finish finish) {
        Integer position = finish.positions().get(runner);
        boolean voided = finish.abandoned() || finish.scratched().contains(runner);
        Outcome outcome = Settlement.outcome(kind, price, position, finish.placesPaid(), voided);
        return new Bet(
                day,
                kind,
                confidence,
                price,
                position,
                outcome,
                Settlement.units(kind, price, outcome),
                Settlement.staked(kind, outcome));
    }
}
