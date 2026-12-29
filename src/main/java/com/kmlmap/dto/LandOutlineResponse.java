package com.kmlmap.dto;

/**
 * The shape of a land record for small previews and the dashboard map. {@code coordinates} are the current
 * boundary as GeoJSON MultiPolygon coordinates (longitude first); long boundaries are thinned out for display
 * ({@code simplified}), so measurements must never be taken from it. Null when the boundary points are not
 * stored (very large files).
 */
public record LandOutlineResponse(long id, String reference, String fileId, String name, double netArea,
                                  boolean simplified, java.util.List<java.util.List<java.util.List<double[]>>> coordinates) {
}
