package au.arion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import au.arion.accounts.AccountSettings;
import au.arion.alerts.PushSettings;
import au.arion.billing.BillingSettings;
import au.arion.events.EventSettings;
import au.arion.feed.FeedSettings;
import au.arion.jobs.JobSettings;
import au.arion.selection.BacktestSettings;
import au.arion.selection.ModelSettings;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.bind.handler.NoUnboundElementsBindHandler;
import org.springframework.boot.context.properties.bind.validation.ValidationBindHandler;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.ClassPathResource;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

/** Settings bind as the running app binds them: through Spring's binder and Bean Validation. */
class SettingsTest {
    private static final LocalValidatorFactoryBean VALIDATOR = validator();

    private static LocalValidatorFactoryBean validator() {
        var v = new LocalValidatorFactoryBean();
        v.afterPropertiesSet();
        return v;
    }

    @AfterAll
    static void close() {
        VALIDATOR.close();
    }

    private static <T> T bind(Binder binder, Class<T> type) {
        String prefix = type.getAnnotation(ConfigurationProperties.class).value();
        return binder.bindOrCreate(prefix, Bindable.of(type), new ValidationBindHandler(VALIDATOR));
    }

    private static <T> T bind(Map<String, String> values, Class<T> type) {
        return bind(new Binder(new MapConfigurationPropertySource(values)), type);
    }

    /** application.yml with no env vars set: every default must itself be valid. */
    private static final List<Class<?>> ALL =
            List.of(
                    AccountSettings.class,
                    FeedSettings.class,
                    JobSettings.class,
                    EventSettings.class,
                    PushSettings.class,
                    ModelSettings.class,
                    BillingSettings.class,
                    BacktestSettings.class);

    /** application.yml as shipped, with no env vars set. */
    private static Binder shipped() throws IOException {
        var sources = new MutablePropertySources();
        new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"))
                .forEach(sources::addLast);
        return new Binder(
                ConfigurationPropertySources.from(sources),
                new PropertySourcesPlaceholdersResolver(sources));
    }

    @Test
    void theShippedDefaultsAreValid() throws IOException {
        var binder = shipped();

        assertThat(bind(binder, AccountSettings.class).openRegistration()).isTrue();
        var feed = bind(binder, FeedSettings.class);
        assertThat(feed.api()).isEqualTo("https://api-affiliates.ladbrokes.com.au/affiliates/v1");
        assertThat(feed.requestsPerSecond()).isEqualTo(4);
        assertThat(bind(binder, JobSettings.class))
                .isEqualTo(new JobSettings(true, 60, 0, "0 0 5 * * *"));
        assertThat(bind(binder, EventSettings.class))
                .isEqualTo(new EventSettings(true, true, 14, 30));
        assertThat(bind(binder, PushSettings.class).enabled()).isFalse();
        assertThat(bind(binder, ModelSettings.class)).isEqualTo(new ModelSettings("", "", 0.35));
        var billing = bind(binder, BillingSettings.class);
        assertThat(billing.enabled()).isFalse();
        assertThat(billing.publicUrl()).isEqualTo("http://127.0.0.1:8180");
        // Off unless asked for, and picking at the live schedule's lead.
        assertThat(bind(binder, BacktestSettings.class)).isEqualTo(new BacktestSettings(0, 60, ""));
    }

    /** A key the record does not have would be ignored silently; every shipped key must land. */
    @Test
    void everyShippedKeyBindsToARecordComponent() throws IOException {
        var binder = shipped();
        for (var type : ALL) {
            String prefix = type.getAnnotation(ConfigurationProperties.class).value();
            binder.bindOrCreate(
                    prefix,
                    Bindable.of(type),
                    new NoUnboundElementsBindHandler(new ValidationBindHandler(VALIDATOR)));
        }
    }

    /** The keys the env vars and the tests set turn billing on. */
    @Test
    void theStripeKeysTurnBillingOn() {
        var billing =
                bind(
                        Map.of(
                                "arion.billing.secret-key", "sk_test_x",
                                "arion.billing.price", "price_x",
                                "arion.billing.webhook-secret", "whsec_x"),
                        BillingSettings.class);
        assertThat(billing.enabled()).isTrue();
        assertThat(billing.price()).isEqualTo("price_x");
    }

    @Test
    void missingKeysTakeTheRecordsDefaults() {
        assertThat(bind(Map.of(), JobSettings.class))
                .isEqualTo(new JobSettings(true, 60, 0, "0 0 5 * * *"));
        assertThat(bind(Map.of(), BillingSettings.class).api()).isEqualTo("https://api.stripe.com");
    }

    @Test
    void valuesAreNormalised() {
        var feed =
                bind(
                        Map.of(
                                "arion.feed.api", "https://api.example/v1//",
                                "arion.feed.form", "https://form.example/",
                                "arion.feed.key", "  k  "),
                        FeedSettings.class);
        assertThat(feed.api()).isEqualTo("https://api.example/v1");
        assertThat(feed.form()).isEqualTo("https://form.example");
        assertThat(feed.key()).isEqualTo("k");
    }

    @Test
    void aBadValueStopsStartupAndNamesTheSetting() {
        record Bad(String key, String value, Class<?> type) {}
        var cases =
                new Bad[] {
                    new Bad("arion.jobs.selection-lead-minutes", "1", JobSettings.class),
                    new Bad("arion.jobs.backfill-days", "-1", JobSettings.class),
                    new Bad("arion.jobs.backfill-days", "15", JobSettings.class),
                    new Bad("arion.events.retention-days", "1", EventSettings.class),
                    new Bad("arion.events.fetch-log-retention-days", "0", EventSettings.class),
                    new Bad("arion.ml.weight", "1.5", ModelSettings.class),
                    new Bad("arion.ml.url", "localhost:8000", ModelSettings.class),
                    new Bad("arion.push.subject", "ops@example.com", PushSettings.class),
                    new Bad("arion.billing.public-url", "arion.example", BillingSettings.class),
                    new Bad("arion.feed.requests-per-second", "0", FeedSettings.class),
                };
        for (var c : cases) {
            var values =
                    new java.util.HashMap<>(
                            Map.of(
                                    "arion.feed.api", "https://api.example",
                                    "arion.feed.form", "https://form.example"));
            values.put(c.key(), c.value());
            assertThatThrownBy(() -> bind(values, c.type()))
                    .as(c.key())
                    .isInstanceOf(BindException.class)
                    .hasStackTraceContaining(c.key().substring(c.key().lastIndexOf('.') + 1));
        }
    }

    @Test
    void theFeedNeedsItsUrls() {
        assertThatThrownBy(() -> bind(Map.of(), FeedSettings.class))
                .isInstanceOf(BindException.class);
    }

    @Test
    void secretsNeverAppearInToString() {
        var billing =
                new BillingSettings(
                        "sk_live_secret", "price_1", "whsec_secret", "https://api.stripe.com", "");
        var push = new PushSettings("pub", "private-secret", "mailto:ops@example.com");
        var ml = new ModelSettings("http://127.0.0.1:8000", "token-secret", 0.35);
        var feed = new FeedSettings("https://a", "https://f", "key-secret", true, 4);
        assertThat(billing + " " + push + " " + ml + " " + feed)
                .doesNotContain("sk_live_secret", "whsec_secret", "private-secret")
                .doesNotContain("token-secret", "key-secret")
                .contains("price_1", "pub", "***");
    }
}
