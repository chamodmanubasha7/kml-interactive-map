package com.kmlmap.service;

import java.util.List;
import java.util.Map;

/**
 * A placemark with at least one polygon, exactly as the KML file defines it.
 *
 * @param featureIndex       position of the placemark in the file (like {@code kml_features.feature_index})
 * @param altitudeMode       the KML altitudeMode, or null when the file does not give one
 * @param attributes         ExtendedData of the placemark, in file order
 * @param sections           its polygons
 * @param skippedCoordinates unusable coordinates of the polygons that were left out
 */
public record LandShape(int featureIndex, String name, String description, String altitudeMode,
                        Map<String, String> attributes, List<Section> sections, int skippedCoordinates) {

    /** One polygon: the first ring is the outer boundary, the others are holes. */
    public record Section(List<Ring> rings) {
    }

    /**
     * @param points       longitude, latitude and (when given) altitude; the closing repetition of the first
     *                     point is left out
     * @param closedInFile false when the file does not repeat the first point at the end, as KML requires
     */
    public record Ring(List<double[]> points, boolean closedInFile) {
    }

    public int pointCount() {
        return sections.stream().flatMap(s -> s.rings().stream()).mapToInt(r -> r.points().size()).sum();
    }
}
