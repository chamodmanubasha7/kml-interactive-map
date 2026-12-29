package com.kmlmap.controller;

import com.kmlmap.dto.LandResponse;
import com.kmlmap.dto.LandSummaryResponse;
import com.kmlmap.dto.SurroundingsResponse;
import com.kmlmap.land.LandExportService;
import com.kmlmap.land.LandMeasurer;
import com.kmlmap.land.LandReportDesigner;
import com.kmlmap.land.LandReportService;
import com.kmlmap.land.LandService;
import com.kmlmap.land.SurroundingsService;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Land information, measured from the polygons of the uploaded KML files:
 * <pre>
 * GET  /api/lands[?fileId=]                          all land records (or those of one file)
 * GET  /api/lands/{id}                               KML information and measurements
 * GET  /api/lands/{id}/boundary                      every boundary point with distance and bearing to the next
 * GET  /api/lands/{id}/surroundings?radius=250       the stored surrounding features (never asks other servers)
 * POST /api/lands/{id}/surroundings?radius=250       looks them up in OpenStreetMap if needed
 * GET  /api/lands/{id}/boundary.csv                  boundary coordinates as CSV
 * GET  /api/lands/{id}/land.geojson[?radius=]        the land (and stored surroundings) as GeoJSON
 * GET  /api/lands/{id}/report.pdf[?radius=]          the land report
 * POST /api/lands/{id}/report                        the land report with chosen parts, title and notes
 * </pre>
 */
@RestController
@RequestMapping("/api/lands")
public class LandController {

    private final LandService lands;
    private final SurroundingsService surroundings;
    private final LandExportService exports;
    private final LandReportService reports;
    private final LandReportDesigner designer;

    public LandController(LandService lands, SurroundingsService surroundings, LandExportService exports,
                          LandReportService reports, LandReportDesigner designer) {
        this.designer = designer;
        this.lands = lands;
        this.surroundings = surroundings;
        this.exports = exports;
        this.reports = reports;
    }

    @GetMapping
    public ResponseEntity<List<LandSummaryResponse>> list(@RequestParam(required = false) String fileId) {
        return ok(lands.list(fileId));
    }

    @GetMapping("/{id}")
    public ResponseEntity<LandResponse> get(@PathVariable long id) {
        return ok(lands.get(id));
    }

    @GetMapping("/{id}/boundary")
    public ResponseEntity<List<LandMeasurer.RingResult>> boundary(@PathVariable long id) {
        return ok(lands.boundary(id));
    }

    @GetMapping("/{id}/surroundings")
    public ResponseEntity<SurroundingsResponse> surroundings(@PathVariable long id,
                                                             @RequestParam(defaultValue = "250") int radius) {
        return ok(surroundings.get(id, radius));
    }

    @PostMapping("/{id}/surroundings")
    public ResponseEntity<SurroundingsResponse> lookUp(@PathVariable long id,
                                                       @RequestParam(defaultValue = "250") int radius,
                                                       @RequestParam(defaultValue = "false") boolean refresh) {
        return ok(surroundings.lookUp(id, radius, refresh));
    }

    @GetMapping("/{id}/boundary.csv")
    public ResponseEntity<byte[]> csv(@PathVariable long id) {
        return file(exports.csv(id), "text/csv;charset=UTF-8", LandResponse.reference(id) + "-boundary.csv");
    }

    @GetMapping("/{id}/land.geojson")
    public ResponseEntity<byte[]> geoJson(@PathVariable long id, @RequestParam(required = false) Integer radius) {
        return file(exports.geoJson(id, radius), "application/geo+json", LandResponse.reference(id) + ".geojson");
    }

    @GetMapping("/{id}/report.pdf")
    public ResponseEntity<byte[]> report(@PathVariable long id, @RequestParam(required = false) Integer radius) {
        return file(reports.create(id, radius), "application/pdf", LandResponse.reference(id) + "-report.pdf");
    }

    @PostMapping("/{id}/report")
    public ResponseEntity<byte[]> designed(@PathVariable long id, @RequestBody LandReportDesigner.Design design) {
        return file(designer.create(id, design), "application/pdf", LandResponse.reference(id) + "-report.pdf");
    }

    private static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    private static ResponseEntity<byte[]> file(byte[] content, String type, String name) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(type))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(name).build().toString())
                .body(content);
    }
}
