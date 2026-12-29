package com.kmlmap.controller;

import com.kmlmap.auth.CurrentUser;
import com.kmlmap.dto.SearchResultResponse;
import com.kmlmap.dto.StatsResponse;
import com.kmlmap.exception.ApiException;
import com.kmlmap.service.KmlFileService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * <pre>
 * GET /api/features/search?q=text&amp;limit=20   placemarks of the account's files whose name or description contains the text
 * GET /api/stats                              totals over the account's files (also /api/dashboard/statistics)
 * </pre>
 */
@RestController
public class SearchController {

    private static final int MAX_QUERY_LENGTH = 100;

    private final KmlFileService fileService;

    public SearchController(KmlFileService fileService) {
        this.fileService = fileService;
    }

    @GetMapping("/api/features/search")
    public ResponseEntity<List<SearchResultResponse>> search(
            @RequestParam String q,
            @RequestParam(defaultValue = "20") @Min(value = 1, message = "limit must be 1 to 50")
            @Max(value = 50, message = "limit must be 1 to 50") int limit) {
        String text = q.strip();
        if (text.isEmpty() || text.length() > MAX_QUERY_LENGTH) {
            throw ApiException.badRequest("INVALID_PARAMETER",
                    "The search text must have 1 to " + MAX_QUERY_LENGTH + " characters.");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(fileService.search(CurrentUser.id(), text, limit));
    }

    @GetMapping({"/api/stats", "/api/dashboard/statistics"})
    public ResponseEntity<StatsResponse> stats() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(fileService.statistics(CurrentUser.id()));
    }
}
