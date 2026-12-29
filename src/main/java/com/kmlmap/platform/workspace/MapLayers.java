package com.kmlmap.platform.workspace;

import com.kmlmap.config.LandProperties;
import com.kmlmap.exception.ApiException;
import com.kmlmap.land.ExternalHttp;
import com.kmlmap.platform.gis.GisProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The extra map layers of the site, from the configured services, and the archive of older satellite pictures. */
@Service
public class MapLayers {

    private static final Logger log = LoggerFactory.getLogger(MapLayers.class);
    private static final Pattern DATE = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})");

    /** {@code kind}: base or overlay; {@code type}: xyz or wms. */
    public record Layer(String id, String kind, String name, String type, String url, String wmsLayers, String attribution, int maxZoom, String description) {
    }

    public record Release(String date, String url) {
    }

    public record Archive(String name, String attribution, String note, List<Release> releases) {
    }

    private final GisProperties settings;
    private final LandProperties land;
    private final ExternalHttp http;
    private final JsonMapper json;
    private Archive archive;
    private Instant loadedAt = Instant.EPOCH;

    public MapLayers(GisProperties settings, LandProperties land, ExternalHttp http, JsonMapper json) {
        this.settings = settings;
        this.land = land;
        this.http = http;
        this.json = json;
    }

    public Map<String, Object> config() {
        List<Layer> layers = new ArrayList<>();
        layers.add(new Layer("terrain", "base", "Terrain", "xyz", "https://{s}.tile.opentopomap.org/{z}/{x}/{y}.png", null,
                "Map data: © OpenStreetMap contributors, SRTM | Map style: © OpenTopoMap (CC-BY-SA)", 17, "Heights, contour lines and paths"));
        layers.add(new Layer("hillshade", "overlay", "Hill shading", "xyz", "https://server.arcgisonline.com/ArcGIS/rest/services/Elevation/World_Hillshade/MapServer/tile/{z}/{y}/{x}", null,
                "Hillshade: Esri, USGS and others", 16, "Relief as light and shadow"));
        layers.add(new Layer("labels", "overlay", "Names and borders", "xyz", "https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Boundaries_and_Places/MapServer/tile/{z}/{y}/{x}", null,
                "Labels: Esri, TomTom, Garmin and others", 19, "Places and borders over satellite pictures"));
        if (!settings.surfaceWaterTileUrl().isBlank()) {
            layers.add(new Layer("water", "overlay", "Surface water 1984 to 2021", "xyz", settings.surfaceWaterTileUrl(), null, "Source: EC JRC/Google", 13,
                    "How often satellites saw open water: pale is rare, dark blue is permanent"));
        }
        if (!settings.floodWmsUrl().isBlank()) {
            layers.add(new Layer("flood", "overlay", "River floods, once in 100 years (model)", "wms", settings.floodWmsUrl(), settings.floodWmsLayer(), settings.floodAttribution(), 18,
                    "A coarse global model of larger rivers. Not an official flood zone map"));
        }
        if (!settings.extraLayerWmsUrl().isBlank()) {
            layers.add(new Layer("extra", "overlay", settings.extraLayerName(), "wms", settings.extraLayerWmsUrl(), settings.extraLayerWmsLayers(), settings.extraLayerAttribution(), 20,
                    "Added by the administrator of this server"));
        }
        return Map.of("layers", layers, "terrain", !settings.elevationTileUrl().isBlank(), "environment", settings.environmentEnabled(), "surroundings", land.surroundingsEnabled(),
                "imageryArchive", !settings.waybackConfigUrl().isBlank());
    }

    /** The published states of Esri's satellite pictures ("Wayback"), newest first. The list is kept for a day. */
    public synchronized Archive imagery() {
        if (settings.waybackConfigUrl().isBlank()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ARCHIVE_DISABLED", "The archive of older satellite pictures is switched off on this server (WAYBACK_CONFIG_URL).");
        }
        if (archive != null && loadedAt.isAfter(Instant.now().minus(Duration.ofDays(1)))) {
            return archive;
        }
        try {
            ExternalHttp.Answer a = http.get(settings.waybackConfigUrl(), Duration.ofSeconds(15), 4 * 1024 * 1024);
            if (a.status() != 200) {
                throw new IOException("HTTP status " + a.status());
            }
            List<Release> releases = new ArrayList<>();
            for (Map.Entry<String, JsonNode> e : json.readTree(a.body()).properties()) {
                Matcher date = DATE.matcher(e.getValue().path("itemTitle").asString(""));
                String url = e.getValue().path("itemURL").asString("");
                if (date.find() && url.startsWith("https://")) {
                    releases.add(new Release(date.group(1), url.replace("{level}", "{z}").replace("{row}", "{y}").replace("{col}", "{x}")));
                }
            }
            releases.sort((x, y) -> y.date().compareTo(x.date()));
            if (releases.isEmpty()) {
                throw new IOException("no releases in the answer");
            }
            archive = new Archive("Esri World Imagery Wayback", "Imagery: Esri, Maxar, Earthstar Geographics, and the GIS User Community",
                    "The date is the day Esri published this state of its world map. The pictures themselves were taken earlier, often by one to three years, and a place can look the same in several states.", releases);
            loadedAt = Instant.now();
            return archive;
        } catch (IOException | RuntimeException e) {
            log.warn("The list of satellite picture archives could not be read: {}", e.toString());
            if (archive != null) {
                return archive;
            }
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ARCHIVE_UNAVAILABLE", "The archive of older satellite pictures cannot be reached at the moment. Please try again later.");
        }
    }
}
