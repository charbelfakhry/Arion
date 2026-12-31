package au.arion.accounts;

/**
 * The signed-in client as one request sees them: who they are, and whether paid features are theirs
 * right now. A handler that shapes paid content declares a {@code Viewer} parameter instead of
 * taking the {@link Account} and asking {@link PaidAccess} itself; {@link Viewers} resolves it once
 * per request, so the answer cannot differ between parts of one response.
 */
public record Viewer(long id, boolean premium) {}
