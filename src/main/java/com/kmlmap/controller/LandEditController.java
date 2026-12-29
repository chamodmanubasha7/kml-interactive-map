package com.kmlmap.controller;

import com.kmlmap.dto.LandEditing;
import com.kmlmap.dto.LandResponse;
import com.kmlmap.land.LandEditService;
import com.kmlmap.service.KmlFileService;
import jakarta.validation.Valid;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/**
 * Editing lands (only the owner of the KML file; other accounts get 404 as if the land did not exist):
 * <pre>
 * PUT  /api/lands/{id}                          the details entered by the user        (new version)
 * GET  /api/lands/{id}/geometry                 the current boundary as GeoJSON
 * PUT  /api/lands/{id}/geometry                 a new boundary (and details)           (new version)
 * POST /api/lands/{id}/validate-geometry        checks and measures a boundary without saving it
 * GET  /api/lands/{id}/history                  all versions, newest first
 * GET  /api/lands/{id}/history/{version}        one version with its details and boundaries
 * POST /api/lands/{id}/restore/{version}        a new version equal to an earlier one  (new version)
 * GET  /api/lands/{id}/download/original        the uploaded KML file, unchanged
 * GET  /api/lands/{id}/download/updated-kml     the KML file with the saved edits written into it
 * GET  /api/lands/{id}/download/geojson         the land with its current boundary as GeoJSON
 * </pre>
 * GET /api/lands and GET /api/lands/{id} are answered by {@link LandController}.
 */
@RestController
@RequestMapping("/api/lands/{id}")
public class LandEditController {

    private static final MediaType KML = MediaType.parseMediaType("application/vnd.google-earth.kml+xml");

    private final LandEditService editing;

    public LandEditController(LandEditService editing) {
        this.editing = editing;
    }

    @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<LandResponse> updateDetails(@PathVariable long id,
                                                      @Valid @RequestBody LandEditing.DetailsUpdate request) {
        return ok(editing.updateDetails(id, request));
    }

    @GetMapping("/geometry")
    public ResponseEntity<LandEditing.GeometryResponse> geometry(@PathVariable long id) {
        return ok(editing.geometry(id));
    }

    @PutMapping(path = "/geometry", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<LandResponse> updateGeometry(@PathVariable long id,
                                                       @Valid @RequestBody LandEditing.GeometryUpdate request) {
        return ok(editing.updateGeometry(id, request));
    }

    @PostMapping(path = "/validate-geometry", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<LandEditing.ValidationResponse> validate(@PathVariable long id,
                                                                   @Valid @RequestBody LandEditing.ValidateRequest request) {
        return ok(editing.validate(id, request.geometry()));
    }

    @GetMapping("/history")
    public ResponseEntity<LandEditing.HistoryResponse> history(@PathVariable long id) {
        return ok(editing.history(id));
    }

    @GetMapping("/history/{version}")
    public ResponseEntity<LandEditing.VersionResponse> version(@PathVariable long id, @PathVariable int version) {
        return ok(editing.version(id, version));
    }

    @PostMapping("/restore/{version}")
    public ResponseEntity<LandResponse> restore(@PathVariable long id, @PathVariable int version,
                                                @Valid @RequestBody(required = false) LandEditing.RestoreRequest request) {
        return ok(editing.restore(id, version, request));
    }

    @GetMapping("/download/original")
    public ResponseEntity<Resource> original(@PathVariable long id) {
        KmlFileService.StoredContent content = editing.original(id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(KML)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(content.fileName(), StandardCharsets.UTF_8).build().toString())
                .body(new FileSystemResource(content.path()));
    }

    @GetMapping("/download/updated-kml")
    public ResponseEntity<byte[]> updatedKml(@PathVariable long id) {
        LandEditService.Download d = editing.updatedKml(id);
        return file(d, KML);
    }

    @GetMapping("/download/geojson")
    public ResponseEntity<byte[]> geoJson(@PathVariable long id) {
        return file(editing.geoJson(id), MediaType.parseMediaType("application/geo+json"));
    }

    private static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    private static ResponseEntity<byte[]> file(LandEditService.Download d, MediaType type) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(d.fileName(), StandardCharsets.UTF_8).build().toString())
                .body(d.content());
    }
}
