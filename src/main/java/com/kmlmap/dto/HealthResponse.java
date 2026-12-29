package com.kmlmap.dto;

import java.time.Instant;
import java.util.Map;

/**
 * Body of {@code GET /api/health}.
 *
 * @param status      UP when every check passed, DOWN otherwise
 * @param application application name
 * @param version     application version (from the Maven build)
 * @param checks      result of each check, e.g. {@code database -> UP}
 * @param time        server time of the answer (UTC)
 */
public record HealthResponse(String status, String application, String version,
                             Map<String, ComponentHealth> checks, Instant time) {

    /** Result of one check; {@code message} explains a DOWN status and is null when UP. */
    public record ComponentHealth(String status, String message) {

        public static ComponentHealth up() {
            return new ComponentHealth("UP", null);
        }

        public static ComponentHealth down(String message) {
            return new ComponentHealth("DOWN", message);
        }
    }
}
