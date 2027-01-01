package au.arion.jobs;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * The schedule ({@code arion.jobs}). The {@code @Scheduled} methods read the daily cron through a
 * placeholder, since an annotation cannot take a record; it is bound here too so it is checked.
 *
 * @param enabled whether the live schedule runs (off in tests and for a read-only instance)
 * @param selectionLeadMinutes how long before the jump a race's selections are made
 * @param backfillDays finished race days to load at startup, ending yesterday; 0 for none. At most
 *     {@value #LADBROKES_HISTORY_DAYS}: Ladbrokes refuses meetings and races more than two weeks
 *     old (error FR0001), so longer history only builds up by backfilling at least every two weeks
 * @param dailyCron when the daily load runs, Sydney time
 */
@Validated
@ConfigurationProperties("arion.jobs")
public record JobSettings(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("60") @Min(5) @Max(240) long selectionLeadMinutes,
        @DefaultValue("0")
                @Min(0)
                @Max(
                        value = LADBROKES_HISTORY_DAYS,
                        message = "Ladbrokes serves only the last 14 days of races")
                int backfillDays,
        @DefaultValue("0 0 5 * * *") @NotBlank String dailyCron) {

    /** How far back the Affiliates API serves meetings and races. */
    public static final int LADBROKES_HISTORY_DAYS = 14;
}
