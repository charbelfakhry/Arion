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
 * @param backfillDays finished race days to load for training history at startup; 0 for none
 * @param dailyCron when the daily load runs, Sydney time
 */
@Validated
@ConfigurationProperties("arion.jobs")
public record JobSettings(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("60") @Min(5) @Max(240) long selectionLeadMinutes,
        @DefaultValue("0") @Min(0) @Max(3650) int backfillDays,
        @DefaultValue("0 0 5 * * *") @NotBlank String dailyCron) {}
