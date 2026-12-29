package com.kmlmap.platform.gis;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Addresses of the outside data services ({@code app.gis.*}, explained in application.properties). An empty address
 * switches a service off: the page then says so instead of showing anything.
 */
@ConfigurationProperties(prefix = "app.gis")
public record GisProperties(
        @DefaultValue("true") boolean environmentEnabled,
        @DefaultValue("") String elevationTileUrl,
        @DefaultValue("") String protectedAreasUrl,
        @DefaultValue("") String landCoverUrl,
        @DefaultValue("") String floodWmsUrl,
        @DefaultValue("") String floodWmsLayer,
        @DefaultValue("") String floodName,
        @DefaultValue("") String floodAttribution,
        @DefaultValue("") String surfaceWaterTileUrl,
        @DefaultValue("") String wetlandsUrl,
        @DefaultValue("") String waybackConfigUrl,
        @DefaultValue("") String extraLayerName,
        @DefaultValue("") String extraLayerWmsUrl,
        @DefaultValue("") String extraLayerWmsLayers,
        @DefaultValue("") String extraLayerAttribution) {
}
