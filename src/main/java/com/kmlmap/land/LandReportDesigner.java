package com.kmlmap.land;

import com.kmlmap.dto.Bounds;
import com.kmlmap.dto.LandResponse;
import com.kmlmap.dto.SurroundingsResponse;
import com.kmlmap.exception.ApiException;
import com.kmlmap.land.LandMeasurer.RingResult;
import com.kmlmap.platform.core.Text;
import com.kmlmap.platform.field.FieldService;
import com.kmlmap.platform.gis.EnvironmentService;
import com.kmlmap.platform.gis.ExternalStore;
import com.kmlmap.platform.gis.RelationService;
import com.kmlmap.platform.gis.RoadAccessService;
import com.kmlmap.platform.gis.TerrainService;
import com.kmlmap.platform.workspace.PortfolioService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The land report with the parts, title and notes a person chose. Parts whose data was never looked up say so; the
 * report itself asks no outside service except for the map pictures.
 */
@Service
public class LandReportDesigner {

    public enum Section { OVERVIEW, MAP, SATELLITE, MEASUREMENTS, COORDINATES, NEIGHBOURS, ACCESS, SURROUNDINGS, TERRAIN, ENVIRONMENT, PLANS, INSPECTIONS, HISTORY, SOURCE, METHOD }

    /** {@code radius}: metres for neighbours, roads and surroundings (one of the looked-up distances). */
    public record Design(String title, String preparedBy, String notes, List<String> sections, Integer radius) {
    }

    private static final Logger log = LoggerFactory.getLogger(LandReportDesigner.class);
    private static final Color CONTOUR = new Color(0x8A5A2B);
    private static final Color NEIGHBOUR = new Color(0x2563EB);

    private final LandService lands;
    private final SurroundingsService surroundings;
    private final StaticMap map;
    private final RelationService relations;
    private final RoadAccessService roads;
    private final TerrainService terrain;
    private final EnvironmentService environment;
    private final FieldService field;
    private final PortfolioService portfolio;
    private final StaticMap.Background satellite;

    public LandReportDesigner(LandService lands, SurroundingsService surroundings, StaticMap map, RelationService relations, RoadAccessService roads, TerrainService terrain,
                              EnvironmentService environment, FieldService field, PortfolioService portfolio, @Value("${app.land.report-satellite-url:}") String satelliteUrl,
                              @Value("${app.land.report-satellite-attribution:}") String satelliteAttribution) {
        this.lands = lands;
        this.surroundings = surroundings;
        this.map = map;
        this.relations = relations;
        this.roads = roads;
        this.terrain = terrain;
        this.environment = environment;
        this.field = field;
        this.portfolio = portfolio;
        this.satellite = new StaticMap.Background(satelliteUrl, satelliteAttribution, 19);
    }

    public byte[] create(long id, Design design) {
        Set<Section> parts = EnumSet.noneOf(Section.class);
        if (design.sections() != null) {
            design.sections().forEach(s -> parts.add(Text.choice(Section.class, s, "sections")));
        }
        if (parts.isEmpty()) {
            throw ApiException.badRequest("NO_SECTIONS", "Choose at least one part for the report.");
        }
        LandResponse land = lands.get(id);
        List<RingResult> rings = lands.boundary(id);
        String title = Text.optional(design.title(), "title", 150);
        try (PdfPages pdf = new PdfPages(title == null ? "Land report " + land.reference() : title)) {
            return write(pdf, land, rings, parts, title, Text.optional(design.preparedBy(), "prepared by", 120), Text.optional(design.notes(), "notes", 4000), design.radius());
        } catch (IOException e) {
            log.error("The report of land {} could not be written.", id, e);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "REPORT_FAILED", "The report could not be created. The details are in the server log.");
        }
    }

    private byte[] write(PdfPages pdf, LandResponse land, List<RingResult> rings, Set<Section> parts, String title, String preparedBy, String notes, Integer radius) throws IOException {
        long id = land.id();
        LandResponse.Measurements m = land.measurements();
        String name = land.edit().details().name() != null ? land.edit().details().name() : land.kml().name();
        pdf.title(title != null ? title : "Land report: " + (name == null ? land.reference() : name),
                land.reference() + (name == null || title == null ? "" : ", " + name) + "  ·  " + (preparedBy == null ? "" : "prepared by " + preparedBy + "  ·  ") + "created "
                        + LandReportService.DATE.format(Instant.now()));
        pdf.notice("For information only. " + LandReportService.NOTICE);
        if (notes != null) {
            pdf.heading("Notes");
            pdf.paragraph(notes);
        }
        if (parts.contains(Section.OVERVIEW)) {
            overview(pdf, land, name, m);
        }
        ExternalStore.Stored ground = parts.contains(Section.TERRAIN) || parts.contains(Section.MAP) ? terrain.stored(id) : null;
        RelationService.Neighbours neighbours = parts.contains(Section.NEIGHBOURS) ? relations.neighbours(id, radius == null ? 100 : radius, 0.5) : null;
        if (parts.contains(Section.MAP)) {
            pdf.heading("Boundary map");
            List<StaticMap.Line> lines = neighbours == null ? List.of() : neighbourLines(neighbours);
            StaticMap.Picture p = draw(rings, m, map.standard(), lines);
            pdf.picture(p.image());
            legend(pdf, p.background() ? "Background: © OpenStreetMap contributors (openstreetmap.org/copyright)." : "The background map could not be loaded, so only the land is drawn.",
                    lines.isEmpty() ? "" : " Blue: neighbouring lands in this application.");
        }
        if (parts.contains(Section.SATELLITE)) {
            pdf.heading("Satellite picture");
            StaticMap.Picture p = draw(rings, m, satellite, List.of());
            if (p.background()) {
                pdf.picture(p.image());
                legend(pdf, satellite.attribution() + ". The picture was taken some time ago; the provider combines pictures of different dates.", "");
            } else {
                pdf.paragraph("The satellite picture could not be loaded when this report was made.");
            }
        }
        if (parts.contains(Section.MEASUREMENTS)) {
            measurements(pdf, land, m);
        }
        if (neighbours != null) {
            neighbours(pdf, neighbours);
        }
        SurroundingsResponse around = null;
        if (parts.contains(Section.ACCESS) || parts.contains(Section.SURROUNDINGS)) {
            around = radius != null && SurroundingsService.RADII.contains(radius) ? surroundings.get(id, radius) : null;
            if (around == null || !around.loaded()) {
                around = surroundings.largestStored(id);
            }
        }
        if (parts.contains(Section.ACCESS)) {
            access(pdf, around == null ? null : roads.analyse(id, around.radius()));
        }
        if (parts.contains(Section.SURROUNDINGS)) {
            LandReportService.surroundings(pdf, around);
        }
        if (parts.contains(Section.TERRAIN)) {
            terrain(pdf, land, rings, m, ground);
        }
        if (parts.contains(Section.ENVIRONMENT)) {
            environment(pdf, environment.stored(id));
        }
        if (parts.contains(Section.PLANS)) {
            plans(pdf, id);
        }
        if (parts.contains(Section.INSPECTIONS)) {
            inspections(pdf, id);
        }
        if (parts.contains(Section.HISTORY)) {
            history(pdf, id);
        }
        if (parts.contains(Section.COORDINATES)) {
            LandReportService.coordinates(pdf, rings, land.kml().pointCount(), land.edit().geometryEdited());
        }
        if (parts.contains(Section.SOURCE)) {
            source(pdf, land);
        }
        if (parts.contains(Section.METHOD)) {
            method(pdf, land, m, parts);
        }
        return pdf.finish("KML Interactive Map  ·  " + land.reference() + "  ·  not an official survey document");
    }

    private StaticMap.Picture draw(List<RingResult> rings, LandResponse.Measurements m, StaticMap.Background background, List<StaticMap.Line> lines) {
        return map.draw(rings, m.bounds(), m.centroidLatitude(), m.centroidLongitude(), PdfPages.pictureFont(), background, lines, true);
    }

    private static void legend(PdfPages pdf, String source, String more) throws IOException {
        pdf.paragraph("Legend: orange line and numbers, boundary with its points; blue cross, calculated centre." + more + " North is up; the scale bar holds for the middle of the picture. " + source,
                8, PdfPages.MUTED);
    }

    private static List<StaticMap.Line> neighbourLines(RelationService.Neighbours n) {
        List<StaticMap.Line> lines = new ArrayList<>();
        for (RelationService.Relation r : n.neighbours().subList(0, Math.min(40, n.neighbours().size()))) {
            addLines(lines, r.boundary().get("coordinates"), r.boundary().get("type").equals("Polygon") ? 1 : 2, NEIGHBOUR, 1.6f, r.label());
        }
        return lines;
    }

    @SuppressWarnings("unchecked")
    private static void addLines(List<StaticMap.Line> lines, Object coordinates, int depth, Color color, float width, String label) {
        for (Object part : (List<Object>) coordinates) {
            if (depth > 1) {
                addLines(lines, part, depth - 1, color, width, label);
            } else {
                lines.add(new StaticMap.Line(((List<List<Double>>) part).stream().map(p -> new double[] {p.get(0), p.get(1)}).toList(), color, width, label));
                label = null;
            }
        }
    }

    // ---- Parts -----------------------------------------------------------------------------------------

    private static void overview(PdfPages pdf, LandResponse land, String name, LandResponse.Measurements m) throws IOException {
        pdf.heading("Land overview");
        List<String[]> rows = new ArrayList<>();
        LandReportService.row(rows, "Land name", LandReportService.orMissing(name));
        LandReportService.row(rows, "Description", LandReportService.orMissing(land.edit().details().description() != null ? land.edit().details().description() : land.kml().description()));
        LandReportService.row(rows, "Reference", land.reference() + " (number of this application, not a survey number)");
        LandReportService.row(rows, "Total area (calculated)", number(m.netArea().hectares(), 4) + " ha = " + number(m.netArea().acres(), 4) + " acres = " + number(m.netArea().perches(), 2) + " perches");
        LandReportService.row(rows, "Perimeter (calculated)", LandReportService.metres(m.outerPerimeter()));
        LandReportService.row(rows, "Boundary points", String.valueOf(land.kml().pointCount()));
        LandReportService.row(rows, "Centre (calculated)", LandReportService.coordinate(m.centroidLatitude(), m.centroidLongitude()));
        pdf.facts(rows);
        for (String warning : land.warnings()) {
            pdf.notice("Please check: " + warning);
        }
        LandReportService.editedDetails(pdf, land);
    }

    private static void measurements(PdfPages pdf, LandResponse land, LandResponse.Measurements m) throws IOException {
        pdf.need(190);
        pdf.heading("Measurements (calculated)");
        List<String[]> areas = new ArrayList<>();
        LandReportService.area(areas, "Square metres (m²)", m, LandResponse.Area::squareMetres, 2);
        LandReportService.area(areas, "Hectares (ha)", m, LandResponse.Area::hectares, 4);
        LandReportService.area(areas, "Acres", m, LandResponse.Area::acres, 4);
        LandReportService.area(areas, "Square feet (ft²)", m, LandResponse.Area::squareFeet, 1);
        LandReportService.area(areas, "Perches (1/160 acre)", m, LandResponse.Area::perches, 2);
        pdf.table(new String[] {"Unit", "Net land area", "Outer boundary area", "Inner boundaries (holes)"}, areas, new float[] {0.28f, 0.24f, 0.24f, 0.24f}, 9,
                new boolean[] {false, true, true, true});
        Bounds b = m.bounds();
        List<String[]> rows = new ArrayList<>();
        LandReportService.row(rows, "Outer boundary length", LandReportService.metres(m.outerPerimeter()));
        LandReportService.row(rows, "Inner boundary length", land.kml().holeCount() == 0 ? "No inner boundaries" : LandReportService.metres(m.holePerimeter()));
        LandReportService.row(rows, "North / south extent", number(b.north(), 7) + " / " + number(b.south(), 7));
        LandReportService.row(rows, "East / west extent", number(b.east(), 7) + " / " + number(b.west(), 7));
        LandReportService.row(rows, "Size of the bounding box", LandReportService.metres(m.width()) + " east-west, " + LandReportService.metres(m.height()) + " north-south");
        pdf.facts(rows);
    }

    private static void neighbours(PdfPages pdf, RelationService.Neighbours n) throws IOException {
        pdf.heading("Neighbouring lands within " + Math.round(n.radius()) + " m");
        pdf.paragraph("Only lands in this application that you can open were compared (" + n.compared() + "). Real neighbouring parcels that were never uploaded are not listed.", 8.5f, PdfPages.MUTED);
        if (n.neighbours().isEmpty()) {
            pdf.paragraph("No other uploaded land lies within this distance.");
            return;
        }
        List<String[]> rows = new ArrayList<>();
        for (RelationService.Relation r : n.neighbours().subList(0, Math.min(60, n.neighbours().size()))) {
            rows.add(new String[] {r.label(), r.duplicate() ? "Same area" : switch (r.relation()) {
                case "OVERLAPS" -> "Overlaps";
                case "ADJACENT" -> "Next to it";
                default -> "Near";
            }, r.distance() < 0.05 ? "0 m" : number(r.distance(), 1) + " m " + r.direction(), r.sharedLength() == 0 ? "–" : LandReportService.metres(r.sharedLength()),
                r.overlapArea() == 0 ? "–" : number(r.overlapArea(), 1) + " m²", r.gapArea() == 0 ? "–" : number(r.gapArea(), 1) + " m²"});
        }
        pdf.table(new String[] {"Land", "Position", "Distance", "Shared boundary", "Overlap", "Gap"}, rows, new float[] {0.3f, 0.13f, 0.14f, 0.16f, 0.14f, 0.13f}, 8,
                new boolean[] {false, false, true, true, true, true});
        pdf.paragraph("Boundaries within " + n.tolerance() + " m of each other count as shared.", 8, PdfPages.MUTED);
    }

    private static void access(PdfPages pdf, RoadAccessService.AccessAnalysis a) throws IOException {
        pdf.heading("Roads next to the land (OpenStreetMap)");
        if (a == null || !a.loaded()) {
            pdf.paragraph("The surroundings of this land have not been looked up, so nothing can be said about roads.");
            return;
        }
        List<String[]> rows = new ArrayList<>();
        LandReportService.row(rows, "Nearest road for vehicles", road(a.nearestRoad()));
        LandReportService.row(rows, "Nearest major road", road(a.nearestMajorRoad()));
        LandReportService.row(rows, "Boundary along roads", a.vehicleFrontage() == 0 ? "None found" : LandReportService.metres(a.vehicleFrontage()) + " (" + Math.round(a.frontageShare() * 100) + " % of the boundary)");
        pdf.facts(rows);
        if (!a.candidates().isEmpty()) {
            pdf.subheading("Places where a road comes closest");
            pdf.table(new String[] {"Road", "Type", "Distance", "Position on the boundary"}, a.candidates().stream().map(c -> new String[] {c.road() == null ? "(no name)" : c.road(),
                c.highway() + (c.restriction() == null ? "" : ", access: " + c.restriction()), number(c.distance(), 1) + " m", LandReportService.coordinate(c.latitude(), c.longitude())}).toList(),
                    new float[] {0.3f, 0.26f, 0.14f, 0.3f}, 8, new boolean[] {false, false, true, true});
        }
        for (String note : a.notes()) {
            pdf.paragraph(note, 8.5f, PdfPages.MUTED);
        }
    }

    private static String road(RoadAccessService.Road r) {
        return r == null ? "None mapped in this area" : (r.name() == null ? "(no name)" : r.name()) + ", " + r.highway() + ", " + (r.distance() == 0 ? "touches or crosses the land"
                : number(r.distance(), 1) + " m " + r.direction());
    }

    private void terrain(PdfPages pdf, LandResponse land, List<RingResult> rings, LandResponse.Measurements m, ExternalStore.Stored stored) throws IOException {
        pdf.heading("Elevation and slope (modelled)");
        if (stored == null || !stored.loaded()) {
            pdf.paragraph("The terrain of this land has not been calculated yet.");
            return;
        }
        JsonNode t = stored.result();
        if (stored.outdated()) {
            pdf.notice("The boundary was changed after these values were calculated.");
        }
        List<StaticMap.Line> contours = new ArrayList<>();
        for (JsonNode c : t.path("contours")) {
            String label = Math.round(c.path("elevation").asDouble()) + " m";
            for (JsonNode line : c.path("geometry").path("coordinates")) {
                List<double[]> points = new ArrayList<>();
                line.forEach(p -> points.add(new double[] {p.get(0).asDouble(), p.get(1).asDouble()}));
                contours.add(new StaticMap.Line(points, CONTOUR, 1.2f, label));
                label = null;
            }
        }
        pdf.picture(draw(rings, m, map.standard(), contours).image());
        pdf.paragraph("Brown: contour lines every " + number(t.path("contourInterval").asDouble(), 0) + " m. Background: © OpenStreetMap contributors.", 8, PdfPages.MUTED);
        List<String[]> rows = new ArrayList<>();
        LandReportService.row(rows, "Lowest / highest", number(t.path("minimum").asDouble(), 1) + " m / " + number(t.path("maximum").asDouble(), 1) + " m above sea level");
        LandReportService.row(rows, "Average height", number(t.path("average").asDouble(), 1) + " m");
        LandReportService.row(rows, "Slope, average / steepest", number(t.path("averageSlope").asDouble(), 1) + "° / " + number(t.path("maximumSlope").asDouble(), 1) + "°");
        LandReportService.row(rows, "Mostly facing", t.path("facing").isNull() ? "Nearly level" : t.path("facing").asString(""));
        pdf.facts(rows);
        try {
            TerrainService.Profile p = terrain.profile(land.id(), null);
            pdf.need(230);
            pdf.subheading("Height along the longest line through the land");
            pdf.picture(profile(p));
            pdf.paragraph("From " + LandReportService.coordinate(p.points().getFirst().latitude(), p.points().getFirst().longitude()) + " to "
                    + LandReportService.coordinate(p.points().getLast().latitude(), p.points().getLast().longitude()) + ", " + LandReportService.metres(p.length())
                    + ". The height axis does not start at zero.", 8, PdfPages.MUTED);
        } catch (ApiException e) {
            pdf.paragraph("The height profile could not be drawn, because the elevation server did not answer.", 8.5f, PdfPages.MUTED);
        }
        for (JsonNode note : t.path("notes")) {
            pdf.paragraph(note.asString(""), 8.5f, PdfPages.MUTED);
        }
    }

    private static BufferedImage profile(TerrainService.Profile p) {
        int w = 780;
        int h = 220;
        BufferedImage image = new BufferedImage(w * 2, h * 2, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.scale(2, 2);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        Font font = PdfPages.pictureFont().deriveFont(10f);
        g.setFont(font);
        double low = Math.floor(p.minimum() - 1);
        double high = Math.ceil(p.maximum() + 1);
        int left = 52;
        int bottom = h - 26;
        int top = 12;
        for (int i = 0; i <= 4; i++) {
            double value = low + (high - low) * i / 4;
            int y = (int) (bottom - (bottom - top) * i / 4.0);
            g.setColor(new Color(0xE2E8F0));
            g.drawLine(left, y, w - 10, y);
            g.setColor(new Color(0x475569));
            String text = number(value, high - low < 8 ? 1 : 0) + " m";
            g.drawString(text, left - 6 - g.getFontMetrics().stringWidth(text), y + 4);
        }
        Path2D line = new Path2D.Double();
        for (int i = 0; i < p.points().size(); i++) {
            double x = left + (w - 10 - left) * p.points().get(i).distance() / p.length();
            double y = bottom - (bottom - top) * (p.points().get(i).elevation() - low) / (high - low);
            if (i == 0) {
                line.moveTo(x, y);
            } else {
                line.lineTo(x, y);
            }
        }
        Path2D area = new Path2D.Double(line);
        area.lineTo(w - 10, bottom);
        area.lineTo(left, bottom);
        area.closePath();
        g.setColor(new Color(0x2F, 0x6B, 0x4A, 40));
        g.fill(area);
        g.setColor(new Color(0x2F6B4A));
        g.setStroke(new BasicStroke(2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(line);
        g.setColor(new Color(0x475569));
        for (int i = 0; i <= 4; i++) {
            String text = number(p.length() * i / 4, 0) + " m";
            int x = left + (w - 10 - left) * i / 4;
            g.drawString(text, i == 0 ? x : i == 4 ? x - g.getFontMetrics().stringWidth(text) : x - g.getFontMetrics().stringWidth(text) / 2, h - 8);
        }
        g.dispose();
        return image;
    }

    private static void environment(PdfPages pdf, ExternalStore.Stored stored) throws IOException {
        pdf.heading("Environmental data sets");
        if (!stored.loaded()) {
            pdf.paragraph("The environmental data sets have not been looked up for this land yet.");
            return;
        }
        if (stored.outdated()) {
            pdf.notice("The boundary was changed after these data sets were looked up.");
        }
        pdf.paragraph("Looked up " + LandReportService.DATE.format(stored.retrievedAt()) + ". These are published data sets, not a decision by an authority and not a risk rating.", 8.5f, PdfPages.MUTED);
        for (JsonNode s : stored.result().path("sections")) {
            pdf.subheading(s.path("title").asString(""));
            pdf.paragraph(s.path("summary").asString(""));
            if ("protected".equals(s.path("id").asString("")) && s.path("data").isArray()) {
                List<String[]> rows = new ArrayList<>();
                for (JsonNode a : s.path("data")) {
                    rows.add(new String[] {a.path("name").asString(""), a.path("designation").asString(""), a.path("coveredShare").asDouble() > 0
                            ? Math.round(a.path("coveredShare").asDouble() * 100) + " % of the land" : Math.round(a.path("distance").asDouble()) + " m away"});
                }
                pdf.table(new String[] {"Area", "Designation", "Position"}, rows, new float[] {0.42f, 0.34f, 0.24f}, 8, new boolean[3]);
            }
            if ("landcover".equals(s.path("id").asString("")) && s.path("data").isArray()) {
                for (JsonNode year : s.path("data")) {
                    StringBuilder line = new StringBuilder(year.path("year").asString("") + ": ");
                    for (JsonNode c : year.path("classes")) {
                        line.append(line.toString().endsWith(": ") ? "" : ", ").append(c.path("name").asString("")).append(' ').append(Math.round(c.path("share").asDouble() * 100)).append(" %");
                    }
                    pdf.paragraph(line.toString());
                }
            }
            String date = s.path("dataDate").asString("");
            pdf.paragraph("Source: " + s.path("source").asString("") + (date.isBlank() ? "" : ", " + date) + ". " + s.path("licence").asString("").replaceFirst("\\.$", "") + ". " + s.path("limits").asString(""), 8, PdfPages.MUTED);
        }
    }

    private void plans(PdfPages pdf, long id) throws IOException {
        pdf.heading("Survey plans and documents");
        List<FieldService.Document> documents = field.documents(id).stream().filter(d -> d.inspectionId() == null).toList();
        if (documents.isEmpty()) {
            pdf.paragraph("No plans or documents were added to this land.");
            return;
        }
        pdf.table(new String[] {"Document", "Kind", "Added by", "Date"}, documents.stream().map(d -> new String[] {d.originalName(), d.kind().name().toLowerCase(Locale.ROOT).replace('_', ' '),
            d.uploadedByName(), LandReportService.DATE.format(d.createdAt())}).toList(), new float[] {0.42f, 0.18f, 0.18f, 0.22f}, 8, new boolean[4]);
        for (FieldService.Overlay o : field.overlays(id)) {
            pdf.paragraph("\"" + o.title() + "\" was placed on the map with " + o.controlPoints().size() + " control points. " + (o.rmsErrorM() == null
                    ? "Its accuracy is not known (more points would be needed)." : "Average error at the points: " + number(o.rmsErrorM(), 1) + " m.") + " This is an estimated alignment, not an official cadastral boundary.");
        }
    }

    private void inspections(PdfPages pdf, long id) throws IOException {
        pdf.heading("Inspections (field observations)");
        List<FieldService.Inspection> list = field.inspections(id);
        if (list.isEmpty()) {
            pdf.paragraph("No inspection was recorded for this land.");
            return;
        }
        pdf.paragraph("Observations by users of this application. Positions come from their devices and are not surveyed.", 8.5f, PdfPages.MUTED);
        List<FieldService.Document> documents = field.documents(id);
        for (FieldService.Inspection i : list.subList(0, Math.min(20, list.size()))) {
            pdf.subheading(LandReportService.DATE.format(i.inspectedAt()) + ": " + i.title());
            pdf.paragraph("By " + i.createdByName() + (i.landCondition() == null ? "" : ". Condition: " + i.landCondition().toLowerCase(Locale.ROOT)) + (i.notes() == null ? "" : ". " + i.notes()));
            List<String[]> rows = new ArrayList<>();
            for (JsonNode o : i.observations()) {
                rows.add(new String[] {o.path("text").asString(""), o.path("latitude").isNumber() ? LandReportService.coordinate(o.path("latitude").asDouble(), o.path("longitude").asDouble()) : "–",
                    o.path("accuracy").isNumber() ? "± " + Math.round(o.path("accuracy").asDouble()) + " m" : "–"});
            }
            if (!rows.isEmpty()) {
                pdf.table(new String[] {"Observation", "Position", "Accuracy"}, rows, new float[] {0.55f, 0.3f, 0.15f}, 8, new boolean[3]);
            }
            BufferedImage photos = photos(documents.stream().filter(d -> d.inspectionId() != null && d.inspectionId() == i.id() && d.kind() == FieldService.Kind.PHOTO).limit(3).toList());
            if (photos != null) {
                pdf.picture(photos);
            }
        }
    }

    /** Up to three photographs side by side. */
    private BufferedImage photos(List<FieldService.Document> list) {
        List<BufferedImage> pictures = new ArrayList<>();
        for (FieldService.Document d : list) {
            try {
                BufferedImage p = ImageIO.read(field.picture(d.id(), 1, true).toFile());
                if (p != null) {
                    pictures.add(p);
                }
            } catch (IOException | ApiException e) {
                log.warn("The photograph {} could not be put into a report: {}", d.id(), e.getMessage());
            }
        }
        if (pictures.isEmpty()) {
            return null;
        }
        int height = 360;
        int gap = 16;
        BufferedImage out = new BufferedImage(1560, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 1560, height);
        int x = 0;
        int cell = (1560 - 2 * gap) / 3;
        for (BufferedImage p : pictures) {
            double scale = Math.min(cell / (double) p.getWidth(), height / (double) p.getHeight());
            g.drawImage(p, x, 0, (int) (p.getWidth() * scale), (int) (p.getHeight() * scale), null);
            x += cell + gap;
        }
        g.dispose();
        return out;
    }

    private void history(PdfPages pdf, long id) throws IOException {
        pdf.heading("History");
        pdf.table(new String[] {"Date", "Event", "Details", "By", "Area"}, portfolio.timeline(id).stream().limit(80).map(e -> new String[] {LandReportService.DATE.format(e.at()), e.title(),
            e.detail() == null ? "" : e.detail(), e.userName() == null ? "" : e.userName(), e.area() == null ? "" : number(e.area() / 10_000, 4) + " ha"}).toList(),
                new float[] {0.2f, 0.24f, 0.29f, 0.14f, 0.13f}, 8, new boolean[] {false, false, false, false, true});
    }

    private static void source(PdfPages pdf, LandResponse land) throws IOException {
        LandResponse.KmlInformation kml = land.kml();
        pdf.heading("Source KML file");
        List<String[]> rows = new ArrayList<>();
        LandReportService.row(rows, "File name", kml.fileName());
        LandReportService.row(rows, "Uploaded", LandReportService.DATE.format(kml.uploadedAt()));
        LandReportService.row(rows, "This land", "placemark " + (kml.featureIndex() + 1) + " of " + kml.fileFeatureCount() + ", " + kml.geometryType());
        LandReportService.row(rows, "Altitude", LandReportService.altitude(kml));
        LandReportService.row(rows, "SHA-256 of the file", kml.sha256());
        pdf.facts(rows);
        if (!kml.attributes().isEmpty()) {
            pdf.subheading("Original attributes (ExtendedData)");
            pdf.facts(kml.attributes().entrySet().stream().map(e -> new String[] {e.getKey(), e.getValue()}).toList());
        }
    }

    private static void method(PdfPages pdf, LandResponse land, LandResponse.Measurements m, Set<Section> parts) throws IOException {
        pdf.heading("Data sources and method");
        pdf.table(new String[] {"Kind of information", "Where it comes from"}, List.of(
                new String[] {"Uploaded by a user", "KML file \"" + land.kml().fileName() + "\": boundary points, names and attributes" + (land.edit().geometryEdited() ? "; the boundary was edited here afterwards" : "")},
                new String[] {"Entered by a user", "Land details, documents, plan positions and inspections"},
                new String[] {"Calculated here", "Areas, lengths, centre, extents, neighbours, slope and contour lines"},
                new String[] {"External data", "Maps, satellite pictures, OpenStreetMap features, heights and environmental data sets, named in each part"},
                new String[] {"Officially verified", "Nothing in this report"}), new float[] {0.28f, 0.72f}, 8.5f, new boolean[2]);
        pdf.paragraph("Method: " + m.method() + ". Calculated " + LandReportService.DATE.format(m.calculatedAt()) + ".");
        if (parts.contains(Section.TERRAIN)) {
            pdf.paragraph("Slope: Horn's method over at least 10 m on open elevation tiles (Terrain Tiles on AWS: SRTM, national surveys and others).");
        }
        pdf.paragraph("Not included, because no source provides it here: ownership, survey and registration numbers, legal boundaries, planning permission and property value. "
                + "Ask the responsible government office for these.");
    }

    private static String number(double v, int digits) {
        return LandReportService.number(v, digits);
    }
}
