package au.arion.analysis;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Everything the engine may know at the selection cutoff. Built by the loader from the database;
 * past runs on or after the race date are excluded there, so nothing here can leak the result.
 */
public final class Inputs {
    private Inputs() {}

    public record Race(
            UUID id,
            LocalDate date,
            Instant start,
            int distance,
            String raceClass,
            String name,
            String trackCondition,
            String track,
            List<Runner> runners) {
        public List<Runner> active() {
            return runners.stream().filter(r -> !r.scratched()).toList();
        }
    }

    public record Record(int starts, int wins, int places) {
        /** Shrunk win rate: (wins + 1) / (starts + 10), so small samples sit near 10%. */
        public double winRate() {
            return (wins + 1.0) / (starts + 10.0);
        }

        /** Shrunk top-three rate on the same prior. */
        public double placeRate() {
            return (places + 3.0) / (starts + 10.0);
        }
    }

    public record Runner(
            UUID id,
            int number,
            String name,
            boolean scratched,
            Integer barrier,
            Double weight,
            Double claim,
            Double winPrice,
            Double openPrice,
            Integer earlySpeed,
            Double settleLengths,
            Record jockeyForm,
            Record withJockey,
            Map<String, Record> stats,
            List<Run> runs) {
        /** Weight actually carried today, after any apprentice claim. */
        public Double carried() {
            if (weight == null) return null;
            return weight - (claim == null ? 0 : claim);
        }

        /** The price available before the market formed, else the current one. */
        public Double earlyPrice() {
            return openPrice != null ? openPrice : winPrice;
        }

        public List<Run> starts() {
            return runs.stream().filter(r -> !r.trial()).toList();
        }
    }

    /** One past start, newest first. {@code figure} is the speed figure; lower is faster. */
    public record Run(
            LocalDate date,
            String track,
            int distance,
            String raceClass,
            String condition,
            Integer finish,
            Integer starters,
            Double margin,
            Double weight,
            Integer settled,
            boolean trial,
            Double figure) {
        public boolean won() {
            return finish != null && finish == 1;
        }

        public boolean placed() {
            return finish != null && finish >= 1 && finish <= 3;
        }

        /** Failed to finish, or a zero margin that is not a win (a recording artefact). */
        public boolean unreliable() {
            return finish == null || (margin != null && margin == 0 && !won());
        }
    }
}
