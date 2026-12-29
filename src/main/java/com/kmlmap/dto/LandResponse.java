package com.kmlmap.dto;

import com.kmlmap.entity.KmlFile;
import com.kmlmap.entity.LandMeasurement;
import com.kmlmap.entity.LandRecord;
import com.kmlmap.land.AreaUnits;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Everything known about a land polygon, grouped by where it comes from: {@code kml} is copied from the
 * KML file, {@code measurements} is calculated by this application. Information from external datasets is a
 * separate answer (surroundings).
 *
 * @param reference a number given by this application; it is not a survey or registration number
 */
public record LandResponse(long id, String reference, KmlInformation kml, Measurements measurements,
                           List<Part> parts, List<String> warnings, EditInformation edit) {

    /**
     * Editing state. {@code details} are entered by the user (before the first edit: the name and description
     * of the KML file). {@code geometryEdited} true means the boundary and the measurements are those of the
     * edited boundary, not of the KML file. {@code version} 1 is the land as uploaded.
     */
    public record EditInformation(boolean edited, boolean geometryEdited, int version, Instant lastModifiedAt,
                                  String lastModifiedBy, LandDetails details) {
        public static EditInformation unedited(String name, String description) {
            return new EditInformation(false, false, 1, null, null, new LandDetails(name, null, description, null,
                    null, null, null, null, null, null, null, null, false, List.of()));
        }
    }

    public record KmlInformation(String fileId, String fileName, Instant uploadedAt, long fileSizeBytes,
                                 String sha256, String documentName, int fileFeatureCount, int featureIndex,
                                 String name, String propertyName, String description, String geometryType,
                                 int sectionCount, int holeCount, int pointCount, Double altitudeMin,
                                 Double altitudeMax, String altitudeMode, Map<String, String> attributes) {
    }

    /** One area in all units. */
    public record Area(double squareMetres, double squareKilometres, double hectares, double acres,
                       double squareFeet, double perches) {
        public static Area of(double m2) {
            return new Area(m2, AreaUnits.squareKilometres(m2), AreaUnits.hectares(m2), AreaUnits.acres(m2),
                    AreaUnits.squareFeet(m2), AreaUnits.perches(m2));
        }
    }

    public record Measurements(Area netArea, Area outerArea, Area holeArea, double outerPerimeter,
                               double holePerimeter, double totalBoundaryLength, double centroidLatitude,
                               double centroidLongitude, boolean centroidInside, Bounds bounds, double width,
                               double height, String method, Instant calculatedAt) {
    }

    /** An outer boundary (ring 0) or a hole of a polygon section. */
    public record Part(int section, int ring, String type, int pointCount, double area, double perimeter) {
    }

    public static String reference(long id) {
        return String.format("LAND-%06d", id);
    }

    public static LandResponse from(LandRecord l, Map<String, String> attributes, List<Part> parts,
                                    EditInformation edit) {
        KmlFile f = l.getFile();
        LandMeasurement m = l.getMeasurement();
        return new LandResponse(l.getId(), reference(l.getId()),
                new KmlInformation(f.getId(), f.getOriginalFileName(), f.getUploadedAt(), f.getSizeBytes(),
                        f.getSha256(), f.getDocumentName(), f.getFeatureCount(), l.getFeatureIndex(), l.getName(),
                        l.getPropertyName(), l.getDescription(),
                        l.getSectionCount() > 1 ? "MultiGeometry (polygons)" : "Polygon", l.getSectionCount(),
                        l.getHoleCount(), l.getPointCount(), l.getAltitudeMin(), l.getAltitudeMax(),
                        l.getAltitudeMode(), attributes),
                new Measurements(Area.of(m.getNetArea()), Area.of(m.getOuterArea()), Area.of(m.getHoleArea()),
                        m.getOuterPerimeter(), m.getHolePerimeter(), m.getOuterPerimeter() + m.getHolePerimeter(),
                        m.getCentroidLatitude(), m.getCentroidLongitude(), m.isCentroidInside(), m.getBounds(),
                        m.getWidth(), m.getHeight(), m.getMethod(), m.getCalculatedAt()),
                parts, l.getWarnings(), edit);
    }
}
