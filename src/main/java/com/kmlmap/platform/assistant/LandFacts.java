package com.kmlmap.platform.assistant;

import com.kmlmap.dto.LandDetails;
import com.kmlmap.dto.LandResponse;
import com.kmlmap.dto.SurroundingsResponse;
import com.kmlmap.land.LandService;
import com.kmlmap.land.SurroundingsService;
import com.kmlmap.platform.field.FieldService;
import com.kmlmap.platform.gis.EnvironmentService;
import com.kmlmap.platform.gis.ExternalStore;
import com.kmlmap.platform.gis.RelationService;
import com.kmlmap.platform.gis.RoadAccessService;
import com.kmlmap.platform.gis.TerrainService;
import com.kmlmap.platform.workspace.PortfolioService;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Everything stored about a land as short statements, each with its topic and source. Ownership is never included. */
@Component
class LandFacts {

    /** {@code origin}: UPLOADED, ENTERED, CALCULATED or EXTERNAL. */
    record Fact(String topic, String text, String source, String origin) {
    }

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH).withZone(ZoneOffset.UTC);

    private final LandService lands;
    private final SurroundingsService surroundings;
    private final RoadAccessService roads;
    private final RelationService relations;
    private final TerrainService terrain;
    private final EnvironmentService environment;
    private final FieldService field;
    private final PortfolioService portfolio;

    LandFacts(LandService lands, SurroundingsService surroundings, RoadAccessService roads, RelationService relations, TerrainService terrain, EnvironmentService environment,
              FieldService field, PortfolioService portfolio) {
        this.lands = lands;
        this.surroundings = surroundings;
        this.roads = roads;
        this.relations = relations;
        this.terrain = terrain;
        this.environment = environment;
        this.field = field;
        this.portfolio = portfolio;
    }

    List<Fact> of(long landId) {
        List<Fact> out = new ArrayList<>();
        LandResponse land = lands.get(landId);
        measurements(out, land);
        details(out, land);
        neighbours(out, landId);
        SurroundingsResponse around = surroundings.largestStored(landId);
        roads(out, around == null || !around.loaded() ? null : roads.analyse(landId, around.radius()));
        terrain(out, terrain.stored(landId));
        environment(out, environment.stored(landId));
        field(out, landId);
        history(out, landId);
        return out;
    }

    private static void measurements(List<Fact> out, LandResponse land) {
        LandResponse.Measurements m = land.measurements();
        String source = "Calculated from the " + (land.edit().geometryEdited() ? "edited boundary (version " + land.edit().version() + ")" : "boundary in " + land.kml().fileName());
        out.add(new Fact("area", "The net area is " + n(m.netArea().hectares(), 4) + " ha (" + n(m.netArea().acres(), 4) + " acres, " + n(m.netArea().perches(), 2) + " perches, "
                + n(m.netArea().squareMetres(), 1) + " m², " + n(m.netArea().squareFeet(), 0) + " ft²).", source, "CALCULATED"));
        if (land.kml().holeCount() > 0) {
            out.add(new Fact("area", land.kml().holeCount() + " inner boundary(ies) with " + n(m.holeArea().hectares(), 4) + " ha are already subtracted.", source, "CALCULATED"));
        }
        out.add(new Fact("perimeter", "The outer boundary is " + n(m.outerPerimeter(), 1) + " m long and has " + land.kml().pointCount() + " points in " + land.kml().sectionCount() + " section(s).", source, "CALCULATED"));
        out.add(new Fact("position", "The centre is at " + n(m.centroidLatitude(), 6) + ", " + n(m.centroidLongitude(), 6) + ". The land reaches from " + n(m.bounds().south(), 6) + " to " + n(m.bounds().north(), 6)
                + " north and from " + n(m.bounds().west(), 6) + " to " + n(m.bounds().east(), 6) + " east.", source, "CALCULATED"));
        for (String w : land.warnings()) {
            out.add(new Fact("problems", w, source, "CALCULATED"));
        }
    }

    private static void details(List<Fact> out, LandResponse land) {
        LandDetails d = land.edit().details();
        String entered = land.edit().edited() ? "Entered by users of this application" : "KML file " + land.kml().fileName();
        String origin = land.edit().edited() ? "ENTERED" : "UPLOADED";
        String[][] values = {{"Name", d.name()}, {"Description", d.description()}, {"Category", d.category()}, {"Location", d.location()}, {"Address", d.address()}, {"Status", d.status()},
            {"Land reference", d.referenceNumber()}, {"Notes", d.notes()}, {"Survey plan reference", d.surveyPlanReference()}, {"Survey date", d.surveyDate()}};
        for (String[] v : values) {
            if (v[1] != null && !v[1].isBlank()) {
                out.add(new Fact("details", v[0] + ": " + shorten(v[1]), entered, origin));
            }
        }
        land.kml().attributes().entrySet().stream().limit(30).filter(e -> !e.getKey().toLowerCase(Locale.ROOT).contains("owner"))
                .forEach(e -> out.add(new Fact("details", e.getKey() + ": " + shorten(e.getValue()), "Attribute in " + land.kml().fileName(), "UPLOADED")));
    }

    private void neighbours(List<Fact> out, long landId) {
        RelationService.Neighbours n = relations.neighbours(landId, 100, 0.5);
        String source = "Calculated from the " + n.compared() + " other uploaded land(s) nearby that you can open";
        if (n.neighbours().isEmpty()) {
            out.add(new Fact("neighbours", "No other uploaded land lies within 100 m. Real neighbouring parcels may exist that were never uploaded.", source, "CALCULATED"));
        }
        for (RelationService.Relation r : n.neighbours().subList(0, Math.min(15, n.neighbours().size()))) {
            out.add(new Fact("neighbours", shorten(r.label()) + ": " + switch (r.relation()) {
                case "OVERLAPS" -> r.duplicate() ? "covers the same area" : "overlaps by " + n(r.overlapArea(), 1) + " m²";
                case "ADJACENT" -> r.sharedLength() > 0 ? "shares " + n(r.sharedLength(), 1) + " m of boundary" : "touches the land";
                default -> n(r.distance(), 1) + " m away to the " + r.direction();
            } + ".", source, "CALCULATED"));
        }
    }

    private static void roads(List<Fact> out, RoadAccessService.AccessAnalysis a) {
        if (a == null) {
            out.add(new Fact("roads", "The surroundings of this land have not been looked up yet, so nothing is stored about roads or places nearby.", "This application", "CALCULATED"));
            return;
        }
        String source = "OpenStreetMap, read " + DATE.format(a.source().retrievedAt());
        out.add(new Fact("roads", a.nearestRoad() == null ? "No road for vehicles is mapped within " + a.radius() + " m." : "The nearest mapped road for vehicles is " + road(a.nearestRoad()) + ".", source, "EXTERNAL"));
        if (a.nearestMajorRoad() != null) {
            out.add(new Fact("roads", "The nearest major road is " + road(a.nearestMajorRoad()) + ".", source, "EXTERNAL"));
        }
        if (a.vehicleFrontage() > 0) {
            out.add(new Fact("roads", "About " + n(a.vehicleFrontage(), 0) + " m of the boundary lie along mapped roads.", source, "EXTERNAL"));
        }
        out.add(new Fact("roads", "A road next to the land does not prove a right to use it as an access.", "This application", "CALCULATED"));
        for (RoadAccessService.Nearest c : a.surroundings()) {
            out.add(new Fact(c.category().equals("WATER") || c.category().equals("RIVER") ? "water" : "surroundings", c.label() + ": " + c.found() + " within " + a.radius() + " m"
                    + (c.places().isEmpty() ? "" : ", nearest " + (c.places().get(0).name() == null ? c.places().get(0).kind() : shorten(c.places().get(0).name())) + " at " + n(c.places().get(0).distance(), 0) + " m") + ".", source, "EXTERNAL"));
        }
    }

    private static String road(RoadAccessService.Road r) {
        return (r.name() == null ? "a road without a name" : shorten(r.name())) + " (" + r.highway() + "), " + (r.distance() == 0 ? "which touches or crosses the land" : n(r.distance(), 1) + " m " + r.direction());
    }

    private static void terrain(List<Fact> out, ExternalStore.Stored s) {
        if (!s.loaded()) {
            out.add(new Fact("terrain", "Heights and slope of this land have not been calculated yet.", "This application", "CALCULATED"));
            return;
        }
        JsonNode t = s.result();
        String source = "Open elevation model (Terrain Tiles on AWS), calculated " + DATE.format(s.retrievedAt()) + (s.outdated() ? " for an earlier boundary" : "");
        out.add(new Fact("terrain", "The land lies between " + n(t.path("minimum").asDouble(), 0) + " and " + n(t.path("maximum").asDouble(), 0) + " m above sea level, " + n(t.path("average").asDouble(), 0)
                + " m on average. These are modelled heights with several metres of error.", source, "EXTERNAL"));
        out.add(new Fact("terrain", "The average slope is " + n(t.path("averageSlope").asDouble(), 1) + "° and the steepest place about " + n(t.path("maximumSlope").asDouble(), 1) + "°."
                + (t.path("facing").isNull() ? "" : " It mostly faces " + t.path("facing").asString("") + "."), source, "EXTERNAL"));
    }

    private static void environment(List<Fact> out, ExternalStore.Stored s) {
        if (!s.loaded()) {
            out.add(new Fact("environment", "The environmental data sets have not been looked up for this land yet.", "This application", "CALCULATED"));
            return;
        }
        for (JsonNode x : s.result().path("sections")) {
            out.add(new Fact(List.of("flood", "water").contains(x.path("id").asString("")) ? "water" : "environment", x.path("title").asString("") + ": " + x.path("summary").asString("") + " " + x.path("limits").asString(""),
                    x.path("source").asString("") + ", read " + DATE.format(s.retrievedAt()), "EXTERNAL"));
        }
    }

    private void field(List<Fact> out, long landId) {
        List<FieldService.Inspection> inspections = field.inspections(landId);
        out.add(new Fact("inspections", inspections.isEmpty() ? "No inspection was recorded." : inspections.size() + " inspection(s) were recorded, the last on " + DATE.format(inspections.get(0).inspectedAt()) + ".",
                "Field records in this application", "ENTERED"));
        for (FieldService.Inspection i : inspections.subList(0, Math.min(5, inspections.size()))) {
            StringBuilder s = new StringBuilder(DATE.format(i.inspectedAt()) + ", " + shorten(i.title()) + (i.landCondition() == null ? "" : ", condition " + i.landCondition().toLowerCase(Locale.ROOT)) + ".");
            if (i.notes() != null) {
                s.append(' ').append(shorten(i.notes()));
            }
            i.observations().forEach(o -> s.append(s.length() < 900 ? " Observation: " + shorten(o.path("text").asString("")) : ""));
            out.add(new Fact("inspections", s.toString(), "Field observation by " + i.createdByName() + ", not a survey", "ENTERED"));
        }
        List<FieldService.Document> documents = field.documents(landId).stream().filter(d -> d.inspectionId() == null).toList();
        out.add(new Fact("plans", documents.isEmpty() ? "No survey plan or other document was added." : documents.size() + " document(s): " + String.join(", ", documents.stream().limit(10)
                .map(d -> d.originalName() + " (" + d.kind().name().toLowerCase(Locale.ROOT).replace('_', ' ') + ")").toList()) + ".", "Documents in this application", "ENTERED"));
        for (FieldService.Overlay o : field.overlays(landId)) {
            out.add(new Fact("plans", "\"" + shorten(o.title()) + "\" is placed on the map with an estimated alignment" + (o.rmsErrorM() == null ? "." : " (average error " + n(o.rmsErrorM(), 1) + " m)."), "Placed by " + o.createdByName(), "ENTERED"));
        }
    }

    private void history(List<Fact> out, long landId) {
        List<PortfolioService.Event> events = portfolio.timeline(landId);
        for (PortfolioService.Event e : events.subList(0, Math.min(10, events.size()))) {
            out.add(new Fact("history", DATE.format(e.at()) + ": " + e.title() + (e.detail() == null ? "" : ", " + shorten(e.detail())) + (e.area() == null ? "" : " (" + n(e.area() / 10_000, 4) + " ha)") + ".",
                    "History of this land", "ENTERED"));
        }
    }

    static String day(Instant t) {
        return DATE.format(t);
    }

    private static String shorten(String s) {
        String one = s.replaceAll("\\s+", " ").strip();
        return one.length() > 300 ? one.substring(0, 300) + "…" : one;
    }

    private static String n(double v, int digits) {
        return String.format(Locale.ENGLISH, "%,." + digits + "f", v);
    }
}
