package com.kmlmap.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;

/**
 * Makes the application wait for MySQL at startup instead of crashing.
 *
 * <p>When Docker starts both containers at the same time (after a reboot or
 * {@code docker compose restart}), the application can be ready before MySQL
 * accepts connections. As soon as the database connection pool is created,
 * this class tries to open a connection and, while that fails, logs a warning
 * and tries again every few seconds. Only after
 * {@code app.database.startup-max-wait} (default 5 minutes) does startup fail,
 * with a clear message.</p>
 */
@Component
public class DatabaseStartupWaiter implements BeanPostProcessor {

    private static final Logger log = LoggerFactory.getLogger(DatabaseStartupWaiter.class);

    private final Duration maxWait;
    private final Duration retryInterval;

    public DatabaseStartupWaiter(Environment environment) {
        this.maxWait = environment.getProperty("app.database.startup-max-wait", Duration.class, Duration.ofMinutes(5));
        this.retryInterval = environment.getProperty("app.database.startup-retry-interval", Duration.class, Duration.ofSeconds(3));
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof DataSource dataSource) {
            waitUntilReachable(dataSource);
        }
        return bean;
    }

    private void waitUntilReachable(DataSource dataSource) {
        long deadline = System.nanoTime() + maxWait.toNanos();
        for (int attempt = 1; ; attempt++) {
            try (Connection ignored = dataSource.getConnection()) {
                if (attempt > 1) {
                    log.info("Database is reachable now (attempt {}).", attempt);
                }
                return;
            } catch (SQLException e) {
                if (System.nanoTime() >= deadline) {
                    throw new IllegalStateException("The database could not be reached within " + maxWait.toSeconds()
                            + " seconds: " + rootMessage(e) + ". Check that MySQL is running and that DB_HOST, DB_PORT, "
                            + "DB_NAME, DB_USERNAME and DB_PASSWORD are correct.", e);
                }
                log.warn("Waiting for the database (attempt {}): {}. Trying again in {} s.",
                        attempt, rootMessage(e), retryInterval.toSeconds());
                sleep();
            }
        }
    }

    private void sleep() {
        try {
            Thread.sleep(retryInterval);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the database", e);
        }
    }

    /** The innermost cause, e.g. "ConnectException: Connection refused". */
    private static String rootMessage(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String type = root.getClass().getSimpleName();
        if (root.getMessage() == null || root.getMessage().isBlank()) {
            return type;
        }
        return type + ": " + root.getMessage().lines().findFirst().orElse("");
    }
}
