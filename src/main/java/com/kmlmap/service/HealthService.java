package com.kmlmap.service;

import com.kmlmap.dto.HealthResponse;
import com.kmlmap.dto.HealthResponse.ComponentHealth;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.BuildProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Collects the status of the application and the services it depends on.
 * Messages never contain host names, user names or passwords.
 */
@Service
public class HealthService {

    private static final Logger log = LoggerFactory.getLogger(HealthService.class);

    private final String applicationName;
    private final String version;
    private final JdbcTemplate jdbc;

    public HealthService(@Value("${spring.application.name}") String applicationName,
                         ObjectProvider<BuildProperties> buildProperties,
                         DataSource dataSource) {
        this.applicationName = applicationName;
        BuildProperties build = buildProperties.getIfAvailable();
        this.version = build != null ? build.getVersion() : "development";
        this.jdbc = new JdbcTemplate(dataSource);
        this.jdbc.setQueryTimeout(3);
    }

    /** Full health report: the application is UP only when every check is UP. */
    public HealthResponse check() {
        Map<String, ComponentHealth> checks = new LinkedHashMap<>();
        checks.put("application", ComponentHealth.up());
        checks.put("database", checkDatabase());
        boolean allUp = checks.values().stream().allMatch(c -> "UP".equals(c.status()));
        return new HealthResponse(allUp ? "UP" : "DOWN", applicationName, version, checks, Instant.now());
    }

    /** Liveness: the web server answers. Used by the Docker health check. */
    public HealthResponse live() {
        return new HealthResponse("UP", applicationName, version, Map.of(), Instant.now());
    }

    private ComponentHealth checkDatabase() {
        try {
            Integer one = jdbc.queryForObject("SELECT 1", Integer.class);
            return one != null && one == 1 ? ComponentHealth.up() : ComponentHealth.down("Unexpected answer from the database");
        } catch (RuntimeException e) {
            log.warn("Health check: database not reachable: {}", e.getMessage());
            return ComponentHealth.down("The database is not reachable");
        }
    }
}
