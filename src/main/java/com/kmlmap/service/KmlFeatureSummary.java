package com.kmlmap.service;

import com.kmlmap.dto.Bounds;
import com.kmlmap.entity.GeometryType;

/**
 * What the server knows about one placemark of a KML file.
 *
 * @param index           position of the placemark in the file (0 = first), in the same order in which
 *                        the browser's toGeoJSON library returns the features
 * @param name            the placemark's name, or null
 * @param description     the description as plain text (HTML removed, shortened), or null
 * @param geometryType    what is drawn on the map
 * @param partCount       number of drawn shapes (a MultiGeometry can have several)
 * @param coordinateCount number of usable coordinates in the drawn shapes
 * @param bounds          the rectangle around the drawn shapes, or null when nothing is drawn
 * @param latitude        a representative point: the point itself, or the centre of the bounds
 * @param longitude       see latitude
 */
public record KmlFeatureSummary(
        int index,
        String name,
        String description,
        GeometryType geometryType,
        int partCount,
        int coordinateCount,
        Bounds bounds,
        Double latitude,
        Double longitude) {
}
