package com.kmlmap.dto;

import java.util.List;

/**
 * The upload rules and map options, so that the page can check a file before
 * sending it. (Only these public values are shared; no server configuration or secrets.)
 *
 * @param imagery the satellite imagery provider of the map
 */
public record SettingsResponse(
        long maxFileSizeBytes,
        String maxFileSizeText,
        List<String> allowedExtensions,
        int maxFeaturesPerFile,
        Imagery imagery) {

    /**
     * The satellite imagery provider.
     *
     * @param provider      esri, maptiler or custom (the tile addresses of esri and maptiler are in the page)
     * @param apiKey        the provider's browser key, or null; it is part of every tile request, so it is
     *                      not a secret and must be restricted to this website in the provider's console
     * @param url           custom only: the tile address with {z}/{x}/{y}
     * @param attribution   custom only: the provider's credit line (plain text)
     * @param maxNativeZoom custom only: the provider's highest zoom level
     */
    public record Imagery(String provider, String apiKey, String url, String attribution, Integer maxNativeZoom) {
    }
}
