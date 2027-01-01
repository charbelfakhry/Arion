package au.arion.selection;

import static org.assertj.core.api.Assertions.assertThat;

import au.arion.analysis.Engine.Confidence;
import au.arion.analysis.Engine.Kind;
import au.arion.analysis.Inputs;
import au.arion.selection.BacktestReport.Bet;
import au.arion.selection.Settlement.Outcome;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BacktestReportTest {
    private static final LocalDate DAY = LocalDate.of(2026, 7, 4);
    private static final UUID A = UUID.randomUUID();
    private static final UUID B = UUID.randomUUID();
    private static final UUID C = UUID.randomUUID();

    @Test
    void settlementMatchesThePublishedRules() {
        assertThat(Settlement.outcome(Kind.TOP, 4.0, 1, 3, false)).isEqualTo(Outcome.WON);
        assertThat(Settlement.units(Kind.TOP, 4.0, Outcome.WON)).isEqualTo(3.0);
        // A win bet that places still loses; an each-way bet collects a quarter the odds.
        assertThat(Settlement.outcome(Kind.TOP, 4.0, 2, 3, false)).isEqualTo(Outcome.LOST);
        assertThat(Settlement.outcome(Kind.EACH_WAY, 9.0, 3, 3, false)).isEqualTo(Outcome.PLACED);
        assertThat(Settlement.units(Kind.EACH_WAY, 9.0, Outcome.PLACED)).isEqualTo(1.0);
        assertThat(Settlement.units(Kind.EACH_WAY, 9.0, Outcome.WON)).isEqualTo(10.0);
        assertThat(Settlement.outcome(Kind.EACH_WAY, 9.0, 3, 2, false)).isEqualTo(Outcome.LOST);
        assertThat(Settlement.units(Kind.EACH_WAY, 9.0, Outcome.LOST)).isEqualTo(-2.0);
        // Void: scratched or abandoned, or no price known at the cutoff.
        assertThat(Settlement.outcome(Kind.TOP, 4.0, 1, 3, true)).isEqualTo(Outcome.VOID);
        assertThat(Settlement.outcome(Kind.VALUE, null, 1, 3, false)).isEqualTo(Outcome.VOID);
        assertThat(Settlement.staked(Kind.VALUE, Outcome.VOID)).isZero();
        assertThat(Settlement.staked(Kind.EACH_WAY, Outcome.LOST)).isEqualTo(2.0);
    }

    @Test
    void aBetSettlesAgainstTheRaceAsItFinished() {
        var finish = new SelectionRepository.Finish(false, 3, Map.of(A, 1, B, 2), Set.of(C));
        assertThat(Backtest.bet(DAY, Kind.TOP, Confidence.HIGH, 3.5, A, finish).units())
                .isEqualTo(2.5);
        var second = Backtest.bet(DAY, Kind.TOP, Confidence.HIGH, 3.5, B, finish);
        assertThat(second.outcome()).isEqualTo(Outcome.LOST);
        assertThat(second.position()).isEqualTo(2);
        assertThat(Backtest.bet(DAY, Kind.TOP, Confidence.HIGH, 3.5, C, finish).outcome())
                .isEqualTo(Outcome.VOID);
        var abandoned = new SelectionRepository.Finish(true, 3, Map.of(), Set.of());
        assertThat(Backtest.bet(DAY, Kind.TOP, Confidence.HIGH, 3.5, A, abandoned).outcome())
                .isEqualTo(Outcome.VOID);
    }

    @Test
    void theFavouriteIsTheShortestPricedRunnerStillIn() {
        var race =
                new Inputs.Race(
                        UUID.randomUUID(),
                        DAY,
                        null,
                        1200,
                        null,
                        null,
                        null,
                        null,
                        List.of(
                                runner(A, 2.0, true),
                                runner(B, 3.0, false),
                                runner(C, null, false)));
        assertThat(Backtest.favourite(race)).map(Inputs.Runner::id).contains(B);
    }

    @Test
    void linesCountStakeReturnAndRates() {
        var bets =
                List.of(
                        bet(Kind.TOP, 5.0, 1, Outcome.WON, 4, 1),
                        bet(Kind.TOP, 3.0, 3, Outcome.LOST, -1, 1),
                        bet(Kind.TOP, 2.0, null, Outcome.LOST, -1, 1),
                        bet(Kind.TOP, null, 1, Outcome.VOID, 0, 0));
        var line = BacktestReport.line("top", bets);
        assertThat(line.bets()).isEqualTo(4);
        assertThat(line.voided()).isEqualTo(1);
        assertThat(line.won()).isEqualTo(1);
        assertThat(line.placed()).isEqualTo(2);
        assertThat(line.staked()).isEqualTo(3.0);
        assertThat(line.units()).isEqualTo(2.0);
        assertThat(line.strikeRate()).isEqualTo(0.3333);
        assertThat(line.roi()).isEqualTo(0.6667);
        assertThat(line.averageWinPrice()).isEqualTo(5.0);

        var report =
                BacktestReport.of(DAY, DAY, 60, List.of(DAY, DAY, DAY, DAY), 3, bets, List.of());
        assertThat(report.unpricedPicks()).isEqualTo(1);
        assertThat(report.byMonth())
                .extracting(BacktestReport.Line::group)
                .containsExactly("2026-07");
        assertThat(report.favourite().roi()).isNull();
        assertThat(report.text())
                .contains("Backtest of races from 2026-07-04 to 2026-07-04\n", "top", "66.7%")
                .doesNotContain("asked for");
    }

    @Test
    void theReportSaysWhichDaysItCoversWhenThatIsLessThanAskedFor() {
        var asked = LocalDate.of(2026, 1, 1);
        var report =
                BacktestReport.of(
                        asked, DAY, 60, List.of(DAY, DAY.minusDays(3)), 1, List.of(), List.of());
        assertThat(report.firstRaceDay()).isEqualTo(DAY.minusDays(3));
        assertThat(report.lastRaceDay()).isEqualTo(DAY);
        assertThat(report.coverage())
                .isEqualTo(
                        "Backtest of races from 2026-07-01 to 2026-07-04 (asked for 2026-01-01 to"
                                + " 2026-07-04; the database has no finished races with form"
                                + " outside those days)");

        var empty = BacktestReport.of(asked, DAY, 60, List.of(), 0, List.of(), List.of());
        assertThat(empty.races()).isZero();
        assertThat(empty.firstRaceDay()).isNull();
        assertThat(empty.coverage())
                .isEqualTo(
                        "Backtest: no finished races with form in the database from 2026-01-01"
                                + " to 2026-07-04");
    }

    private static Bet bet(
            Kind kind, Double price, Integer position, Outcome o, double units, double staked) {
        return new Bet(DAY, kind, Confidence.MEDIUM, price, position, o, units, staked);
    }

    private static Inputs.Runner runner(UUID id, Double price, boolean scratched) {
        return new Inputs.Runner(
                id, 1, "H", scratched, null, null, null, price, null, null, null, null, null,
                Map.of(), List.of());
    }
}
