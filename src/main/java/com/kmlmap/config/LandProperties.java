package com.kmlmap.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/** Settings of the land analysis ({@code app.land.*}); they are explained in application.properties. */
@ConfigurationProperties(prefix = "app.land")
public record LandProperties(
        @DefaultValue("true") boolean surroundingsEnabled,
        @DefaultValue({}) List<String> overpassUrls,
        @DefaultValue("") String reportTileUrl,
        @DefaultValue("KML-Interactive-Map") String userAgent,
        @DefaultValue("5000") int maxLandsPerFile,
        @DefaultValue("200000") int maxStoredPointsPerFile) {
}
