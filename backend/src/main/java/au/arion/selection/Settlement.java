package au.arion.selection;

import au.arion.analysis.Engine.Kind;

/**
 * How a selection settles at one unit a bet, in Java for the backtest. The same rules as {@link
 * SelectionRepository#settle} applies in SQL to published selections: each way is a unit on each
 * leg with the place leg at a quarter of the win odds; abandoned races, scratched runners and picks
 * without a price are void.
 */
final class Settlement {
    private Settlement() {}

    enum Outcome {
        WON,
        PLACED,
        LOST,
        VOID
    }

    /**
     * @param position the finishing position, or null when unplaced or unknown
     * @param placesPaid places an each-way bet is paid on
     */
    static Outcome outcome(
            Kind kind, Double price, Integer position, int placesPaid, boolean voided) {
        if (voided || price == null || price <= 1) return Outcome.VOID;
        if (position != null && position == 1) return Outcome.WON;
        if (kind == Kind.EACH_WAY && position != null && position <= placesPaid) {
            return Outcome.PLACED;
        }
        return Outcome.LOST;
    }

    /** Profit or loss in units. */
    static double units(Kind kind, Double price, Outcome outcome) {
        boolean eachWay = kind == Kind.EACH_WAY;
        return switch (outcome) {
            case VOID -> 0;
            case WON -> eachWay ? (price - 1) + (price - 1) / 4 : price - 1;
            case PLACED -> (price - 1) / 4 - 1;
            case LOST -> eachWay ? -2 : -1;
        };
    }

    /** Units at risk. */
    static double staked(Kind kind, Outcome outcome) {
        if (outcome == Outcome.VOID) return 0;
        return kind == Kind.EACH_WAY ? 2 : 1;
    }
}
