package com.kmlmap.platform.field;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

/** Documents, survey plan overlays and inspections. */
@RestController
@RequestMapping("/api")
public class FieldController {

    private final FieldService field;

    public FieldController(FieldService field) {
        this.field = field;
    }

    public record OverlayRequest(String title, Double opacity, List<Georeference.ControlPoint> controlPoints) {
    }

    public record OpacityRequest(double opacity) {
    }

    @GetMapping("/lands/{id}/documents")
    public List<FieldService.Document> documents(@PathVariable long id) {
        return field.documents(id);
    }

    @PostMapping(path = "/lands/{id}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public FieldService.Document upload(@PathVariable long id, @RequestParam("file") MultipartFile file, @RequestParam String kind,
                                        @RequestParam(required = false) Long inspectionId, @RequestParam(required = false) String clientId) {
        return field.upload(id, file, kind, inspectionId, clientId);
    }

    @GetMapping("/documents/{id}/original")
    public ResponseEntity<Resource> original(@PathVariable long id) {
        FieldService.Content c = field.original(id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(c.mediaType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(c.name(), StandardCharsets.UTF_8).build().toString())
                .body(new FileSystemResource(c.path()));
    }

    /** A picture of a page never changes, so this browser may keep it for a while. */
    @GetMapping("/documents/{id}/pages/{page}")
    public ResponseEntity<Resource> page(@PathVariable long id, @PathVariable int page, @RequestParam(defaultValue = "false") boolean small) {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate()).contentType(MediaType.IMAGE_JPEG)
                .body(new FileSystemResource(field.picture(id, page, small)));
    }

    @DeleteMapping("/documents/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDocument(@PathVariable long id) {
        field.deleteDocument(id);
    }

    @GetMapping("/lands/{id}/overlays")
    public List<FieldService.Overlay> overlays(@PathVariable long id) {
        return field.overlays(id);
    }

    @PostMapping("/documents/{id}/pages/{page}/fit")
    public Georeference.Fit fit(@PathVariable long id, @PathVariable int page, @RequestBody OverlayRequest r) {
        return field.tryFit(id, page, r.controlPoints());
    }

    @PutMapping("/documents/{id}/pages/{page}/overlay")
    public FieldService.Overlay save(@PathVariable long id, @PathVariable int page, @RequestBody OverlayRequest r) {
        return field.saveOverlay(id, page, r.title(), r.opacity(), r.controlPoints());
    }

    @PatchMapping("/overlays/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void opacity(@PathVariable long id, @RequestBody OpacityRequest r) {
        field.setOpacity(id, r.opacity());
    }

    @DeleteMapping("/overlays/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteOverlay(@PathVariable long id) {
        field.deleteOverlay(id);
    }

    @GetMapping("/lands/{id}/inspections")
    public List<FieldService.Inspection> inspections(@PathVariable long id) {
        return field.inspections(id);
    }

    @PostMapping("/lands/{id}/inspections")
    @ResponseStatus(HttpStatus.CREATED)
    public FieldService.Inspection record(@PathVariable long id, @RequestBody FieldService.InspectionRequest r) {
        return field.record(id, r);
    }

    @DeleteMapping("/lands/{id}/inspections/{inspectionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteInspection(@PathVariable long id, @PathVariable long inspectionId) {
        field.deleteInspection(id, inspectionId);
    }
}
