package com.khoaphamlee.wallet;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * A real Tomcat with application-prod.yaml, as on the demo server. The database and Redis settings are
 * replaced by the containers.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "app.rate-limit.enabled=true",
            "management.server.port=0",
            // The log format is set for the whole JVM, so it would also change for the other tests.
            "LOG_FORMAT=",
            "DB_URL=unused",
            "DB_USERNAME=unused",
            "DB_PASSWORD=unused",
            "DB_OWNER_USERNAME=unused",
            "DB_OWNER_PASSWORD=unused",
            "REDIS_HOST=unused",
            "RABBITMQ_HOST=unused",
            "RABBITMQ_USERNAME=unused",
            "RABBITMQ_PASSWORD=unused",
            "MAIL_HOST=unused",
            "MAIL_USERNAME=unused",
            "MAIL_PASSWORD=unused",
            "MAIL_FROM=unused",
            "JWT_SECRET=test-secret-that-is-only-used-in-this-test",
            "PIN_KEY=test-key-that-is-only-used-in-this-test",
            "CORS_ALLOWED_ORIGINS=https://wallet.example.com",
            "MOCK_GATEWAY_BASE_URL=https://wallet.example.com",
            "MOCK_GATEWAY_SECRET=test-secret-that-is-only-used-in-this-test"
        })
@ActiveProfiles({"prod", "demo"})
@AutoConfigureMetrics
@Import(TestcontainersConfiguration.class)
public @interface ProductionTest {}
