package com.kmlmap.dto;

import jakarta.validation.constraints.NotNull;

/** Body of PATCH /api/kml-files/{id}: {"visible": true} or {"visible": false}. */
public record VisibilityRequest(@NotNull(message = "\"visible\" must be true or false.") Boolean visible) {
}
