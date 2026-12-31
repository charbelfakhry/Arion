package au.arion.selection;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * The backtest ({@code arion.backtest}): replays the selection engine over finished races already
 * in the database, as each stood at the selection cutoff, and settles its picks. Run through {@code
 * ./scripts/local.sh backtest}; the app exits when the report is written.
 *
 * @param days finished race days to replay, ending yesterday; 0 turns the backtest off
 * @param leadMinutes how long before the jump the picks are made, as the live schedule does
 * @param report a file to write the report to as JSON, or empty for the log only
 */
@Validated
@ConfigurationProperties("arion.backtest")
public record BacktestSettings(
        @DefaultValue("0") @Min(0) @Max(3650) int days,
        @DefaultValue("60") @Min(5) @Max(240) long leadMinutes,
        @DefaultValue("") String report) {}
