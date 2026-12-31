package au.arion.accounts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import au.arion.accounts.Account.Role;
import java.lang.reflect.Method;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

class ViewersTest {

    /** Paid only for client 7. */
    private final Viewers viewers =
            new Viewers(
                    new PaidAccess() {
                        @Override
                        public boolean paywall() {
                            return true;
                        }

                        @Override
                        public boolean premium(long userId) {
                            return userId == 7;
                        }
                    });

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @SuppressWarnings("unused")
    void handler(Viewer me, Account account, long id) {}

    private static MethodParameter parameter(int index) throws NoSuchMethodException {
        Method m =
                ViewersTest.class.getDeclaredMethod(
                        "handler", Viewer.class, Account.class, long.class);
        return new MethodParameter(m, index);
    }

    @Test
    void resolvesOnlyViewerParameters() throws Exception {
        assertThat(viewers.supportsParameter(parameter(0))).isTrue();
        assertThat(viewers.supportsParameter(parameter(1))).isFalse();
        assertThat(viewers.supportsParameter(parameter(2))).isFalse();
    }

    @Test
    void theViewerCarriesTheCallersIdAndWhetherTheyHavePaid() throws Exception {
        SecurityContextHolder.getContext()
                .setAuthentication(PasswordLogin.signedIn(new Account(7, Role.USER)));
        assertThat(viewers.resolveArgument(parameter(0), null, null, null))
                .isEqualTo(new Viewer(7, true));

        SecurityContextHolder.getContext()
                .setAuthentication(PasswordLogin.signedIn(new Account(8, Role.USER)));
        assertThat(viewers.resolveArgument(parameter(0), null, null, null))
                .isEqualTo(new Viewer(8, false));
    }

    @Test
    void noSignedInClientIsUnauthorised() {
        assertThatThrownBy(() -> viewers.resolveArgument(parameter(0), null, null, null))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("401");
    }
}
