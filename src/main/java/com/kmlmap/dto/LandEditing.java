package com.kmlmap.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;

/** Requests and answers of the land editing API (details, boundary, versions). */
public final class LandEditing {

    private LandEditing() {
    }

    /**
     * PUT /api/lands/{id}.
     *
     * @param baseVersion the version the page started from; a save on top of a newer version is refused (409)
     */
    public record DetailsUpdate(
            @NotNull(message = "baseVersion is required.") @Min(value = 1, message = "baseVersion starts at 1.") Integer baseVersion,
            @NotNull(message = "The land details are required.") @Valid LandDetails details,
            @Size(max = 500, message = "The change description can have at most 500 characters.") String changeDescription) {
    }

    /** PUT /api/lands/{id}/geometry: the boundary, and optionally the details, saved together as one version. */
    public record GeometryUpdate(
            @NotNull(message = "baseVersion is required.") @Min(value = 1, message = "baseVersion starts at 1.") Integer baseVersion,
            @NotNull(message = "The boundary (geometry) is required.") JsonNode geometry,
            @Valid LandDetails details,
            @Size(max = 500, message = "The change description can have at most 500 characters.") String changeDescription) {
    }

    /** POST /api/lands/{id}/validate-geometry. */
    public record ValidateRequest(@NotNull(message = "The boundary (geometry) is required.") JsonNode geometry) {
    }

    /** POST /api/lands/{id}/restore/{version} (the body is optional). */
    public record RestoreRequest(
            @Min(value = 1, message = "baseVersion starts at 1.") Integer baseVersion,
            @Size(max = 500, message = "The change description can have at most 500 characters.") String changeDescription) {
    }

    /** The current boundary of a land. {@code source} is KML_FILE (as uploaded) or EDITED. */
    public record GeometryResponse(long landId, int version, String source, JsonNode geometry, int pointCount,
                                   int sectionCount, int holeCount, int maxPoints) {
    }

    /** What the server calculated for a boundary that was checked but not saved. */
    public record CalculatedPreview(LandResponse.Area netArea, LandResponse.Area outerArea, LandResponse.Area holeArea,
                                    double outerPerimeter, double holePerimeter, double centroidLatitude,
                                    double centroidLongitude, boolean centroidInside, Bounds bounds, double width,
                                    double height, int pointCount, int sectionCount, int holeCount,
                                    List<String> warnings, String method) {
    }

    public record Problem(String severity, String code, String message, Integer polygon, Integer ring, Integer point) {
    }

    /** POST validate-geometry: {@code calculated} is null when the boundary could not be read at all. */
    public record ValidationResponse(boolean valid, List<Problem> problems, CalculatedPreview calculated) {
    }

    /** A version in the history list (without its geometry). */
    public record VersionSummary(int version, String changeType, String changeDescription, Integer restoredFrom,
                                 LandResponse.Area netArea, double perimeter, int pointCount, int sectionCount,
                                 int holeCount, String modifiedBy, Instant modifiedAt, boolean current,
                                 boolean geometryChanged, String landName) {
    }

    /** One version with everything that was saved. */
    public record VersionResponse(VersionSummary summary, LandDetails details, JsonNode geometry,
                                  JsonNode previousGeometry) {
    }

    /** GET history: {@code edited} false (and no versions) while the land is exactly as in the KML file. */
    public record HistoryResponse(long landId, boolean edited, int currentVersion, List<VersionSummary> versions) {
    }
}
