package com.kmlmap.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The title and description of the OpenAPI document shown at /swagger-ui.html.
 * (springdoc builds the list of endpoints from the controllers itself.)
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI kmlMapOpenApi() {
        return new OpenAPI().info(new Info()
                .title("KML Interactive Map API")
                .version("1.1.0")
                .description("Upload KML files, list and manage them, read their placemarks, search and get statistics. "
                        + "Requests that change data (POST, PATCH, DELETE) must send the header "
                        + "\"X-Requested-With: XMLHttpRequest\". Errors are JSON objects with status, error (a code), "
                        + "message, path and timestamp. The same endpoints also answer under /api/kml "
                        + "(POST /api/kml/upload, PATCH /api/kml/{id}/visibility) and /api/dashboard/statistics."));
    }
}
