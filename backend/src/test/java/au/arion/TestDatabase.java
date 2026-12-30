package au.arion;

import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A disposable database provisioned by {@code scripts/local.sh test}: migrated as the owner,
 * emptied, then used as the least-privileged app role, exactly as in production. Tests that use it
 * are skipped unless ARION_TEST_DB_URL is set.
 */
public final class TestDatabase {
    public static final String URL_ENV = "ARION_TEST_DB_URL";

    public final JdbcTemplate app;
    public final JdbcTemplate owner;
    public final TransactionTemplate tx;

    private TestDatabase(DataSource appDs, DataSource ownerDs) {
        this.app = new JdbcTemplate(appDs);
        this.owner = new JdbcTemplate(ownerDs);
        this.tx = new TransactionTemplate(new DataSourceTransactionManager(appDs));
    }

    public static TestDatabase fresh() {
        String url = System.getenv(URL_ENV);
        var ownerDs =
                new DriverManagerDataSource(
                        url, env("ARION_TEST_OWNER_USER"), env("ARION_TEST_OWNER_PASSWORD"));
        var appDs =
                new DriverManagerDataSource(
                        url, env("ARION_TEST_APP_USER"), env("ARION_TEST_APP_PASSWORD"));
        Flyway.configure()
                .dataSource(ownerDs)
                .locations("classpath:db/migration")
                .cleanDisabled(true)
                .load()
                .migrate();
        var db = new TestDatabase(appDs, ownerDs);
        db.owner.execute(
                """
                TRUNCATE arion.venue, arion.horse, arion.jockey, arion.trainer, arion.domain_event,
                         arion.fetch_log, arion.app_user, arion.job_run, arion.ml_model,
                         arion.event_cursor, arion.stripe_event CASCADE
                """);
        return db;
    }

    /** A new connection as the app role, for code that needs its own (LISTEN). */
    public static java.sql.Connection appConnection() throws java.sql.SQLException {
        return java.sql.DriverManager.getConnection(
                System.getenv(URL_ENV), env("ARION_TEST_APP_USER"), env("ARION_TEST_APP_PASSWORD"));
    }

    private static String env(String name) {
        String v = System.getenv(name);
        return v == null ? "" : v;
    }

    public long count(String sql, Object... args) {
        Long n = app.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }
}
