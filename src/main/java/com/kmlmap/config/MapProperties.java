package com.kmlmap.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Which provider supplies the satellite imagery of the map ({@code app.map.*}).
 * <p>
 * The tile addresses and credit lines of the known providers live in the page
 * (static/js/basemaps.js); here only the choice and, where a provider needs
 * one, its key are configured, so the provider can be changed in {@code .env}
 * without touching the map code.
 * <ul>
 *   <li>{@code esri} – Esri World Imagery. Works without a key; with
 *       {@code ESRI_API_KEY} (ArcGIS Location Platform) the key is sent with each tile.</li>
 *   <li>{@code maptiler} – MapTiler Satellite; needs {@code MAPTILER_API_KEY}.</li>
 *   <li>{@code custom} – any XYZ imagery service: {@code SATELLITE_TILE_URL} and
 *       {@code SATELLITE_ATTRIBUTION}.</li>
 *   <li>{@code auto} (default) – {@code custom} when a tile address is set, otherwise {@code esri}.</li>
 * </ul>
 * Keys for tile services are necessarily visible to the browser (they are part
 * of every tile request); restrict them to this website's address in the
 * provider's console.
 */
@ConfigurationProperties(prefix = "app.map")
public record MapProperties(
        @DefaultValue("auto") String imageryProvider,
        @DefaultValue("") String esriApiKey,
        @DefaultValue("") String maptilerApiKey,
        @DefaultValue("") String satelliteTileUrl,
        @DefaultValue("") String satelliteAttribution,
        @DefaultValue("19") int satelliteMaxZoom) {

    public static final String ESRI = "esri";
    public static final String MAPTILER = "maptiler";
    public static final String CUSTOM = "custom";

    private static final Pattern TILE_URL = Pattern.compile("https://[^\\s\"'<>]+");
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._\\-]{8,512}");

    public MapProperties {
        imageryProvider = imageryProvider == null || imageryProvider.isBlank()
                ? "auto" : imageryProvider.strip().toLowerCase(Locale.ROOT);
        esriApiKey = esriApiKey == null ? "" : esriApiKey.strip();
        maptilerApiKey = maptilerApiKey == null ? "" : maptilerApiKey.strip();
        satelliteTileUrl = satelliteTileUrl == null ? "" : satelliteTileUrl.strip();
        satelliteAttribution = satelliteAttribution == null ? "" : satelliteAttribution.strip();

        if ("auto".equals(imageryProvider)) {
            imageryProvider = satelliteTileUrl.isEmpty() ? ESRI : CUSTOM;
        }
        switch (imageryProvider) {
            case ESRI -> {
                if (!esriApiKey.isEmpty() && !KEY.matcher(esriApiKey).matches()) {
                    throw new IllegalArgumentException("ESRI_API_KEY contains characters an ArcGIS key never has");
                }
            }
            case MAPTILER -> {
                if (maptilerApiKey.isEmpty()) {
                    throw new IllegalArgumentException("IMAGERY_PROVIDER=maptiler needs MAPTILER_API_KEY "
                            + "(create one at https://cloud.maptiler.com/account/keys/)");
                }
                if (!KEY.matcher(maptilerApiKey).matches()) {
                    throw new IllegalArgumentException("MAPTILER_API_KEY contains characters a MapTiler key never has");
                }
            }
            case CUSTOM -> {
                if (!TILE_URL.matcher(satelliteTileUrl).matches() || !satelliteTileUrl.contains("{z}")
                        || !satelliteTileUrl.contains("{x}") || !satelliteTileUrl.contains("{y}")) {
                    throw new IllegalArgumentException("SATELLITE_TILE_URL must be an https:// address containing "
                            + "{z}, {x} and {y} when IMAGERY_PROVIDER=custom");
                }
                if (satelliteAttribution.isEmpty()) {
                    throw new IllegalArgumentException("SATELLITE_ATTRIBUTION must be set with SATELLITE_TILE_URL: "
                            + "imagery providers require their credit line on the map");
                }
            }
            default -> throw new IllegalArgumentException("IMAGERY_PROVIDER must be esri, maptiler, custom or auto, not \""
                    + imageryProvider + "\"");
        }
        if (satelliteMaxZoom < 1 || satelliteMaxZoom > 23) {
            throw new IllegalArgumentException("SATELLITE_MAX_ZOOM must be 1 to 23");
        }
    }

    /** The key the page needs for the chosen provider's tiles, or null. */
    public String browserKey() {
        return switch (imageryProvider) {
            case ESRI -> esriApiKey.isEmpty() ? null : esriApiKey;
            case MAPTILER -> maptilerApiKey;
            default -> null;
        };
    }
}
