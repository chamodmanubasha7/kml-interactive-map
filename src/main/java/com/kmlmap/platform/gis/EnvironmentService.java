package com.kmlmap.platform.gis;

import com.kmlmap.exception.ApiException;
import com.kmlmap.land.ExternalHttp;
import com.kmlmap.platform.core.GeoJson;
import com.kmlmap.platform.team.Access;
import com.kmlmap.platform.team.AccessService;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.operation.overlayng.OverlayNG;
import org.locationtech.jts.operation.overlayng.OverlayNGRobust;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.Year;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * What published environmental data sets show at a land: protected areas, land cover, modelled river floods, surface
 * water and wetlands. Each part names its source, date and limits; a part that could not be read says so. Nothing is
 * turned into a risk rating, and no answer means "no data", never "no restriction".
 */
@Service
public class EnvironmentService {

    static final String KIND = "ENVIRONMENT";
    private static final Logger log = LoggerFactory.getLogger(EnvironmentService.class);
    private static final Duration PATIENCE = Duration.ofSeconds(25);
    private static final int MAX_ANSWER = 24 * 1024 * 1024;
    /** Protected areas and wetlands are searched up to this distance (metres). */
    private static final double NEARBY = 2000;

    /** The colours the land cover service draws its classes with (its legend, checked December 2026). */
    private static final Map<Integer, String> COVER = Map.of(0x1A5BAB, "Water", 0x358221, "Trees", 0x87D19E, "Flooded vegetation", 0xFFDB5C, "Crops",
            0xED022A, "Built area", 0xEDE9E4, "Bare ground", 0xF2FAFF, "Snow or ice", 0xC8C8C8, "Clouds", 0xEFCFA8, "Rangeland");

    private final LandShapes lands;
    private final AccessService access;
    private final ExternalHttp http;
    private final ExternalStore store;
    private final GisProperties settings;
    private final JsonMapper json;

    public EnvironmentService(LandShapes lands, AccessService access, ExternalHttp http, ExternalStore store, GisProperties settings, JsonMapper json) {
        this.lands = lands;
        this.access = access;
        this.http = http;
        this.store = store;
        this.settings = settings;
        this.json = json;
    }

    /** {@code status}: FOUND, NONE (looked up, nothing there), NOT_COVERED, UNAVAILABLE (try again) or DISABLED. */
    public record Section(String id, String title, String status, String summary, Object data, String source, String sourceUrl, String licence, String dataDate,
                          String limits) {
    }

    public record Environment(List<Section> sections) {
    }

    public ExternalStore.Stored stored(long landId) {
        return store.read(access.require(landId, Access.VIEW), KIND);
    }

    public ExternalStore.Stored load(long landId) {
        AccessService.Land land = access.require(landId, Access.EDIT);
        if (!settings.environmentEnabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ENVIRONMENT_DISABLED", "Environmental lookups are switched off on this server (ENVIRONMENT_ENABLED).");
        }
        Geometry boundary = lands.boundary(landId);
        Envelope box = boundary.getEnvelopeInternal();
        if (box.getWidth() > 1 || box.getHeight() > 1) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "AREA_TOO_LARGE", "This land is too large for these lookups (at most about 100 km across).");
        }
        List<Section> sections = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Section>> running = new ArrayList<>();
            for (Callable<Section> c : List.<Callable<Section>>of(() -> protectedAreas(boundary), () -> landCover(boundary), () -> flood(boundary),
                    () -> surfaceWater(boundary), () -> wetlands(boundary))) {
                running.add(pool.submit(c));
            }
            for (Future<Section> f : running) {
                try {
                    sections.add(f.get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                } catch (java.util.concurrent.ExecutionException e) {
                    throw new IllegalStateException(e.getCause());
                }
            }
        }
        store.write(land, KIND, new Environment(sections));
        return store.read(land, KIND);
    }

    // ---- Protected areas ----------------------------------------------------------------------------

    public record Area(String name, String designation, String iucn, String status, Integer year, String authority, double distance, double coveredArea,
                       double coveredShare, Map<String, Object> geometry) {
    }

    private Section protectedAreas(Geometry boundary) {
        Info info = new Info("protected", "Protected areas", "World Database on Protected Areas (UNEP-WCMC and IUCN)", "https://www.protectedplanet.net/",
                "© UNEP-WCMC and IUCN, protectedplanet.net. Commercial use needs written permission.", "Updated monthly by the provider",
                "Areas reported by governments and other organisations. Boundaries can be out of date or simplified, and local protection rules may not be "
                        + "included. Ask the responsible authority what applies.");
        return look(info, settings.protectedAreasUrl(), () -> {
            JsonNode answer = query(settings.protectedAreasUrl(), LandShapes.expand(boundary.getEnvelopeInternal(), NEARBY),
                    "name,name_eng,desig_eng,iucn_cat,status,status_yr,mang_auth", "&maxAllowableOffset=0.00005");
            Plane plane = Plane.around(boundary);
            Geometry land = valid(plane.flat(boundary));
            List<Area> areas = new ArrayList<>();
            for (JsonNode f : answer.path("features")) {
                Geometry g = GeoJson.read(f.path("geometry"));
                if (g == null) {
                    continue;
                }
                // Only the part around the land is needed: some areas cover whole mountain ranges.
                Geometry near = OverlayNGRobust.overlay(valid(g), GeoJson.FACTORY.toGeometry(LandShapes.expand(boundary.getEnvelopeInternal(), NEARBY * 1.2)), OverlayNG.INTERSECTION);
                if (near.isEmpty()) {
                    continue;
                }
                Geometry flat = valid(plane.flat(near));
                double covered = OverlayNGRobust.overlay(land, flat, OverlayNG.INTERSECTION).getArea();
                JsonNode p = f.path("properties");
                double distance = land.distance(flat);
                if (distance > NEARBY) {
                    continue;
                }
                String english = p.path("name_eng").asString("");
                areas.add(new Area(english.isBlank() ? p.path("name").asString("") : english, p.path("desig_eng").asString(""), known(p, "iucn_cat"), known(p, "status"),
                        p.path("status_yr").asInt(0) == 0 ? null : (Integer) p.path("status_yr").asInt(), known(p, "mang_auth"), distance, covered, covered / land.getArea(),
                        GeoJson.write(near)));
            }
            areas.sort(Comparator.comparingDouble(Area::distance));
            long touching = areas.stream().filter(a -> a.coveredArea() > 0).count();
            return areas.isEmpty() ? info.none("No protected area is recorded within 2 km.")
                    : info.found(touching > 0 ? "The land lies partly or fully in " + touching + (touching == 1 ? " recorded protected area." : " recorded protected areas.")
                    : "The nearest recorded protected area is " + metres(areas.get(0).distance()) + " away.", areas);
        });
    }

    // ---- Land cover -----------------------------------------------------------------------------------

    public record Cover(String name, String colour, double share) {
    }

    public record CoverYear(int year, List<Cover> classes) {
    }

    private Section landCover(Geometry boundary) {
        Info info = new Info("landcover", "Land cover", "Sentinel-2 10 m land cover (Impact Observatory, Microsoft and Esri)", "https://livingatlas.arcgis.com/landcover/",
                "CC BY 4.0", null, "Classified by a computer model from satellite pictures with 10 m cells; one class per cell and year. Single cells can be wrong, and "
                + "small lands consist of only a few cells.");
        return look(info, settings.landCoverUrl(), () -> {
            JsonNode extent = get(settings.landCoverUrl() + "?f=json").path("timeInfo").path("timeExtent");
            int first = extent.isArray() ? Instant.ofEpochMilli(extent.get(0).asLong()).atZone(ZoneOffset.UTC).getYear() : 2017;
            int last = extent.isArray() ? Instant.ofEpochMilli(extent.get(1).asLong()).atZone(ZoneOffset.UTC).getYear() : Year.now(ZoneOffset.UTC).getValue() - 1;
            Geometry world = Raster.world(boundary);
            Envelope box = new Envelope(world.getEnvelopeInternal());
            box.expandBy(1e-9);
            double cell = 10 / (Raster.EQUATOR * Math.cos(Math.toRadians(boundary.getEnvelopeInternal().centre().y)));
            // At least 2 picture cells per 10 m, so that small lands are cut out well; the classes themselves stay 10 m.
            int width = (int) Math.clamp(Math.ceil(box.getWidth() / cell * 2), 4, 1000);
            int height = (int) Math.clamp(Math.ceil(box.getHeight() / cell * 2), 4, 1000);
            boolean[] inside = Raster.inside(world, box, width, height);
            List<CoverYear> years = new ArrayList<>();
            for (int year : first == last ? new int[] {last} : new int[] {first, last}) {
                byte[] png = bytes(settings.landCoverUrl() + "/exportImage?bbox=" + mercator(box) + "&bboxSR=3857&imageSR=3857&size=" + width + "," + height
                        + "&format=png&interpolation=RSP_NearestNeighbor&time=" + Instant.parse(year + "-07-01T00:00:00Z").toEpochMilli() + "&f=image");
                int[] pixels = Raster.pixels(png, width, height);
                Map<Integer, Integer> counts = new LinkedHashMap<>();
                int total = 0;
                for (int i = 0; i < pixels.length; i++) {
                    if (inside[i] && COVER.containsKey(pixels[i] & 0xFFFFFF)) {
                        counts.merge(pixels[i] & 0xFFFFFF, 1, Integer::sum);
                        total++;
                    }
                }
                if (total > 0) {
                    int all = total;
                    years.add(new CoverYear(year, counts.entrySet().stream().map(e -> new Cover(COVER.get(e.getKey()), String.format("#%06X", e.getKey()),
                            e.getValue() / (double) all)).sorted(Comparator.comparingDouble(Cover::share).reversed()).toList()));
                }
            }
            if (years.isEmpty()) {
                return info.none("The data set has no value for this place.");
            }
            CoverYear latest = years.getLast();
            return info.dated(years.size() == 1 ? "" + latest.year() : years.get(0).year() + " and " + latest.year()).found("Mostly " + latest.classes().get(0).name().toLowerCase(Locale.ROOT)
                    + " (" + percent(latest.classes().get(0).share()) + ") in " + latest.year() + ".", years);
        });
    }

    // ---- Floods and water -----------------------------------------------------------------------------

    private Section flood(Geometry boundary) {
        Info info = new Info("flood", "River floods (model)", settings.floodName(), "https://global-flood.emergency.copernicus.eu/", settings.floodAttribution(), "Current version of the model",
                "A global computer model with coarse cells that covers larger rivers only, without local drainage, coasts or flood protection. It is not an official "
                        + "flood zone map and not a rating of this land.");
        return look(info, settings.floodWmsUrl(), () -> {
            double share = shareOfWms(settings.floodWmsUrl(), settings.floodWmsLayer(), boundary);
            return share == 0 ? info.none("The model shows no river flood water at this land for a flood expected about once in 100 years.")
                    : info.found("In the model, a river flood expected about once in 100 years covers " + percent(share) + " of the land.", Map.of("share", share));
        });
    }

    private Section surfaceWater(Geometry boundary) {
        Info info = new Info("water", "Surface water since 1984", "Global Surface Water (Joint Research Centre of the European Commission)", "https://global-surface-water.appspot.com/",
                "Source: EC JRC/Google. Free to use with attribution.", "1984 to 2021", "Seen from Landsat satellites with 30 m cells. Water under trees, narrow streams and short floods are usually missing.");
        return look(info, settings.surfaceWaterTileUrl(), () -> {
            Geometry world = Raster.world(boundary);
            Raster raster = Raster.load(http, settings.surfaceWaterTileUrl(), world.getEnvelopeInternal(), Raster.zoomFor(world.getEnvelopeInternal(), 900, 13));
            boolean[] in = raster.inside(world);
            double share = share(in, i -> raster.argb(i % raster.width, i / raster.width));
            return share == 0 ? info.none("The satellites saw no open water on this land between 1984 and 2021.")
                    : info.found("Open water was seen at least once on " + percent(share) + " of the land between 1984 and 2021.", Map.of("share", share));
        });
    }

    private double shareOfWms(String url, String layer, Geometry boundary) throws IOException {
        Geometry world = Raster.world(boundary);
        Envelope box = new Envelope(world.getEnvelopeInternal());
        box.expandBy(1e-9);
        double ratio = box.getWidth() / box.getHeight();
        int width = ratio >= 1 ? 400 : (int) Math.max(8, 400 * ratio);
        int height = ratio >= 1 ? (int) Math.max(8, 400 / ratio) : 400;
        int[] pixels = Raster.pixels(bytes(url + (url.contains("?") ? "&" : "?") + "SERVICE=WMS&VERSION=1.1.1&REQUEST=GetMap&STYLES=&SRS=EPSG:3857&FORMAT=image/png&TRANSPARENT=TRUE&LAYERS="
                + URLEncoder.encode(layer, StandardCharsets.UTF_8) + "&BBOX=" + mercator(box) + "&WIDTH=" + width + "&HEIGHT=" + height), width, height);
        return share(Raster.inside(world, box, width, height), i -> pixels[i]);
    }

    private static double share(boolean[] in, java.util.function.IntUnaryOperator argb) {
        int all = 0;
        int seen = 0;
        for (int i = 0; i < in.length; i++) {
            if (in[i]) {
                all++;
                if (argb.applyAsInt(i) >>> 24 > 0) {
                    seen++;
                }
            }
        }
        return all == 0 ? 0 : seen / (double) all;
    }

    // ---- Wetlands (United States) ------------------------------------------------------------------------

    public record Wetland(String type, String code, double distance, double coveredArea, double coveredShare, Map<String, Object> geometry) {
    }

    private Section wetlands(Geometry boundary) {
        Info info = new Info("wetlands", "Wetlands", "National Wetlands Inventory (U.S. Fish & Wildlife Service)", "https://www.fws.gov/program/national-wetlands-inventory",
                "Public domain", "Varies by region", "Covers the United States only. Drawn from aerial pictures; it does not decide where legal wetland rules apply.");
        Envelope b = boundary.getEnvelopeInternal();
        double x = b.centre().x;
        double y = b.centre().y;
        boolean us = x > -125 && x < -66.5 && y > 24 && y < 49.5 || x > -170 && x < -129 && y > 51 && y < 72 || x > -161 && x < -154 && y > 18 && y < 23;
        if (!settings.wetlandsUrl().isBlank() && !us) {
            return info.section("NOT_COVERED", "This data set covers the United States only. No free wetland data set for this place is connected.", null);
        }
        return look(info, settings.wetlandsUrl(), () -> {
            JsonNode answer = query(settings.wetlandsUrl(), LandShapes.expand(b, 250), "*", "&maxAllowableOffset=0.00001");
            Plane plane = Plane.around(boundary);
            Geometry land = valid(plane.flat(boundary));
            List<Wetland> list = new ArrayList<>();
            for (JsonNode f : answer.path("features")) {
                Geometry g = GeoJson.read(f.path("geometry"));
                if (g == null) {
                    continue;
                }
                Geometry flat = valid(plane.flat(g));
                double covered = OverlayNGRobust.overlay(land, flat, OverlayNG.INTERSECTION).getArea();
                list.add(new Wetland(property(f, "WETLAND_TYPE"), property(f, "ATTRIBUTE"), land.distance(flat), covered, covered / land.getArea(), GeoJson.write(g)));
            }
            list.sort(Comparator.comparingDouble(Wetland::distance));
            double covered = list.stream().mapToDouble(Wetland::coveredShare).sum();
            return list.isEmpty() ? info.none("No mapped wetland within 250 m.") : info.found(covered > 0 ? "Mapped wetlands cover about " + percent(Math.min(1, covered)) + " of the land."
                    : "The nearest mapped wetland is " + metres(list.get(0).distance()) + " away.", list.subList(0, Math.min(60, list.size())));
        });
    }

    // ---- Helpers -------------------------------------------------------------------------------------------

    private record Info(String id, String title, String source, String url, String licence, String date, String limits) {
        Section section(String status, String summary, Object data) {
            return new Section(id, title, status, summary, data, source, url, licence, date, limits);
        }

        Section found(String summary, Object data) {
            return section("FOUND", summary, data);
        }

        Section none(String summary) {
            return section("NONE", summary, null);
        }

        Info dated(String when) {
            return new Info(id, title, source, url, licence, when, limits);
        }
    }

    private Section look(Info info, String url, Callable<Section> work) {
        if (url == null || url.isBlank()) {
            return info.section("DISABLED", "This source is switched off on this server.", null);
        }
        try {
            return work.call();
        } catch (Exception e) {
            log.warn("The source \"{}\" could not be read: {}", info.source(), e.toString());
            return info.section("UNAVAILABLE", "The provider did not answer. This says nothing about the land; try again later.", null);
        }
    }

    private JsonNode query(String url, Envelope box, String fields, String more) throws IOException {
        return get(url + "?where=1%3D1&geometry=" + String.format(Locale.ROOT, "%.6f,%.6f,%.6f,%.6f", box.getMinX(), box.getMinY(), box.getMaxX(), box.getMaxY())
                + "&geometryType=esriGeometryEnvelope&inSR=4326&outSR=4326&spatialRel=esriSpatialRelIntersects&geometryPrecision=7&outFields="
                + URLEncoder.encode(fields, StandardCharsets.UTF_8) + more + "&f=geojson");
    }

    private JsonNode get(String url) throws IOException {
        JsonNode answer = json.readTree(bytes(url));
        if (answer.has("error")) {
            throw new IOException("The service answered with an error: " + answer.path("error").path("message").asString(""));
        }
        return answer;
    }

    private byte[] bytes(String url) throws IOException {
        ExternalHttp.Answer a = http.get(url, PATIENCE, MAX_ANSWER);
        if (a.status() != 200) {
            throw new IOException("HTTP status " + a.status());
        }
        return a.body();
    }

    /** World positions as Web Mercator metres: west, south, east, north. */
    private static String mercator(Envelope world) {
        return String.format(Locale.ROOT, "%.4f,%.4f,%.4f,%.4f", (world.getMinX() - 0.5) * Raster.EQUATOR, (0.5 - world.getMaxY()) * Raster.EQUATOR,
                (world.getMaxX() - 0.5) * Raster.EQUATOR, (0.5 - world.getMinY()) * Raster.EQUATOR);
    }

    private static Geometry valid(Geometry g) {
        return g.isValid() ? g : g.buffer(0);
    }

    private static String known(JsonNode p, String field) {
        String v = p.path(field).asString("");
        return v.isBlank() || v.equals("Not Reported") || v.equals("Not Applicable") || v.equals("Not Assigned") ? null : v;
    }

    /** ArcGIS puts the table name before the field name in joined tables. */
    private static String property(JsonNode feature, String name) {
        for (Map.Entry<String, JsonNode> e : feature.path("properties").properties()) {
            if (e.getKey().equals(name) || e.getKey().endsWith("." + name)) {
                return e.getValue().asString("");
            }
        }
        return null;
    }

    static String percent(double share) {
        return share > 0 && share < 0.01 ? "less than 1 %" : Math.round(share * 100) + " %";
    }

    static String metres(double m) {
        return m >= 1000 ? String.format(Locale.ROOT, "%.1f km", m / 1000) : Math.round(m) + " m";
    }
}
