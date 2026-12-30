package au.arion.accounts;

import jakarta.servlet.DispatcherType;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.header.writers.StaticHeadersWriter;

/**
 * The API is a same-origin JSON API for the web app. Sessions are server-side (Spring Session JDBC)
 * behind an HttpOnly, SameSite=Lax cookie, and every unsafe request carries the CSRF token the app
 * reads from the readable XSRF-TOKEN cookie (double submit). Unauthenticated calls get a bare 401,
 * never a redirect to a login page. Everything outside /api is the static web app.
 */
@Configuration
class Security {
    static final String LOGIN = "/api/v1/auth/login";
    static final String REGISTER = "/api/v1/auth/register";
    static final String LOGOUT = "/api/v1/auth/logout";
    static final String CSRF = "/api/v1/auth/csrf";

    /**
     * Stripe's webhook: no session and no CSRF token, because Stripe is the caller. Its signature,
     * checked on every delivery, takes their place.
     */
    static final String STRIPE_WEBHOOK = "/api/v1/billing/webhook";

    /**
     * Only Arion's own files run, connect and render: the web build bundles its engine (CanvasKit,
     * compiled as WebAssembly), fonts and icons, so nothing loads from elsewhere. Flutter styles
     * elements inline, which is the one relaxation.
     */
    static final String CONTENT_POLICY =
            "default-src 'self'; script-src 'self' 'wasm-unsafe-eval'; "
                    + "style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; "
                    + "font-src 'self' data:; connect-src 'self'; worker-src 'self' blob:; "
                    + "manifest-src 'self'; object-src 'none'; base-uri 'self'; "
                    + "form-action 'self'; frame-ancestors 'none'";

    static final String PERMISSIONS = "camera=(), microphone=(), geolocation=(), payment=()";

    @Bean
    SecurityFilterChain api(HttpSecurity http, SecurityContextRepository contexts)
            throws Exception {
        http.securityContext(c -> c.securityContextRepository(contexts))
                .csrf(c -> c.spa().ignoringRequestMatchers(STRIPE_WEBHOOK))
                .authorizeHttpRequests(
                        a ->
                                a
                                        // The original request was already authorised; async
                                        // dispatches carry on SSE streams and error pages.
                                        .dispatcherTypeMatchers(
                                                DispatcherType.ASYNC, DispatcherType.ERROR)
                                        .permitAll()
                                        .requestMatchers(HttpMethod.GET, CSRF)
                                        .permitAll()
                                        .requestMatchers(HttpMethod.POST, LOGIN, REGISTER)
                                        .permitAll()
                                        .requestMatchers(HttpMethod.POST, STRIPE_WEBHOOK)
                                        .permitAll()
                                        .requestMatchers("/api/v1/admin/**")
                                        .hasRole("ADMIN")
                                        .requestMatchers("/api/**")
                                        .authenticated()
                                        .anyRequest()
                                        .permitAll())
                .exceptionHandling(
                        e ->
                                e.authenticationEntryPoint(
                                        new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .logout(
                        l ->
                                l.logoutUrl(LOGOUT)
                                        .logoutSuccessHandler(
                                                new HttpStatusReturningLogoutSuccessHandler(
                                                        HttpStatus.NO_CONTENT)))
                .requestCache(c -> c.disable())
                .formLogin(f -> f.disable())
                .httpBasic(b -> b.disable())
                .headers(
                        h ->
                                h.referrerPolicy(r -> r.policy(ReferrerPolicy.SAME_ORIGIN))
                                        .contentSecurityPolicy(
                                                c -> c.policyDirectives(CONTENT_POLICY))
                                        .addHeaderWriter(
                                                new StaticHeadersWriter(
                                                        "Permissions-Policy", PERMISSIONS)));
        return http.build();
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    AuthenticationManager authenticationManager(PasswordLogin login) {
        return new ProviderManager(login);
    }

    @Bean
    LoginThrottle loginThrottle() {
        return new LoginThrottle(Clock.systemUTC());
    }
}
