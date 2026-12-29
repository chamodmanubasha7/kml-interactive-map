package com.kmlmap.dto;

/** Totals over all uploaded files (GET /api/stats). */
public record StatsResponse(long fileCount, long visibleFileCount, long featureCount, long pointCount,
                            long lineCount, long polygonCount, long mixedCount, long noLocationCount,
                            long totalBytes) {
}
