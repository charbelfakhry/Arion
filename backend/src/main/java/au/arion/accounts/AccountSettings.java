package au.arion.accounts;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Account settings ({@code arion.accounts}).
 *
 * @param openRegistration whether anyone may sign up; when false, only existing clients sign in
 */
@Validated
@ConfigurationProperties("arion.accounts")
public record AccountSettings(@DefaultValue("true") boolean openRegistration) {}
