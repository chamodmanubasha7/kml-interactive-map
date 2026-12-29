package com.kmlmap.land;

import com.kmlmap.dto.Bounds;
import com.kmlmap.dto.LandDetails;
import com.kmlmap.dto.LandResponse;
import com.kmlmap.dto.SurroundingsResponse;
import com.kmlmap.exception.ApiException;
import com.kmlmap.land.LandMeasurer.BoundaryPoint;
import com.kmlmap.land.LandMeasurer.RingResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** The land report as a PDF file. Every section says where its information comes from. */
@Service
public class LandReportService {

    static final String NOTICE = "This report describes a polygon in a KML file. It is not an official survey, and the "
            + "polygon is not assumed to be a legally registered boundary. The measurements are calculated from the "
            + "coordinates in the file and are only as accurate as those coordinates.";
    private static final int MAX_POINTS = 600;
    private static final int MAX_NEARBY = 8;
    private static final Logger log = LoggerFactory.getLogger(LandReportService.class);
    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm 'UTC'", Locale.ENGLISH)
            .withZone(ZoneOffset.UTC);

    private final LandService lands;
    private final SurroundingsService surroundings;
    private final StaticMap map;

    public LandReportService(LandService lands, SurroundingsService surroundings, StaticMap map) {
        this.lands = lands;
        this.surroundings = surroundings;
        this.map = map;
    }

    /** {@code radius}: which stored surroundings to include; null = the largest distance that was looked up. */
    public byte[] create(long id, Integer radius) {
        LandResponse land = lands.get(id);
        List<RingResult> rings = lands.boundary(id);
        SurroundingsResponse around = radius == null ? surroundings.largestStored(id) : surroundings.get(id, radius);
        LandResponse.Measurements m = land.measurements();
        StaticMap.Picture picture = map.draw(rings, m.bounds(), m.centroidLatitude(), m.centroidLongitude(),
                PdfPages.pictureFont());
        try (PdfPages pdf = new PdfPages("Land report " + land.reference())) {
            return write(pdf, land, rings, around != null && around.loaded() ? around : null, picture);
        } catch (IOException e) {
            log.error("The report of land {} could not be written.", id, e);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "REPORT_FAILED",
                    "The report could not be created. The details are in the server log.");
        }
    }

    static byte[] write(PdfPages pdf, LandResponse land, List<RingResult> rings, SurroundingsResponse around,
                        StaticMap.Picture picture) throws IOException {
        LandResponse.KmlInformation kml = land.kml();
        LandResponse.Measurements m = land.measurements();
        pdf.title("Land report: " + (kml.name() == null ? land.reference() : kml.name()),
                land.reference() + "  ·  created " + DATE.format(Instant.now()));
        pdf.notice(NOTICE);

        pdf.heading("Land overview");
        List<String[]> rows = new ArrayList<>();
        row(rows, "Land name (KML)", orMissing(kml.name()));
        row(rows, "Property name (KML)", orMissing(kml.propertyName()));
        row(rows, "Description (KML)", orMissing(kml.description()));
        row(rows, "Reference", land.reference() + " (number of this application, not a survey number)");
        row(rows, "Total area (calculated)", number(m.netArea().hectares(), 4) + " ha = "
                + number(m.netArea().acres(), 4) + " acres");
        row(rows, "Perimeter (calculated)", metres(m.outerPerimeter()));
        row(rows, "Boundary points", String.valueOf(kml.pointCount()));
        row(rows, "Centre (calculated)", coordinate(m.centroidLatitude(), m.centroidLongitude()));
        pdf.facts(rows);
        for (String warning : land.warnings()) {
            pdf.notice("Please check: " + warning);
        }
        editedDetails(pdf, land);

        pdf.heading("Boundary map");
        pdf.picture(picture.image());
        pdf.paragraph((picture.background() ? "Background: © OpenStreetMap contributors (openstreetmap.org/copyright). "
                : "The background map could not be loaded, so only the land is drawn. ")
                + "Orange: boundary from the KML file with point numbers. Blue cross: calculated centroid. North is up.",
                8, PdfPages.MUTED);

        pdf.need(190); // the heading and the whole area table stay together
        pdf.heading("Area measurements (calculated)");
        List<String[]> areas = new ArrayList<>();
        area(areas, "Square metres (m²)", m, LandResponse.Area::squareMetres, 2);
        area(areas, "Square kilometres (km²)", m, LandResponse.Area::squareKilometres, 6);
        area(areas, "Hectares (ha)", m, LandResponse.Area::hectares, 4);
        area(areas, "Acres", m, LandResponse.Area::acres, 4);
        area(areas, "Square feet (ft²)", m, LandResponse.Area::squareFeet, 1);
        area(areas, "Perches (1/160 acre)", m, LandResponse.Area::perches, 2);
        pdf.table(new String[] {"Unit", "Net land area", "Outer boundary area", "Inner boundaries (holes)"}, areas,
                new float[] {0.28f, 0.24f, 0.24f, 0.24f}, 9, new boolean[] {false, true, true, true});

        Bounds b = m.bounds();
        pdf.heading("Boundary information (calculated)");
        rows = new ArrayList<>();
        row(rows, "Outer boundary length", metres(m.outerPerimeter()));
        row(rows, "Inner boundary length", kml.holeCount() == 0 ? "No inner boundaries" : metres(m.holePerimeter()));
        row(rows, "Total boundary length", metres(m.totalBoundaryLength()));
        row(rows, "North / south extent", number(b.north(), 7) + " / " + number(b.south(), 7));
        row(rows, "East / west extent", number(b.east(), 7) + " / " + number(b.west(), 7));
        row(rows, "Size of the bounding box", metres(m.width()) + " east-west, " + metres(m.height()) + " north-south");
        row(rows, "Centroid", coordinate(m.centroidLatitude(), m.centroidLongitude())
                + (m.centroidInside() ? "" : " (outside the land, because of its shape)"));
        pdf.facts(rows);
        if (land.parts().size() > 1) {
            pdf.subheading("Parts of the land");
            pdf.table(new String[] {"Section", "Boundary", "Points", "Area (m²)", "Length (m)"},
                    land.parts().stream().limit(MAX_POINTS).map(p -> new String[] {String.valueOf(p.section()),
                            p.ring() == 0 ? "Outer" : "Inner " + p.ring(), String.valueOf(p.pointCount()),
                            number(p.area(), 2), number(p.perimeter(), 2)}).toList(),
                    new float[] {0.15f, 0.25f, 0.15f, 0.25f, 0.2f}, 8.5f, new boolean[] {false, false, true, true, true});
        }

        surroundings(pdf, around);
        coordinates(pdf, rings, kml.pointCount(), land.edit() != null && land.edit().geometryEdited());

        pdf.heading("Source KML file");
        rows = new ArrayList<>();
        row(rows, "File name", kml.fileName());
        row(rows, "Uploaded", DATE.format(kml.uploadedAt()));
        row(rows, "Document name", orMissing(kml.documentName()));
        row(rows, "Placemarks in the file", String.valueOf(kml.fileFeatureCount()));
        row(rows, "This land", "placemark " + (kml.featureIndex() + 1) + ", " + kml.geometryType() + ", "
                + kml.sectionCount() + " section(s), " + kml.holeCount() + " inner boundary(ies)");
        row(rows, "Altitude", altitude(kml));
        row(rows, "SHA-256 of the file", kml.sha256());
        pdf.facts(rows);
        if (!kml.attributes().isEmpty()) {
            pdf.subheading("Original attributes (ExtendedData)");
            pdf.facts(kml.attributes().entrySet().stream().map(e -> new String[] {e.getKey(), e.getValue()}).toList());
        }

        pdf.heading("Calculation method");
        pdf.paragraph("Method: " + m.method() + ". Calculated " + DATE.format(m.calculatedAt()) + ".");
        pdf.paragraph("Each side of the boundary is the shortest line on the WGS 84 ellipsoid between two points of the "
                + "file, and the area is the area enclosed by these lines. Inner boundaries are subtracted. The centroid "
                + "is the centre of gravity of the net area. Conversions: 1 ha = 10,000 m², 1 acre = 4,046.8564224 m², "
                + "1 ft² = 0.09290304 m², 1 perch = 1/160 acre.");

        pdf.heading("Data sources");
        pdf.paragraph("KML file: name, description, attributes and boundary coordinates, copied without changes.");
        pdf.paragraph("Calculated by this application: areas, lengths, bearings, extents and centroid.");
        pdf.paragraph(around == null ? "External data: none looked up for this land."
                : "OpenStreetMap: surrounding features. " + around.source().licence() + ". Read "
                + DATE.format(around.source().retrievedAt()) + (around.source().dataDate() == null ? ""
                : ", data as of " + DATE.format(around.source().dataDate())) + ", server " + around.source().server() + ".");
        pdf.paragraph("Not included, because no source provides it here: ownership, survey and registration numbers, legal "
                + "boundaries, zoning, and property value. Ask the responsible government office for these.");
        return pdf.finish("KML Interactive Map  ·  " + land.reference() + "  ·  not an official survey document");
    }

    static void surroundings(PdfPages pdf, SurroundingsResponse around) throws IOException {
        if (around == null) {
            pdf.heading("Surrounding area (OpenStreetMap)");
            pdf.paragraph("The surroundings of this land have not been looked up. Open \"Surrounding area\" in the "
                    + "application and create the report again to include them.");
            return;
        }
        pdf.heading("Surrounding area within " + around.radius() + " m (OpenStreetMap)");
        pdf.paragraph("These features were mapped by OpenStreetMap volunteers. The map can be incomplete: \"none mapped\" "
                + "does not mean that there is nothing.", 8.5f, PdfPages.MUTED);
        if (around.source().incomplete()) {
            pdf.paragraph("The area has more features than can be read at once, so the counts are too low.");
        }
        if (!around.administrativeAreas().isEmpty()) {
            pdf.paragraph("Mapped administrative areas: " + around.administrativeAreas().stream()
                    .map(SurroundingsResponse.AdministrativeArea::name).collect(Collectors.joining(" › ")));
        }
        List<String[]> rows = new ArrayList<>();
        for (SurroundingsResponse.CategoryCount c : around.categories()) {
            if (c.found() == 0) {
                rows.add(new String[] {c.label(), "none mapped", "", ""});
                continue;
            }
            List<SurroundingsResponse.NearbyFeature> nearest = around.features().stream()
                    .filter(f -> f.category().equals(c.id())).limit(MAX_NEARBY).toList();
            for (int i = 0; i < nearest.size(); i++) {
                SurroundingsResponse.NearbyFeature f = nearest.get(i);
                rows.add(new String[] {i == 0 ? c.label() + " (" + c.found() + ")" : "",
                        f.name() == null ? "(no name)" : f.name(), f.kind(), where(f)});
            }
            if (c.found() > nearest.size()) {
                rows.add(new String[] {"", "… and " + (c.found() - nearest.size()) + " more", "", ""});
            }
        }
        pdf.table(new String[] {"Category (mapped)", "Name", "Type", "Distance from the land"}, rows,
                new float[] {0.27f, 0.28f, 0.23f, 0.22f}, 8, new boolean[4]);
    }

    static String where(SurroundingsResponse.NearbyFeature f) {
        return switch (f.relation()) {
            case "INSIDE" -> "inside the land";
            case "SURROUNDS" -> "contains the land";
            case "CROSSES" -> "touches or crosses it";
            default -> Math.round(f.distance()) + " m " + f.direction();
        };
    }

    /** What the user entered and whether the boundary was edited: kept apart from the KML and calculated values. */
    static void editedDetails(PdfPages pdf, LandResponse land) throws IOException {
        LandResponse.EditInformation edit = land.edit();
        if (edit == null || !edit.edited()) {
            return;
        }
        pdf.heading("Land details entered by the user");
        if (edit.geometryEdited()) {
            pdf.notice("The boundary was edited in this application (version " + edit.version() + "). All calculated "
                    + "values in this report are measured from the edited boundary, which is not an official survey.");
        }
        LandDetails d = edit.details();
        List<String[]> rows = new ArrayList<>();
        row(rows, "Version", edit.version() + (edit.lastModifiedAt() == null ? "" : ", saved " + DATE.format(edit.lastModifiedAt()))
                + (edit.lastModifiedBy() == null ? "" : " by " + edit.lastModifiedBy()));
        String[][] fields = {{"Land name", d.name()}, {"Land reference", d.referenceNumber()},
            {"Description", d.description()}, {"Category", d.category()}, {"Location", d.location()},
            {"Address", d.address()}, {"Status", d.status()}, {"Notes", d.notes()},
            {"Survey plan reference", d.surveyPlanReference()}, {"Survey date", d.surveyDate()},
            {"Land identification", d.identification()}, {"Recorded ownership (as entered)", d.recordedOwnership()}};
        for (String[] f : fields) {
            if (f[1] != null) {
                row(rows, f[0], f[1]);
            }
        }
        if (d.attributes() != null) {
            d.attributes().forEach(a -> row(rows, a.name(), a.value() == null ? "" : a.value()));
        }
        pdf.facts(rows);
    }

    static void coordinates(PdfPages pdf, List<RingResult> rings, int total, boolean edited) throws IOException {
        pdf.heading(edited ? "Boundary coordinates (edited, WGS 84)" : "Boundary coordinates (KML, WGS 84)");
        int left = MAX_POINTS;
        for (RingResult ring : rings) {
            if (left == 0) {
                break;
            }
            if (rings.size() > 1) {
                pdf.subheading("Section " + ring.section() + ", " + (ring.ring() == 0 ? "outer boundary"
                        : "inner boundary " + ring.ring()));
            }
            List<String[]> rows = new ArrayList<>();
            for (BoundaryPoint p : ring.points().subList(0, Math.min(left, ring.points().size()))) {
                rows.add(new String[] {String.valueOf(p.number()), LandExportService.plain(p.latitude()),
                        LandExportService.plain(p.longitude()),
                        p.altitude() == null ? "–" : LandExportService.plain(p.altitude()), number(p.distanceToNext(), 2),
                        p.bearingToNext() == null ? "–" : number(p.bearingToNext(), 1) + "°"});
            }
            left -= rows.size();
            pdf.table(new String[] {"Point", "Latitude", "Longitude", "Altitude (m)", "To next (m)", "Bearing"}, rows,
                    new float[] {0.1f, 0.24f, 0.24f, 0.14f, 0.15f, 0.13f}, 8,
                    new boolean[] {false, true, true, true, true, true});
        }
        if (total > MAX_POINTS) {
            pdf.paragraph("Only the first " + MAX_POINTS + " of " + total + " points are printed. The CSV export of the "
                    + "application has all of them.");
        }
    }

    // ---- Formatting ----------------------------------------------------------------------------

    interface Unit {
        double of(LandResponse.Area area);
    }

    static void area(List<String[]> rows, String label, LandResponse.Measurements m, Unit unit, int digits) {
        rows.add(new String[] {label, number(unit.of(m.netArea()), digits), number(unit.of(m.outerArea()), digits),
                number(unit.of(m.holeArea()), digits)});
    }

    static void row(List<String[]> rows, String label, String value) {
        rows.add(new String[] {label, value});
    }

    static String orMissing(String value) {
        return value == null || value.isBlank() ? "Not in the KML file" : value;
    }

    static String altitude(LandResponse.KmlInformation kml) {
        if (kml.altitudeMin() == null) {
            return "Not in the KML file";
        }
        String range = kml.altitudeMin().equals(kml.altitudeMax()) ? number(kml.altitudeMin(), 1) + " m at every point"
                : number(kml.altitudeMin(), 1) + " to " + number(kml.altitudeMax(), 1) + " m";
        boolean ignored = kml.altitudeMode() == null || "clampToGround".equals(kml.altitudeMode());
        return range + (ignored ? " (the file draws the polygon on the ground, so this may not be a real height)"
                : " (" + kml.altitudeMode() + ")");
    }

    static String coordinate(double latitude, double longitude) {
        return number(latitude, 7) + ", " + number(longitude, 7);
    }

    static String metres(double value) {
        return number(value, 2) + " m";
    }

    static String number(double value, int digits) {
        return String.format(Locale.ENGLISH, "%,." + digits + "f", value);
    }
}
