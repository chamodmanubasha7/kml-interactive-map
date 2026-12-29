package com.kmlmap.dto;

import com.kmlmap.entity.LandRecord;

/**
 * A land record in the list of all land records. {@code name} is the name the user gave the land, or else the
 * name in the KML file; {@code version} is 1 while the land is as uploaded.
 */
public record LandSummaryResponse(long id, String reference, String fileId, String fileName, int featureIndex,
                                  String name, double netArea, int pointCount, int sectionCount, Bounds bounds,
                                  boolean edited, boolean geometryEdited, int version) {

    public static LandSummaryResponse from(LandRecord l, String editedName, boolean geometryEdited, int version) {
        return new LandSummaryResponse(l.getId(), LandResponse.reference(l.getId()), l.getFile().getId(),
                l.getFile().getOriginalFileName(), l.getFeatureIndex(), editedName != null ? editedName : l.getName(),
                l.getMeasurement().getNetArea(), l.getPointCount(), l.getSectionCount(), l.getMeasurement().getBounds(),
                version > 1, geometryEdited, version);
    }
}
