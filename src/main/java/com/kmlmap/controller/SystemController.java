package com.kmlmap.controller;

import com.kmlmap.dto.StartupHistoryResponse;
import com.kmlmap.service.StartupRecordService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * System information API.
 *
 * <pre>
 * GET /api/system/startups   recorded application starts (read from MySQL)
 * </pre>
 */
@RestController
@RequestMapping("/api/system")
public class SystemController {

    private final StartupRecordService startupRecords;

    public SystemController(StartupRecordService startupRecords) {
        this.startupRecords = startupRecords;
    }

    @GetMapping("/startups")
    public ResponseEntity<StartupHistoryResponse> startups() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(startupRecords.history());
    }
}
