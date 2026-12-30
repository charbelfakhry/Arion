package au.arion.accounts;

/**
 * Work that must happen before an account is deleted, such as stopping charges. Runs after the
 * password is confirmed; throwing a {@code ResponseStatusException} keeps the account.
 */
public interface AccountClosing {
    void beforeClose(long userId);
}
