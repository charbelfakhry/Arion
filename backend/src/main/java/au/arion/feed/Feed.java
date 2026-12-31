package au.arion.feed;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Typed view of the Ladbrokes racing feed and form guide. Parsed once at the boundary. */
public final class Feed {
    private Feed() {}

    public enum Status {
        OPEN,
        CLOSED,
        INTERIM,
        FINAL,
        ABANDONED;

        public String db() {
            return name().toLowerCase();
        }

        public boolean settled() {
            return this == FINAL || this == ABANDONED;
        }
    }

    public record Meeting(
            UUID id,
            String venue,
            LocalDate date,
            String state,
            String country,
            String category,
            String trackCondition,
            String weather,
            List<RaceRef> races) {}

    public record RaceRef(
            UUID id,
            int number,
            String name,
            Instant start,
            int distance,
            Status status,
            String trackCondition) {}

    public record Event(
            UUID id,
            UUID meetingId,
            String meetingName,
            int number,
            String name,
            Status status,
            Instant advertisedStart,
            Instant actualStart,
            int distance,
            String trackCondition,
            String rail,
            Integer prizeTotal,
            Integer positionsPaid,
            String protest,
            List<Entrant> entrants,
            List<Placing> results,
            List<Dividend> dividends) {}

    /** Starts, wins and top-three finishes. */
    public record Record(int starts, int wins, int places) {}

    /**
     * The bookmaker's price summary, and its record of recent win-price changes ({@code changes},
     * oldest first: the open and the last six, as reported, with the times it gives).
     */
    public record Flucs(
            BigDecimal open,
            BigDecimal high,
            BigDecimal low,
            BigDecimal nineAm,
            List<PriceChange> changes) {
        public Flucs {
            changes = changes == null ? List.of() : List.copyOf(changes);
        }
    }

    /** A win price the bookmaker reports as set at {@code at}. */
    public record PriceChange(Instant at, BigDecimal win) {}

    public record Entrant(
            UUID id,
            String name,
            int number,
            Integer barrier,
            boolean scratched,
            Instant scratchedAt,
            BigDecimal win,
            BigDecimal place,
            String jockey,
            String trainer,
            String trainerLocation,
            BigDecimal weight,
            BigDecimal claim,
            String gear,
            String lastStarts,
            BigDecimal settleLengths,
            String settleLabel,
            Flucs flucs,
            Record jockeyForm,
            Record withJockey) {}

    public record Placing(UUID entrant, int position, BigDecimal margin) {}

    public record Dividend(String product, String tote, String positions, BigDecimal amount) {}

    /** One past start from the form guide. Times are seconds; margin is lengths. */
    public record PastRun(
            LocalDate date,
            String track,
            int raceNo,
            int distance,
            String raceClass,
            String condition,
            Integer finish,
            Integer starters,
            BigDecimal margin,
            BigDecimal timeRan,
            BigDecimal winnerTime,
            BigDecimal sectional600,
            String inRun,
            BigDecimal startingPrice,
            BigDecimal weight,
            Integer barrier,
            String jockey,
            boolean trial) {}

    public record Stat(String type, int starts, int wins, int seconds, int thirds) {}

    public record FormRunner(
            String horseId,
            String name,
            int number,
            String country,
            String sex,
            LocalDate foaled,
            String sire,
            String dam,
            Integer earlySpeed,
            Integer rating,
            Integer handicapRating,
            List<PastRun> runs,
            List<Stat> stats) {}

    public record FormRace(String raceClass, List<FormRunner> runners) {}
}
