package au.arion;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** Arion. Each feature's settings are a validated {@code *Settings} record, found by the scan. */
@SpringBootApplication
@ConfigurationPropertiesScan
public class ArionApplication {
    public static void main(String[] args) {
        SpringApplication.run(ArionApplication.class, args);
    }
}
