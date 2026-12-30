package au.arion.accounts;

import java.io.Serial;
import java.io.Serializable;
import java.security.Principal;

/**
 * The signed-in client, as kept in the session. Only the id and role are stored: everything else is
 * read fresh, so a profile change never leaves stale copies in sessions. The principal name is the
 * id, which Spring Session indexes so all of a client's sessions can be ended at once.
 */
public record Account(long id, Role role) implements Principal, Serializable {
    @Serial private static final long serialVersionUID = 1L;

    public enum Role {
        USER,
        ADMIN
    }

    @Override
    public String getName() {
        return Long.toString(id);
    }
}
