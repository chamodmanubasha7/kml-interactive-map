package com.kmlmap.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.Map;

/**
 * Body of every API error, for example:
 * <pre>
 * {"status":413,"error":"FILE_TOO_LARGE","message":"The file is larger than 50 MB.",
 *  "path":"/api/kml-files","timestamp":"2026-12-18T10:00:00Z"}
 * </pre>
 *
 * @param status    HTTP status code
 * @param error     machine-readable error code
 * @param message   explanation for the user (never contains internal details)
 * @param path      request path
 * @param timestamp time of the error (UTC)
 * @param details   optional extra data, e.g. the already uploaded file for a duplicate
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(int status, String error, String message, String path, Instant timestamp,
                       Map<String, Object> details) {
}
