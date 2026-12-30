package au.arion.racing;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The race-day API's response bodies. They are the wire contract with the app ({@code
 * frontend/lib/data/racing.dart}): rename or retype a component only together with the app. Numbers
 * keep the column's type: whole-number columns are {@code Integer}, {@code numeric} ones are {@code
 * BigDecimal}, and a missing value is {@code null}.
 */
final class RacingDto {
    // "class" is a Java keyword: components that carry it are named raceClass and annotated.

    private RacingDto() {}

    // ---- GET /meetings

    record Meeting(
            UUID id,
            String venue,
            String state,
            LocalDate date,
            String category,
            String trackCondition,
            String weather,
            Instant firstStart,
            List<RaceSummary> races) {}

    record RaceSummary(
            UUID id,
            int number,
            String name,
            Instant start,
            String status,
            int distance,
            @JsonProperty("class") String raceClass,
            long selections,
            Winner winner) {}

    record Winner(int number, String horse) {}

    // ---- GET /races/{id}

    record Card(
            UUID id,
            UUID meetingId,
            String venue,
            String state,
            LocalDate date,
            int number,
            String name,
            int distance,
            @JsonProperty("class") String raceClass,
            Instant start,
            Instant actualStart,
            String status,
            String trackCondition,
            String weather,
            String rail,
            Integer prize,
            Integer positionsPaid,
            Instant updatedAt,
            List<Runner> runners,
            Analysis analysis,
            List<Selection> selections,
            Result result) {}

    record Runner(
            UUID id,
            int number,
            Integer barrier,
            long horseId,
            String horse,
            Long jockeyId,
            String jockey,
            Long trainerId,
            String trainer,
            BigDecimal weight,
            BigDecimal claim,
            String gear,
            boolean emergency,
            boolean scratched,
            String lastStarts,
            Integer rating,
            JockeyForm jockeyForm,
            Price price,
            List<BigDecimal> flucs,
            Assessment assessment,
            List<String> followed) {}

    record JockeyForm(Integer starts, Integer wins, Integer places) {}

    record Price(
            BigDecimal win,
            BigDecimal place,
            BigDecimal open,
            BigDecimal high,
            BigDecimal low,
            Instant updatedAt) {}

    record Assessment(
            BigDecimal rating,
            BigDecimal rulesProb,
            BigDecimal mlProb,
            BigDecimal marketProb,
            BigDecimal finalProb,
            BigDecimal edge,
            int consensus) {}

    record Analysis(
            Instant createdAt, String engine, String model, String modelMode, List<Rule> rules) {}

    record Rule(String rule, UUID runnerId, BigDecimal score, String reason) {}

    /**
     * A published selection. When {@code locked} the client has no subscription: they see that the
     * selection exists, its kind, confidence and outcome, but runner, price, probability and
     * rationale are null.
     */
    record Selection(
            String kind,
            UUID runnerId,
            String confidence,
            BigDecimal price,
            BigDecimal probability,
            String rationale,
            Instant publishedAt,
            String outcome,
            BigDecimal units,
            boolean locked) {}

    record Result(
            String status,
            int revision,
            Instant recordedAt,
            String protest,
            List<Place> places,
            List<Dividend> dividends) {}

    record Place(UUID runnerId, int position, BigDecimal margin) {}

    record Dividend(String product, String tote, String positions, BigDecimal dividend) {}

    // ---- GET /races/{id}/speedmap

    record SpeedMap(UUID raceId, int distance, String pace, List<SpeedMapRunner> runners) {}

    /**
     * One runner's expected position. {@code order} is 1 for the expected leader; runners with no
     * estimate have no lengths, source or order.
     */
    record SpeedMapRunner(
            UUID runnerId,
            int number,
            String horse,
            Integer barrier,
            Double lengths,
            String source,
            Integer order) {}

    // ---- GET /selections

    record DaySelections(LocalDate date, Summary summary, List<SelectionItem> selections) {}

    record Summary(long count, long settled, long won, long placed, BigDecimal units) {}

    record SelectionItem(
            long id,
            UUID raceId,
            String venue,
            int raceNumber,
            Instant start,
            String status,
            String kind,
            UUID runnerId,
            Integer number,
            String horse,
            String confidence,
            BigDecimal price,
            BigDecimal currentPrice,
            BigDecimal probability,
            String rationale,
            Instant publishedAt,
            String outcome,
            BigDecimal units,
            boolean locked) {}

    // ---- GET /results

    record RaceResult(
            UUID raceId,
            String venue,
            int raceNumber,
            String name,
            Instant start,
            String status,
            int revision,
            Instant recordedAt,
            List<ResultPlace> places,
            List<Dividend> dividends) {}

    record ResultPlace(
            int position,
            BigDecimal margin,
            UUID runnerId,
            int number,
            String horse,
            String jockey,
            BigDecimal price) {}
}
