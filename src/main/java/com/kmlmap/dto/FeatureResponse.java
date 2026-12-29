package com.kmlmap.dto;

import com.kmlmap.entity.GeometryType;
import com.kmlmap.entity.KmlFeature;

/**
 * One placemark of a KML file.
 *
 * @param index           position in the file (0 = first); the map uses the same numbering
 * @param name            name, or null
 * @param description     description as plain text (shortened), or null
 * @param geometryType    POINT, LINE, POLYGON, MIXED or NONE (no usable location)
 * @param partCount       number of drawn shapes
 * @param coordinateCount number of usable coordinates
 * @param latitude        representative point (the point itself, or the centre of the bounds)
 * @param longitude       see latitude
 * @param bounds          rectangle around the shapes, or null
 */
public record FeatureResponse(int index, String name, String description, GeometryType geometryType,
                              int partCount, int coordinateCount, Double latitude, Double longitude,
                              Bounds bounds) {

    public static FeatureResponse from(KmlFeature f) {
        return new FeatureResponse(f.getFeatureIndex(), f.getName(), f.getDescription(), f.getGeometryType(),
                f.getPartCount(), f.getCoordinateCount(), f.getLatitude(), f.getLongitude(), f.getBounds());
    }
}
