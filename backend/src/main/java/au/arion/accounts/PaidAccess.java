package au.arion.accounts;

/**
 * Who may see paid features (selections, their reasons and analysis, selection alerts). Declared
 * here, next to the account it is about, and implemented by billing, so no feature depends on how
 * payment works and billing stays a leaf that nothing imports.
 */
public interface PaidAccess {
    /** Whether paid features need a subscription at all; false when Arion takes no payments. */
    boolean paywall();

    /** Whether this client sees paid features now. Always true without a paywall. */
    boolean premium(long userId);
}
