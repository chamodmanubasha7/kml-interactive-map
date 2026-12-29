package com.kmlmap.dto;

import com.kmlmap.entity.GeometryType;
import com.kmlmap.entity.KmlFeature;

/**
 * A placemark found by the search, with the file it belongs to.
 *
 * @param fileId       the file's id
 * @param fileName     the file's name
 * @param fileVisible  whether the file is currently shown on the map
 * @param featureIndex the placemark's position in the file
 * @param name         the placemark's name
 * @param description  plain-text description, or null
 * @param geometryType what is drawn
 * @param latitude     representative point
 * @param longitude    see latitude
 * @param bounds       rectangle around the shapes, or null
 */
public record SearchResultResponse(String fileId, String fileName, boolean fileVisible, int featureIndex,
                                   String name, String description, GeometryType geometryType,
                                   Double latitude, Double longitude, Bounds bounds) {

    public static SearchResultResponse from(KmlFeature f) {
        return new SearchResultResponse(f.getFile().getId(), f.getFile().getOriginalFileName(),
                f.getFile().isVisible(), f.getFeatureIndex(), f.getName(), f.getDescription(),
                f.getGeometryType(), f.getLatitude(), f.getLongitude(), f.getBounds());
    }
}
