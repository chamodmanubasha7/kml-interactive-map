package com.kmlmap.platform.gis;

import com.kmlmap.dto.SurroundingsResponse;
import com.kmlmap.dto.SurroundingsResponse.NearbyFeature;
import com.kmlmap.land.SurroundingsService;
import com.kmlmap.platform.core.GeoJson;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.operation.overlayng.OverlayNG;
import org.locationtech.jts.operation.overlayng.OverlayNGRobust;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Where mapped roads meet a land. Based only on the OpenStreetMap features stored for the land. OpenStreetMap draws
 * a road as its centre line, so "the road runs along the land" means: the boundary lies within the usual half width
 * of such a road plus a few metres for inaccurate mapping. None of this says anything about a right of way.
 */
@Service
public class RoadAccessService {

    private static final Set<String> MAJOR = Set.of("motorway", "trunk", "primary", "secondary", "tertiary");
    private static final Set<String> FOOT = Set.of("footway", "path", "steps", "cycleway", "pedestrian", "bridleway", "corridor");
    /** Metres from the centre line within which a boundary counts as lying at the road. */
    private static final Map<String, Double> REACH = Map.ofEntries(Map.entry("motorway", 24.0), Map.entry("trunk", 18.0), Map.entry("primary", 15.0),
            Map.entry("secondary", 13.0), Map.entry("tertiary", 11.0), Map.entry("unclassified", 9.0), Map.entry("residential", 9.0),
            Map.entry("living_street", 9.0), Map.entry("road", 9.0), Map.entry("service", 7.0), Map.entry("track", 7.0));
    private static final double FOOT_REACH = 5;

    private final LandShapes lands;
    private final SurroundingsService surroundings;
    private final JsonMapper json;

    public RoadAccessService(LandShapes lands, SurroundingsService surroundings, JsonMapper json) {
        this.lands = lands;
        this.surroundings = surroundings;
        this.json = json;
    }

    /** {@code kind}: MAJOR, LOCAL or FOOT; {@code frontage}: metres of the boundary that lie at the road. */
    public record Road(String osmType, long osmId, String name, String highway, String kind, double distance, String direction, double frontage,
                       double reach, boolean crosses, String restriction, String surface, Map<String, Object> frontageLine) {
    }

    /** A place on the boundary next to a road that vehicles can normally use. */
    public record Candidate(double latitude, double longitude, double roadLatitude, double roadLongitude, double distance, String road, String highway,
                            String restriction) {
    }

    public record Nearest(String category, String label, int found, List<Place> places) {
    }

    public record Place(String name, String kind, double distance, String direction, double latitude, double longitude, String osmType, long osmId) {
    }

    public record AccessAnalysis(long landId, int radius, boolean loaded, List<Integer> availableRadii, SurroundingsResponse.Source source, List<Road> roads,
                                 Road nearestRoad, Road nearestMajorRoad, double vehicleFrontage, double frontageShare, List<Candidate> candidates,
                                 List<Nearest> surroundings, List<String> notes) {
    }

    public AccessAnalysis analyse(long landId, int radius) {
        SurroundingsResponse around = surroundings.get(landId, radius);
        if (!around.loaded()) {
            return new AccessAnalysis(landId, radius, false, around.availableRadii(), null, List.of(), null, null, 0, 0, List.of(), List.of(), List.of());
        }
        Geometry boundary = lands.boundary(landId);
        Plane plane = Plane.around(boundary);
        Geometry land = plane.flat(boundary);
        if (!land.isValid()) {
            land = land.buffer(0);
        }
        Geometry edge = land.getBoundary();
        Coordinate middle = land.getCentroid().getCoordinate();
        List<Road> roads = new ArrayList<>();
        List<Candidate> candidates = new ArrayList<>();
        List<Geometry> fronts = new ArrayList<>();
        for (NearbyFeature f : around.features()) {
            String highway = f.tags().get("highway");
            if (!"ROAD".equals(f.category()) || highway == null || f.geometry() == null) {
                continue;
            }
            Geometry geographic = GeoJson.read(json.readTree(f.geometry()));
            if (geographic == null || geographic.isEmpty() || geographic.getDimension() == 0) {
                continue;
            }
            Geometry road = plane.flat(geographic.getDimension() == 2 ? geographic.getBoundary() : geographic);
            String base = highway.replace("_link", "");
            String kind = MAJOR.contains(base) ? "MAJOR" : FOOT.contains(base) ? "FOOT" : "LOCAL";
            double reach = kind.equals("FOOT") ? FOOT_REACH : REACH.getOrDefault(base, 7.0);
            double distance = land.distance(road);
            boolean crosses = land.intersects(road);
            double frontage = 0;
            Map<String, Object> line = null;
            if (edge.distance(road) <= reach) {
                Geometry front = OverlayNGRobust.overlay(edge, road.buffer(reach), OverlayNG.INTERSECTION);
                frontage = front.getLength();
                line = GeoJson.write(plane.geographic(front));
                if (!kind.equals("FOOT")) {
                    fronts.add(front);
                }
                if (!kind.equals("FOOT") && !base.equals("motorway")) {
                    addCandidates(candidates, plane, edge, road, f, highway);
                }
            }
            Coordinate[] nearest = RelationService.nearest(land, road);
            roads.add(new Road(f.osmType(), f.osmId(), f.name(), highway, kind, distance, distance == 0 ? null : RelationService.direction(middle, nearest[1]),
                    frontage, reach, crosses, restriction(f.tags()), f.tags().get("surface"), line));
        }
        roads.sort(Comparator.comparingDouble(Road::distance).thenComparing(Comparator.comparingDouble(Road::frontage).reversed()));
        double vehicle = fronts.isEmpty() ? 0 : OverlayNGRobust.union(GeoJson.FACTORY.buildGeometry(fronts)).getLength();
        candidates.sort(Comparator.comparingDouble(Candidate::distance));
        List<String> notes = new ArrayList<>();
        notes.add("A road next to a land does not mean that there is a right to use it as an access. Rights of way, permits and private roads must be checked with the "
                + "responsible authority.");
        notes.add("Distances are straight lines to the centre line of the road as mapped in OpenStreetMap. Road widths are typical values, not measured ones.");
        if (roads.isEmpty()) {
            notes.add("No road is mapped within " + radius + " m. Small roads and tracks are often missing from OpenStreetMap.");
        }
        return new AccessAnalysis(landId, radius, true, around.availableRadii(), around.source(), roads,
                roads.stream().filter(r -> !r.kind().equals("FOOT")).findFirst().orElse(null),
                roads.stream().filter(r -> r.kind().equals("MAJOR")).findFirst().orElse(null), vehicle, vehicle / edge.getLength(),
                candidates.subList(0, Math.min(12, candidates.size())), nearest(around), notes);
    }

    /** Where the road crosses the boundary, otherwise the place where both are closest. */
    private static void addCandidates(List<Candidate> list, Plane plane, Geometry edge, Geometry road, NearbyFeature f, String highway) {
        List<Coordinate[]> pairs = new ArrayList<>();
        if (edge.intersects(road)) {
            for (Coordinate c : edge.intersection(road).getCoordinates()) {
                if (pairs.size() < 4) {
                    pairs.add(new Coordinate[] {c, c});
                }
            }
        } else {
            pairs.add(RelationService.nearest(edge, road));
        }
        for (Coordinate[] p : pairs) {
            Coordinate at = plane.geographic(p[0]);
            Coordinate onRoad = plane.geographic(p[1]);
            list.add(new Candidate(at.y, at.x, onRoad.y, onRoad.x, p[0].distance(p[1]), f.name(), highway, restriction(f.tags())));
        }
    }

    private static String restriction(Map<String, String> tags) {
        String access = tags.getOrDefault("motor_vehicle", tags.get("access"));
        return access == null || access.equals("yes") || access.equals("permissive") || access.equals("designated") ? null : access;
    }

    private static List<Nearest> nearest(SurroundingsResponse around) {
        Map<String, List<Place>> places = new LinkedHashMap<>();
        for (NearbyFeature f : around.features()) { // already sorted by distance
            List<Place> list = places.computeIfAbsent(f.category(), k -> new ArrayList<>());
            boolean known = f.name() != null && list.stream().anyMatch(p -> f.name().equals(p.name()));
            if (list.size() < 5 && !known) {
                list.add(new Place(f.name(), f.kind(), f.distance(), f.direction(), f.latitude(), f.longitude(), f.osmType(), f.osmId()));
            }
        }
        return around.categories().stream().filter(c -> c.found() > 0 && !c.id().equals("ROAD"))
                .map(c -> new Nearest(c.id(), c.label(), c.found(), places.getOrDefault(c.id(), List.of()))).toList();
    }
}
