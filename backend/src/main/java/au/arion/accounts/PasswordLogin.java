package au.arion.accounts;

import java.util.List;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Component;

/**
 * Email and password sign-in. Every failure is the same {@link BadCredentialsException}, and an
 * unknown email still pays for one hash, so neither the answer nor its timing reveals whether an
 * account exists.
 */
@Component
class PasswordLogin implements AuthenticationProvider {
    private final UserRepository users;
    private final Passwords passwords;

    PasswordLogin(UserRepository users, Passwords passwords) {
        this.users = users;
        this.passwords = passwords;
    }

    @Override
    public Authentication authenticate(Authentication request) {
        String email = request.getName();
        String password = String.valueOf(request.getCredentials());
        var found = users.byEmail(email);
        if (found.isEmpty()) {
            passwords.burn(password);
            throw new BadCredentialsException("bad credentials");
        }
        var c = found.get();
        if (!passwords.matches(password, c.passwordHash())) {
            throw new BadCredentialsException("bad credentials");
        }
        return signedIn(new Account(c.id(), c.role()));
    }

    static Authentication signedIn(Account account) {
        return UsernamePasswordAuthenticationToken.authenticated(
                account, null, List.of(new SimpleGrantedAuthority("ROLE_" + account.role())));
    }

    @Override
    public boolean supports(Class<?> type) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom(type);
    }
}
