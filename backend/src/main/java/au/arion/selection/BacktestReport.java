package au.arion.selection;

import au.arion.analysis.Engine.Confidence;
import au.arion.analysis.Engine.Kind;
import au.arion.selection.Settlement.Outcome;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * A backtest's results, aggregated. Pure: the bets in, the report out. {@code from} and {@code to}
 * are the days asked for; {@code firstRaceDay} and {@code lastRaceDay} the days the database
 * actually had races for (null when it had none), which is what the figures cover.
 */
public record BacktestReport(
        LocalDate from,
        LocalDate to,
        LocalDate firstRaceDay,
        LocalDate lastRaceDay,
        long leadMinutes,
        int races,
        int racesWithPicks,
        int unpricedPicks,
        Line all,
        List<Line> byKind,
        List<Line> byConfidence,
        List<Line> byMonth,
        Line favourite) {

    /** One settled pick. {@code position} is null when the runner finished outside the places. */
    record Bet(
            LocalDate day,
            Kind kind,
            Confidence confidence,
            Double price,
            Integer position,
            Outcome outcome,
            double units,
            double staked) {}

    /**
     * A group's totals. {@code roi} is profit over stake; {@code strikeRate} counts wins among the
     * settled (not void) bets; {@code placeRate} counts finishes in the first three.
     */
    public record Line(
            String group,
            int bets,
            int won,
            int placed,
            int voided,
            double staked,
            double units,
            Double strikeRate,
            Double placeRate,
            Double roi,
            Double averageWinPrice) {}

    /**
     * @param raceDays the day of every race replayed, one entry per race
     */
    static BacktestReport of(
            LocalDate from,
            LocalDate to,
            long leadMinutes,
            List<LocalDate> raceDays,
            int racesWithPicks,
            List<Bet> picks,
            List<Bet> favourites) {
        int unpriced = (int) picks.stream().filter(b -> b.price() == null).count();
        return new BacktestReport(
                from,
                to,
                raceDays.stream().min(LocalDate::compareTo).orElse(null),
                raceDays.stream().max(LocalDate::compareTo).orElse(null),
                leadMinutes,
                raceDays.size(),
                racesWithPicks,
                unpriced,
                line("all", picks),
                grouped(picks, b -> b.kind().db()),
                grouped(picks, b -> b.confidence().db()),
                grouped(picks, b -> YearMonth.from(b.day()).toString()),
                line("favourite at the cutoff, to win", favourites));
    }

    private static List<Line> grouped(List<Bet> bets, Function<Bet, String> key) {
        Map<String, List<Bet>> groups =
                bets.stream()
                        .collect(Collectors.groupingBy(key, TreeMap::new, Collectors.toList()));
        var out = new ArrayList<Line>();
        groups.forEach((k, v) -> out.add(line(k, v)));
        return out;
    }

    static Line line(String group, List<Bet> bets) {
        int won = 0, placed = 0, voided = 0;
        double staked = 0, units = 0, winPrices = 0;
        for (var b : bets) {
            if (b.outcome() == Outcome.VOID) {
                voided++;
                continue;
            }
            if (b.outcome() == Outcome.WON) {
                won++;
                winPrices += b.price();
            }
            if (b.position() != null && b.position() <= 3) placed++;
            staked += b.staked();
            units += b.units();
        }
        int settled = bets.size() - voided;
        return new Line(
                group,
                bets.size(),
                won,
                placed,
                voided,
                round(staked),
                round(units),
                settled == 0 ? null : round((double) won / settled),
                settled == 0 ? null : round((double) placed / settled),
                staked == 0 ? null : round(units / staked),
                won == 0 ? null : round(winPrices / won));
    }

    private static double round(double v) {
        return Math.round(v * 10_000) / 10_000.0;
    }

    /** The report as the log shows it. */
    String text() {
        var s = new StringBuilder();
        s.append(coverage()).append(System.lineSeparator());
        s.append(
                String.format(
                        Locale.ROOT,
                        "Picks at %d min before the jump: %d races, %d with picks, %d picks"
                                + " without a price at the cutoff (void)%n",
                        leadMinutes,
                        races,
                        racesWithPicks,
                        unpricedPicks));
        s.append(header());
        s.append(row(all));
        s.append(row(favourite));
        byKind.forEach(l -> s.append(row(l)));
        byConfidence.forEach(l -> s.append(row(l)));
        byMonth.forEach(l -> s.append(row(l)));
        return s.toString();
    }

    /** What the figures cover, and how that differs from what was asked for. */
    String coverage() {
        if (firstRaceDay == null) {
            return "Backtest: no finished races with form in the database from %s to %s"
                    .formatted(from, to);
        }
        String covered = "Backtest of races from %s to %s".formatted(firstRaceDay, lastRaceDay);
        if (firstRaceDay.equals(from) && lastRaceDay.equals(to)) return covered;
        return covered
                + " (asked for %s to %s; the database has no finished races with form outside"
                        .formatted(from, to)
                + " those days)";
    }

    private static String header() {
        return String.format(
                Locale.ROOT,
                "%-34s %6s %5s %6s %7s %8s %8s %7s%n",
                "group",
                "bets",
                "won",
                "strike",
                "top 3",
                "staked",
                "units",
                "ROI");
    }

    private static String row(Line l) {
        return String.format(
                Locale.ROOT,
                "%-34s %6d %5d %6s %7s %8.1f %+8.1f %7s%n",
                l.group(),
                l.bets(),
                l.won(),
                percent(l.strikeRate()),
                percent(l.placeRate()),
                l.staked(),
                l.units(),
                percent(l.roi()));
    }

    private static String percent(Double v) {
        return v == null ? "-" : String.format(Locale.ROOT, "%.1f%%", v * 100);
    }
}
