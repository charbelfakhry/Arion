package au.arion.racing;

import java.math.BigDecimal;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The flat rows {@link RaceCardRepository} and {@link RaceDayRepository} return and {@link
 * RacingMapper} shapes into the API's documents, plus the column readers both repositories share.
 */
final class RaceRows {

    private RaceRows() {}

    record MeetingRaceRow(
            UUID meetingId,
            String venue,
            String state,
            LocalDate date,
            String category,
            String trackCondition,
            String weather,
            Instant firstStart,
            UUID raceId,
            int number,
            String name,
            Instant start,
            String status,
            int distance,
            String raceClass,
            long selections,
            Integer winnerNumber,
            String winnerHorse) {}

    record CardRow(
            UUID id,
            UUID meetingId,
            String venue,
            String state,
            LocalDate date,
            int number,
            String name,
            int distance,
            String raceClass,
            Instant start,
            Instant actualStart,
            String status,
            String trackCondition,
            String weather,
            String rail,
            Integer prize,
            Integer positionsPaid,
            Instant updatedAt,
            String protest) {}

    record RunnerRow(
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
            Integer jockeyStarts,
            Integer jockeyWins,
            Integer jockeyPlaces,
            BigDecimal win,
            BigDecimal place,
            BigDecimal openWin,
            BigDecimal highWin,
            BigDecimal lowWin,
            Instant priceUpdatedAt,
            AssessmentRow assessment,
            List<String> followed) {}

    record AssessmentRow(
            BigDecimal rating,
            BigDecimal rulesProb,
            BigDecimal mlProb,
            BigDecimal marketProb,
            BigDecimal finalProb,
            BigDecimal edge,
            int consensus) {}

    record RunRow(long runId, Instant createdAt, String engine, String model, String modelMode) {}

    record RuleRow(String rule, UUID runnerId, BigDecimal score, String reason) {}

    record SelectionRow(
            String kind,
            UUID runnerId,
            String confidence,
            BigDecimal price,
            BigDecimal probability,
            String rationale,
            Instant publishedAt,
            String outcome,
            BigDecimal units) {}

    record ResultRow(UUID raceId, int revision, String status, Instant recordedAt) {}

    record PlaceRow(UUID runnerId, int position, BigDecimal margin) {}

    record DividendRow(
            UUID raceId, String product, String tote, String positions, BigDecimal dividend) {}

    /** Everything on one race card; {@code run} and {@code result} are null until they exist. */
    record CardRows(
            CardRow race,
            List<RunnerRow> runners,
            Map<UUID, List<BigDecimal>> flucs,
            RunRow run,
            List<RuleRow> rules,
            List<SelectionRow> selections,
            ResultRow result,
            List<PlaceRow> places,
            List<DividendRow> dividends) {}

    record DaySelectionRow(
            long id,
            UUID raceId,
            String venue,
            int raceNumber,
            Instant start,
            String status,
            String kind,
            UUID runnerId,
            int number,
            String horse,
            String confidence,
            BigDecimal price,
            BigDecimal currentPrice,
            BigDecimal probability,
            String rationale,
            Instant publishedAt,
            String outcome,
            BigDecimal units) {}

    record DayResultRow(
            UUID raceId,
            String venue,
            int raceNumber,
            String name,
            Instant start,
            String status,
            int revision,
            Instant recordedAt) {}

    record DayPlaceRow(
            UUID raceId,
            int position,
            BigDecimal margin,
            UUID runnerId,
            int number,
            String horse,
            String jockey,
            BigDecimal price) {}

    record DayResults(
            List<DayResultRow> races, List<DayPlaceRow> places, List<DividendRow> dividends) {}

    static DividendRow dividend(ResultSet rs, int i) throws SQLException {
        return new DividendRow(
                uuid(rs, 1),
                rs.getString(2),
                rs.getString(3),
                rs.getString(4),
                rs.getBigDecimal(5));
    }

    static UUID uuid(ResultSet rs, int col) throws SQLException {
        return rs.getObject(col, UUID.class);
    }

    static Integer integer(ResultSet rs, int col) throws SQLException {
        return rs.getObject(col, Integer.class);
    }

    static Instant instant(ResultSet rs, int col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    static List<String> strings(Array array) throws SQLException {
        if (array == null) return List.of();
        try {
            return List.of((String[]) array.getArray());
        } finally {
            array.free();
        }
    }
}
