package com.khoaphamlee.wallet;

import org.springframework.boot.flyway.autoconfigure.FlywayConnectionDetails;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * PostgreSQL with two users, set up by the same script as in production. The application, and with it the
 * {@code JdbcTemplate} of the tests, only has the rights of {@code wallet_app}. So a test fails if a
 * migration forgets a GRANT.
 */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresConfiguration {

    private static final String APP_USER = "wallet_app";
    private static final String APP_PASSWORD = "it's only for tests";

    /** For test data that the application itself could never create, such as deleted rows. */
    public record DatabaseOwner(JdbcTemplate jdbc) {}

    @Bean
    @ServiceConnection(type = FlywayConnectionDetails.class)
    PostgreSQLContainer postgresContainer() {
        return new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"))
                .withEnv("APP_DB_PASSWORD", APP_PASSWORD)
                .withCopyFileToContainer(
                        MountableFile.forHostPath("../deploy/postgres/create-app-user.sh"),
                        "/docker-entrypoint-initdb.d/create-app-user.sh");
    }

    @Bean
    JdbcConnectionDetails applicationConnection(PostgreSQLContainer postgresContainer) {
        return new JdbcConnectionDetails() {
            @Override
            public String getUsername() {
                return APP_USER;
            }

            @Override
            public String getPassword() {
                return APP_PASSWORD;
            }

            @Override
            public String getJdbcUrl() {
                return postgresContainer.getJdbcUrl();
            }
        };
    }

    @Bean
    DatabaseOwner databaseOwner(PostgreSQLContainer postgresContainer) {
        return new DatabaseOwner(new JdbcTemplate(new DriverManagerDataSource(
                postgresContainer.getJdbcUrl(), postgresContainer.getUsername(), postgresContainer.getPassword())));
    }
}
