package au.arion.accounts;

import au.arion.accounts.AccountDto.Confirm;
import au.arion.accounts.AccountDto.Login;
import au.arion.accounts.AccountDto.PasswordChange;
import au.arion.accounts.AccountDto.Profile;
import au.arion.accounts.AccountDto.ProfileChange;
import au.arion.accounts.AccountDto.Register;
import au.arion.billing.BillingService;
import au.arion.billing.Entitlements;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Sign-up, sign-in and the client's own profile. Sign-out is Spring Security's logout filter at
 * {@value Security#LOGOUT}.
 */
@RestController
@RequestMapping("/api/v1")
class AccountController {
    private final UserRepository users;
    private final Passwords passwords;
    private final LoginThrottle throttle;
    private final AuthenticationManager authentication;
    private final SecurityContextRepository contexts;
    private final boolean openRegistration;
    private final Entitlements entitlements;
    private final BillingService billing;
    private final CookieCsrfTokenRepository csrfCookies =
            CookieCsrfTokenRepository.withHttpOnlyFalse();

    AccountController(
            UserRepository users,
            Passwords passwords,
            LoginThrottle throttle,
            AuthenticationManager authentication,
            SecurityContextRepository contexts,
            @Value("${arion.accounts.open-registration:true}") boolean openRegistration,
            Entitlements entitlements,
            BillingService billing) {
        this.users = users;
        this.passwords = passwords;
        this.throttle = throttle;
        this.authentication = authentication;
        this.contexts = contexts;
        this.openRegistration = openRegistration;
        this.entitlements = entitlements;
        this.billing = billing;
    }

    /** Sets the XSRF-TOKEN cookie, which the app echoes in X-XSRF-TOKEN on unsafe requests. */
    @GetMapping("/auth/csrf")
    ResponseEntity<Void> csrf(CsrfToken token) {
        token.getToken();
        return ResponseEntity.noContent().header("Cache-Control", "no-store").build();
    }

    @PostMapping("/auth/register")
    ResponseEntity<Profile> register(
            @Valid @RequestBody Register body, HttpServletRequest req, HttpServletResponse res) {
        if (!openRegistration) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String email = body.email().strip();
        var wait = throttle.attempt(req.getRemoteAddr(), email);
        if (wait.isPresent()) return tooMany(wait.get());
        Passwords.problem(body.password(), email).ifPresent(AccountController::badRequest);
        long id =
                users.create(email, body.displayName().strip(), passwords.hash(body.password()))
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.CONFLICT, "email already registered"));
        establish(new Account(id, Account.Role.USER), req, res);
        return noStore(HttpStatus.CREATED, profile(id));
    }

    @PostMapping("/auth/login")
    ResponseEntity<Profile> login(
            @Valid @RequestBody Login body, HttpServletRequest req, HttpServletResponse res) {
        String email = body.email().strip();
        var wait = throttle.attempt(req.getRemoteAddr(), email);
        if (wait.isPresent()) return tooMany(wait.get());
        Authentication auth;
        try {
            auth =
                    authentication.authenticate(
                            UsernamePasswordAuthenticationToken.unauthenticated(
                                    email, body.password()));
        } catch (BadCredentialsException e) {
            throttle.failed(email);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "wrong email or password");
        }
        throttle.succeeded(email);
        var account = (Account) auth.getPrincipal();
        users.signedIn(account.id());
        establish(account, req, res);
        return noStore(HttpStatus.OK, profile(account.id()));
    }

    @GetMapping("/me")
    ResponseEntity<Profile> me(@AuthenticationPrincipal Account me) {
        return noStore(HttpStatus.OK, profile(me.id()));
    }

    @PatchMapping("/me")
    ResponseEntity<Profile> update(
            @AuthenticationPrincipal Account me, @Valid @RequestBody ProfileChange body) {
        String name = body.displayName() == null ? null : body.displayName().strip();
        if (name != null && name.isEmpty()) badRequest("display name must not be blank");
        users.update(me.id(), name, body.notifySelections());
        return noStore(HttpStatus.OK, profile(me.id()));
    }

    /** Changes the password and signs every other session out. */
    @PostMapping("/me/password")
    ResponseEntity<Void> password(
            @AuthenticationPrincipal Account me,
            @Valid @RequestBody PasswordChange body,
            HttpServletRequest req,
            HttpServletResponse res) {
        confirm(me, body.current());
        Passwords.problem(body.next(), null).ifPresent(AccountController::badRequest);
        users.setPassword(me.id(), passwords.hash(body.next()));
        // Before the id rotates: the current row is still stored under its old id until the
        // request ends, so matching on the new id would delete this session too.
        users.endSessions(me.id(), req.getSession().getId());
        establish(me, req, res);
        return ResponseEntity.noContent().build();
    }

    /**
     * Closes the account: a subscription is cancelled at Stripe, and the blackbook, alerts, push
     * subscriptions and billing record go with it.
     */
    @DeleteMapping("/me")
    ResponseEntity<Void> delete(
            @AuthenticationPrincipal Account me,
            @Valid @RequestBody Confirm body,
            HttpServletRequest req) {
        confirm(me, body.password());
        // Stop the charges first: an account is never deleted while still being billed.
        billing.cancelForClosedAccount(me.id());
        users.delete(me.id());
        SecurityContextHolder.clearContext();
        var session = req.getSession(false);
        if (session != null) {
            try {
                session.invalidate();
            } catch (IllegalStateException alreadyGone) {
                // The session row was deleted with the account.
            }
        }
        return ResponseEntity.noContent().build();
    }

    private void confirm(Account me, String password) {
        String hash =
                users.passwordHash(me.id())
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        if (!passwords.matches(password, hash)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "wrong password");
        }
    }

    /**
     * Starts an authenticated session under a new id (no session fixation) and a new CSRF token, so
     * nothing a page planted before sign-in survives it.
     */
    private void establish(Account account, HttpServletRequest req, HttpServletResponse res) {
        if (req.getSession(false) != null) req.changeSessionId();
        else req.getSession(true);
        var strategy = SecurityContextHolder.getContextHolderStrategy();
        var context = strategy.createEmptyContext();
        context.setAuthentication(PasswordLogin.signedIn(account));
        strategy.setContext(context);
        contexts.saveContext(context, req, res);
        csrfCookies.saveToken(csrfCookies.generateToken(req), req, res);
    }

    private Profile profile(long id) {
        return users.profile(id)
                .map(u -> AccountMapper.profile(u, entitlements.premium(id)))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    private static void badRequest(String reason) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static <T> ResponseEntity<T> tooMany(Duration wait) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header("Retry-After", Long.toString(Math.max(1, wait.toSeconds())))
                .build();
    }

    private static <T> ResponseEntity<T> noStore(HttpStatus status, T body) {
        return ResponseEntity.status(status).header("Cache-Control", "no-store").body(body);
    }
}
