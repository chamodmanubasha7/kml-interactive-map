package com.kmlmap.platform.exchange;

import com.kmlmap.dto.KmlFileResponse;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** Import of other formats, export of several lands, and saving calculated areas as a new file. */
@RestController
@RequestMapping("/api")
public class ExchangeController {

    private final ImportService imports;
    private final ExportService exports;

    public ExchangeController(ImportService imports, ExportService exports) {
        this.imports = imports;
        this.exports = exports;
    }

    /** {@code trial}: only reads the file and reports what an import would do. */
    @PostMapping(path = "/imports", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ImportService.Result> run(@RequestParam("file") MultipartFile file, @RequestParam(required = false) Integer epsg,
                                                    @RequestParam(defaultValue = "false") boolean closeTracks, @RequestParam(defaultValue = "false") boolean trial) {
        return ResponseEntity.status(trial ? HttpStatus.OK : HttpStatus.CREATED).body(imports.run(file, epsg, closeTracks, trial));
    }

    @GetMapping("/imports")
    public List<ImportService.Source> list() {
        return imports.list();
    }

    @GetMapping("/imports/{fileId}/source")
    public ResponseEntity<Resource> source(@PathVariable String fileId) {
        ImportService.Download d = imports.source(fileId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(d.name(), StandardCharsets.UTF_8).build().toString()).body(new FileSystemResource(d.path()));
    }

    @PostMapping("/geometry/files")
    @ResponseStatus(HttpStatus.CREATED)
    public KmlFileResponse saveAreas(@RequestBody ImportService.NewFile r) {
        return imports.saveAreas(r);
    }

    @PostMapping("/exports")
    public ResponseEntity<byte[]> export(@RequestBody ExportService.Request r) {
        ExportService.Export e = exports.run(r);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(e.mediaType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(e.fileName(), StandardCharsets.UTF_8).build().toString()).body(e.content());
    }

    @GetMapping("/exports")
    public List<ExportService.Entry> exported() {
        return exports.history();
    }
}
