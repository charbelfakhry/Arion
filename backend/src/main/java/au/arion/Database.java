package au.arion;

import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class Database {
    // Migrations run as the schema owner; the request pool never needs that password.
    @Bean(initMethod = "migrate")
    Flyway schema(
            @Value("${spring.datasource.url}") String url,
            @Value("${ARION_MIGRATOR_USER}") String owner,
            @Value("${ARION_MIGRATOR_PASSWORD}") String password) {
        return Flyway.configure()
                .dataSource(url, owner, password)
                .locations("classpath:db/migration")
                .cleanDisabled(true)
                .load();
    }
}
