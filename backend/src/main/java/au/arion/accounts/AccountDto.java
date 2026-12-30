package au.arion.accounts;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;

/** Request and response bodies of the account API. Requests are validated at the controller. */
final class AccountDto {
    private AccountDto() {}

    record Register(
            @NotBlank @Email @Size(max = 254) String email,
            @NotNull String password,
            @NotBlank @Size(max = 60) String displayName) {}

    record Login(
            @NotBlank @Size(max = 254) String email, @NotNull @Size(max = 1024) String password) {}

    record ProfileChange(@Size(min = 1, max = 60) String displayName, Boolean notifySelections) {}

    record PasswordChange(@NotNull @Size(max = 1024) String current, @NotNull String next) {}

    record Confirm(@NotNull @Size(max = 1024) String password) {}

    /**
     * The signed-in client's own profile. {@code premium} says whether they see paid features
     * (always true when Arion takes no payments).
     */
    record Profile(
            long id,
            String email,
            String displayName,
            String role,
            boolean notifySelections,
            Instant createdAt,
            boolean premium) {}
}
