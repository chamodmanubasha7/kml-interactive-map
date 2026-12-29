package com.kmlmap.dto;

import java.time.Instant;

/**
 * One stored event of an account: a KML upload, or a saved change of a land record. {@code type} is UPLOAD or the
 * change type of the version (DETAILS, GEOMETRY, DETAILS_AND_GEOMETRY, RESTORE). Land fields are null for uploads.
 */
public record ActivityResponse(String type, Instant at, String fileId, String fileName, Long landId, String landName,
                               Integer version, Integer restoredFrom, String description, Double netArea) {
}
