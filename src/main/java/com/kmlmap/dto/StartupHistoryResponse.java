package com.kmlmap.dto;

import com.kmlmap.entity.StartupRecord;

import java.time.Instant;
import java.util.List;

/**
 * Body of {@code GET /api/system/startups}.
 *
 * @param total  number of recorded application starts
 * @param recent the 10 most recent starts, newest first
 */
public record StartupHistoryResponse(long total, List<Entry> recent) {

    public record Entry(long id, Instant startedAt, String appVersion, String javaVersion) {

        public static Entry from(StartupRecord r) {
            return new Entry(r.getId(), r.getStartedAt(), r.getAppVersion(), r.getJavaVersion());
        }
    }
}
