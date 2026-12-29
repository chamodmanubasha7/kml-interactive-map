package com.kmlmap.dto;

import com.kmlmap.entity.KmlFile;

import java.time.Instant;
import java.util.List;

/**
 * An uploaded KML file as the API returns it.
 *
 * @param id               identifier used in the API addresses of this file
 * @param originalFileName the file name on the user's computer (shown as text only)
 * @param documentName     the name inside the KML document, or null
 * @param sizeBytes        file size
 * @param sha256           checksum of the file's content
 * @param uploadedAt       when the file was uploaded
 * @param featureCount     number of placemarks
 * @param pointCount       placemarks drawn as points
 * @param lineCount        placemarks drawn as lines
 * @param polygonCount     placemarks drawn as areas
 * @param mixedCount       placemarks drawn as a combination
 * @param noLocationCount  placemarks without usable coordinates
 * @param bounds           the area covered by the file
 * @param warnings         problems found in the data (nothing is skipped without a warning)
 * @param visible          whether the file is shown on the map
 * @param contentAvailable false when the stored file is missing from the upload folder
 * @param editRevision     0 while no land of the file was edited; otherwise it changes with every saved edit,
 *                         and the map then draws the updated file (content?edits=editRevision)
 */
public record KmlFileResponse(
        String id,
        String originalFileName,
        String documentName,
        long sizeBytes,
        String sha256,
        Instant uploadedAt,
        int featureCount,
        int pointCount,
        int lineCount,
        int polygonCount,
        int mixedCount,
        int noLocationCount,
        Bounds bounds,
        List<String> warnings,
        boolean visible,
        boolean contentAvailable,
        long editRevision) {

    public static KmlFileResponse from(KmlFile file, boolean contentAvailable, long editRevision) {
        return new KmlFileResponse(file.getId(), file.getOriginalFileName(), file.getDocumentName(),
                file.getSizeBytes(), file.getSha256(), file.getUploadedAt(), file.getFeatureCount(),
                file.getPointCount(), file.getLineCount(), file.getPolygonCount(), file.getMixedCount(),
                file.getNoLocationCount(), file.getBounds(), file.getWarnings(), file.isVisible(), contentAvailable,
                editRevision);
    }
}
