package com.kmlmap.controller;

import com.kmlmap.dto.ActivityResponse;
import com.kmlmap.dto.LandOutlineResponse;
import com.kmlmap.land.LandOverviewService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Read-only overviews of the signed-in account's data:
 * <pre>
 * GET /api/lands/outlines      the shape of every land record, for previews and the dashboard map
 * GET /api/activity?limit=12   recent uploads and saved land changes, newest first
 * </pre>
 */
@RestController
public class LandOverviewController {

    private final LandOverviewService overview;

    public LandOverviewController(LandOverviewService overview) {
        this.overview = overview;
    }

    @GetMapping("/api/lands/outlines")
    public ResponseEntity<List<LandOutlineResponse>> outlines() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(overview.outlines());
    }

    @GetMapping("/api/activity")
    public ResponseEntity<List<ActivityResponse>> activity(@RequestParam(defaultValue = "12") int limit) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(overview.activity(limit));
    }
}
