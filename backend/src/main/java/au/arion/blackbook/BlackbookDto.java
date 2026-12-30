package au.arion.blackbook;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Request and response bodies of {@code /api/v1/blackbook}. */
final class BlackbookDto {
    private BlackbookDto() {}

    static final String TYPES = "horse|jockey|trainer";

    record Follow(
            @NotNull @Pattern(regexp = TYPES) String type,
            @NotNull @Positive Long subjectId,
            @Size(max = 500) String note,
            Alerts alerts) {}

    /** Changes only what is given; a blank note clears it. */
    record Change(@Size(max = 500) String note, Alerts alerts) {}

    /** Which events alert the client. In a request, a missing switch keeps its value or default. */
    record Alerts(Boolean entry, Boolean scratch, Boolean firming, Boolean jump, Boolean result) {}

    record Entry(
            long id,
            String type,
            long subjectId,
            String name,
            String note,
            Alerts alerts,
            Instant createdAt,
            NextStart next) {}

    /** The subject's next engagement: the soonest open race it is in, if any. */
    record NextStart(
            UUID raceId,
            String venue,
            int raceNumber,
            Instant start,
            UUID runnerId,
            int number,
            String horse) {}

    /** A search result; the fields differ by subject type. */
    sealed interface Hit permits HorseHit, JockeyHit, TrainerHit {}

    /** Horses carry their breeding and last run to tell namesakes apart. */
    record HorseHit(
            long id,
            String name,
            String country,
            String sex,
            String sire,
            String dam,
            LocalDate lastRun,
            boolean followed)
            implements Hit {}

    record JockeyHit(long id, String name, boolean followed) implements Hit {}

    record TrainerHit(long id, String name, String location, boolean followed) implements Hit {}
}
