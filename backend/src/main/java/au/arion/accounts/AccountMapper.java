package au.arion.accounts;

/** Account rows to response bodies. */
final class AccountMapper {
    private AccountMapper() {}

    static AccountDto.Profile profile(UserRepository.UserRow u, boolean premium) {
        return new AccountDto.Profile(
                u.id(),
                u.email(),
                u.displayName(),
                u.role().name(),
                u.notifySelections(),
                u.createdAt(),
                premium);
    }
}
