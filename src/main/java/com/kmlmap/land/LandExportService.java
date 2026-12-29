package com.kmlmap.land;

import com.kmlmap.dto.LandResponse;
import com.kmlmap.dto.SurroundingsResponse;
import com.kmlmap.land.LandMeasurer.BoundaryPoint;
import com.kmlmap.land.LandMeasurer.RingResult;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The land as files for other programs: CSV (boundary points) and GeoJSON (RFC 7946). */
@Service
public class LandExportService {

    private final LandService lands;
    private final SurroundingsService surroundings;
    private final JsonMapper json;

    public LandExportService(LandService lands, SurroundingsService surroundings, JsonMapper json) {
        this.lands = lands;
        this.surroundings = surroundings;
        this.json = json;
    }

    /** One line per boundary point; the coordinates are the numbers of the KML file, not rounded. */
    public byte[] csv(long id) {
        return csv(lands.boundary(id)).getBytes(StandardCharsets.UTF_8);
    }

    static String csv(List<RingResult> rings) {
        StringBuilder out = new StringBuilder("section,ring,ring_type,point,latitude,longitude,altitude_m,"
                + "distance_to_next_m,bearing_to_next_deg\r\n");
        for (RingResult ring : rings) {
            for (BoundaryPoint p : ring.points()) {
                out.append(ring.section()).append(',').append(ring.ring()).append(',')
                        .append(ring.isInner() ? "inner" : "outer").append(',').append(p.number()).append(',')
                        .append(plain(p.latitude())).append(',').append(plain(p.longitude())).append(',')
                        .append(p.altitude() == null ? "" : plain(p.altitude())).append(',')
                        .append(String.format(Locale.ROOT, "%.3f", p.distanceToNext())).append(',')
                        .append(p.bearingToNext() == null ? "" : String.format(Locale.ROOT, "%.2f", p.bearingToNext()))
                        .append("\r\n");
            }
        }
        return out.toString();
    }

    static String plain(double value) {
        return BigDecimal.valueOf(value).toPlainString();
    }

    public byte[] geoJson(long id, Integer radius) {
        LandResponse land = lands.get(id);
        LandResponse.Measurements m = land.measurements();
        Map<String, Object> calculated = new LinkedHashMap<>();
        calculated.put("netArea_m2", m.netArea().squareMetres());
        calculated.put("holeArea_m2", m.holeArea().squareMetres());
        calculated.put("outerPerimeter_m", m.outerPerimeter());
        calculated.put("holePerimeter_m", m.holePerimeter());
        calculated.put("centroid", List.of(m.centroidLongitude(), m.centroidLatitude()));
        calculated.put("method", m.method());
        calculated.put("calculatedAt", m.calculatedAt().toString());
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("source", "KML file: " + land.kml().fileName());
        properties.put("reference", land.reference());
        properties.put("name", land.kml().name());
        properties.put("description", land.kml().description());
        properties.put("kmlAttributes", land.kml().attributes());
        properties.put("calculated", calculated);
        properties.put("notice", "Calculated from the KML polygon. Not an official survey or a registered boundary.");
        List<Object> features = new ArrayList<>();
        features.add(feature(geometry(lands.boundary(id)), properties));

        SurroundingsResponse around = radius == null ? null : surroundings.get(id, radius);
        if (around != null && around.loaded()) {
            for (SurroundingsResponse.NearbyFeature f : around.features()) {
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("source", around.source().licence());
                p.put("retrievedAt", around.source().retrievedAt().toString());
                p.put("osm", f.osmType() + "/" + f.osmId());
                p.put("category", f.category());
                p.put("kind", f.kind());
                p.put("name", f.name());
                p.put("distanceFromLand_m", f.distance());
                p.put("relation", f.relation());
                p.put("tags", f.tags());
                features.add(feature(json.readTree(f.geometry()), p));
            }
        }
        Map<String, Object> collection = new LinkedHashMap<>();
        collection.put("type", "FeatureCollection");
        collection.put("features", features);
        return json.writeValueAsBytes(collection);
    }

    private static Map<String, Object> feature(Object geometry, Map<String, Object> properties) {
        Map<String, Object> feature = new LinkedHashMap<>();
        feature.put("type", "Feature");
        feature.put("geometry", geometry);
        feature.put("properties", properties);
        return feature;
    }

    static Map<String, Object> geometry(List<RingResult> rings) {
        List<List<Object>> polygons = new ArrayList<>();
        for (RingResult ring : rings) {
            if (!ring.isInner()) {
                polygons.add(new ArrayList<>());
            }
            List<List<Double>> line = new ArrayList<>();
            BoundaryPoint origin = ring.points().get(0);
            double twiceArea = 0;
            for (int i = 0; i < ring.points().size(); i++) {
                BoundaryPoint p = ring.points().get(i);
                BoundaryPoint next = ring.points().get((i + 1) % ring.points().size());
                twiceArea += (p.longitude() - origin.longitude()) * (next.latitude() - origin.latitude())
                        - (next.longitude() - origin.longitude()) * (p.latitude() - origin.latitude());
                line.add(p.altitude() == null ? List.of(p.longitude(), p.latitude())
                        : List.of(p.longitude(), p.latitude(), p.altitude()));
            }
            line.add(line.get(0));
            // RFC 7946: outer rings run counterclockwise, holes clockwise.
            if (twiceArea > 0 == ring.isInner()) {
                Collections.reverse(line);
            }
            polygons.get(polygons.size() - 1).add(line);
        }
        Map<String, Object> geometry = new LinkedHashMap<>();
        geometry.put("type", polygons.size() == 1 ? "Polygon" : "MultiPolygon");
        geometry.put("coordinates", polygons.size() == 1 ? polygons.get(0) : polygons);
        return geometry;
    }
}
