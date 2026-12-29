package com.kmlmap.service;

import com.kmlmap.dto.Bounds;

import java.util.List;

/**
 * The result of reading a KML file: its placemarks, how many of each kind,
 * the area they cover, and warnings about data that could not be used.
 *
 * @param documentName       the name of the KML document, or null
 * @param features           every placemark, in file order
 * @param pointCount         placemarks drawn as points
 * @param lineCount          placemarks drawn as lines
 * @param polygonCount       placemarks drawn as areas
 * @param mixedCount         placemarks drawn as a combination of kinds
 * @param noLocationCount    placemarks without usable coordinates (listed, not drawn)
 * @param invalidCoordinates coordinates that were unreadable or outside the valid range
 * @param skippedShapes      shapes not drawn because too few usable coordinates remained
 * @param skippedRings       polygon rings (holes) not drawn for the same reason
 * @param groundOverlays     ground overlay images (not supported)
 * @param networkLinks       links to other KML files (not followed)
 * @param bounds             the rectangle around everything that is drawn
 * @param warnings           readable descriptions of the problems above
 */
public record KmlSummary(
        String documentName,
        List<KmlFeatureSummary> features,
        int pointCount,
        int lineCount,
        int polygonCount,
        int mixedCount,
        int noLocationCount,
        int invalidCoordinates,
        int skippedShapes,
        int skippedRings,
        int groundOverlays,
        int networkLinks,
        Bounds bounds,
        List<String> warnings) {

    public int featureCount() {
        return features.size();
    }
}
