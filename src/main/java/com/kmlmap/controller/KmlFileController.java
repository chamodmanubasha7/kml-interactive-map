package com.kmlmap.controller;

import com.kmlmap.auth.CurrentUser;
import com.kmlmap.dto.FeaturePageResponse;
import com.kmlmap.dto.KmlFileResponse;
import com.kmlmap.dto.VisibilityRequest;
import com.kmlmap.land.LandEditService;
import com.kmlmap.service.KmlFileService;
import com.kmlmap.service.KmlUploadService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

/**
 * The signed-in account's own KML files (other accounts' files answer 404):
 * <pre>
 * GET    /api/kml-files                  all files (oldest first)
 * POST   /api/kml-files                  upload one file (multipart field "file")
 * GET    /api/kml-files/{id}             one file
 * GET    /api/kml-files/{id}/content     the original KML file (?edits=revision: with the saved land edits)
 * GET    /api/kml-files/{id}/features    its placemarks, page by page
 * PATCH  /api/kml-files/{id}             {"visible": true|false}
 * GET    /api/kml-files/{id}/download    the original KML file as a download
 * DELETE /api/kml-files/{id}             delete the file, its record and its placemarks
 * </pre>
 * The same operations also answer under /api/kml (with POST /api/kml/upload and
 * PATCH /api/kml/{id}/visibility), the names used in the project description.
 */
@RestController
@RequestMapping({"/api/kml-files", "/api/kml"})
public class KmlFileController {

    private static final MediaType KML = MediaType.parseMediaType("application/vnd.google-earth.kml+xml");

    private final KmlUploadService uploadService;
    private final KmlFileService fileService;
    private final LandEditService editing;

    public KmlFileController(KmlUploadService uploadService, KmlFileService fileService, LandEditService editing) {
        this.uploadService = uploadService;
        this.fileService = fileService;
        this.editing = editing;
    }

    @GetMapping
    public ResponseEntity<List<KmlFileResponse>> list() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(fileService.list(CurrentUser.id()));
    }

    @PostMapping(path = {"", "/upload"}, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<KmlFileResponse> upload(@RequestPart("file") MultipartFile file) {
        KmlFileResponse saved = uploadService.upload(file, CurrentUser.id());
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath().path("/api/kml-files/{id}")
                .buildAndExpand(saved.id()).toUri();
        return ResponseEntity.created(location).cacheControl(CacheControl.noStore()).body(saved);
    }

    @GetMapping("/{id}")
    public ResponseEntity<KmlFileResponse> get(@PathVariable String id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(fileService.get(CurrentUser.id(), id));
    }

    /**
     * The original file. Its content never changes (a new upload gets a new id), so the browser may keep it.
     * With {@code edits} (the file's editRevision), the file with the saved land edits written into it: the
     * map draws that one. It may be kept too while the revision is the current one, because every save
     * changes the revision and with it the address.
     */
    @GetMapping("/{id}/content")
    public ResponseEntity<?> content(@PathVariable String id, @RequestParam(required = false) Long edits) {
        if (edits == null || edits <= 0) {
            return original(id, ContentDisposition.inline());
        }
        long current = fileService.get(CurrentUser.id(), id).editRevision();
        if (current == 0) {
            return original(id, ContentDisposition.inline());
        }
        CacheControl cache = current == edits
                ? CacheControl.maxAge(Duration.ofDays(30)).cachePrivate().immutable() : CacheControl.noStore();
        return ResponseEntity.ok().contentType(KML).cacheControl(cache)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename("updated.kml").build().toString())
                .body(editing.updatedFile(id));
    }

    /** The original file, saved by the browser under its original name. */
    @GetMapping("/{id}/download")
    public ResponseEntity<Resource> download(@PathVariable String id) {
        return original(id, ContentDisposition.attachment());
    }

    private ResponseEntity<Resource> original(String id, ContentDisposition.Builder disposition) {
        KmlFileService.StoredContent content = fileService.content(CurrentUser.id(), id);
        return ResponseEntity.ok()
                .contentType(KML)
                .eTag("\"" + content.sha256() + "\"")
                .cacheControl(CacheControl.maxAge(Duration.ofDays(30)).cachePrivate().immutable())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition
                        .filename(content.fileName(), StandardCharsets.UTF_8).build().toString())
                .body(new FileSystemResource(content.path()));
    }

    @GetMapping("/{id}/features")
    public ResponseEntity<FeaturePageResponse> features(
            @PathVariable String id,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = "page must be 0 or more") int page,
            @RequestParam(defaultValue = "100") @Min(value = 1, message = "size must be 1 to 1000")
            @Max(value = 1000, message = "size must be 1 to 1000") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(fileService.features(CurrentUser.id(), id, page, size));
    }

    @PatchMapping(path = {"/{id}", "/{id}/visibility"}, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<KmlFileResponse> update(@PathVariable String id,
                                                  @Valid @RequestBody VisibilityRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(fileService.setVisible(CurrentUser.id(), id, request.visible()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        fileService.delete(CurrentUser.id(), id);
        return ResponseEntity.noContent().build();
    }
}
