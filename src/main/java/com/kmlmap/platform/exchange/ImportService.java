package com.kmlmap.platform.exchange;

import com.kmlmap.auth.CurrentUser;
import com.kmlmap.config.KmlProperties;
import com.kmlmap.dto.KmlFileResponse;
import com.kmlmap.exception.ApiException;
import com.kmlmap.land.LandGeometry;
import com.kmlmap.platform.core.Db;
import com.kmlmap.platform.core.GeoJson;
import com.kmlmap.platform.core.Text;
import com.kmlmap.platform.field.DocumentStorage;
import com.kmlmap.service.FileNames;
import com.kmlmap.service.KmlParser;
import com.kmlmap.service.KmlSummary;
import com.kmlmap.service.KmlUploadService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Takes over files of other formats. The file is read here, written as a KML document, and that document goes
 * through the normal upload with all its checks. The uploaded file itself is kept unchanged next to it, together
 * with a report of everything that was converted or left out.
 */
@Service
public class ImportService {

    private static final Logger log = LoggerFactory.getLogger(ImportService.class);

    private final KmlUploadService uploads;
    private final DocumentStorage storage;
    private final Db db;
    private final long maxBytes;
    private final KmlParser parser;
    private final int maxPlacemarks;

    public ImportService(KmlUploadService uploads, DocumentStorage storage, Db db, KmlProperties settings, KmlParser parser) {
        this.uploads = uploads;
        this.parser = parser;
        this.maxPlacemarks = settings.maxPlacemarks();
        this.storage = storage;
        this.db = db;
        this.maxBytes = settings.maxFileSize().toBytes();
    }

    static ApiException refused(String code, String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, code, message);
    }

    public record Report(String format, String coordinateSystem, int features, int areas, int lines, int points, List<String> unsupported, List<String> notes) {
    }

    /** {@code file}: null for a trial run. */
    public record Result(KmlFileResponse file, Report report) {
    }

    public record Source(String fileId, String format, String originalName, long sizeBytes, String sha256, JsonNode report, Instant importedAt) {
    }

    public Result run(MultipartFile file, Integer epsg, boolean closeTracks, boolean trial) {
        String name = FileNames.displayName(file.getOriginalFilename());
        if (file.isEmpty()) {
            throw refused("EMPTY_FILE", "The file \"" + name + "\" is empty.");
        }
        if (file.getSize() > maxBytes) {
            throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE", "\"" + name + "\" is larger than " + FileNames.formatSize(maxBytes) + ".");
        }
        if (epsg != null && (epsg < 1024 || epsg > 32767)) {
            throw refused("CRS_UNKNOWN", "An EPSG number has four or five digits, for example 5235 or 32644.");
        }
        Path temp = null;
        try {
            temp = Files.createTempFile("import-", ".tmp");
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new java.security.DigestInputStream(file.getInputStream(), digest)) {
                Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
            }
            String sha = HexFormat.of().formatHex(digest.digest());
            db.one(String.class, "SELECT f.original_file_name FROM import_sources s JOIN kml_files f ON f.id = s.file_id WHERE f.owner_id = ? AND s.sha256 = ?",
                    CurrentUser.id(), sha).ifPresent(existing -> {
                throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_FILE", "\"" + name + "\" was already imported as \"" + existing + "\".");
            });
            Imported read = read(temp, name, epsg, closeTracks);
            Report report = report(read);
            if (report.features() == 0 && read.kml == null) {
                throw refused("NO_FEATURES", "The file has no features that can be shown on a map." + (report.unsupported().isEmpty() ? "" : " Left out: "
                        + String.join("; ", report.unsupported()) + "."));
            }
            if (trial) {
                return new Result(null, report);
            }
            String base = name.contains(".") ? name.substring(0, name.lastIndexOf('.')) : name;
            byte[] kml = read.kml != null ? read.kml : KmlBuilder.write(base, "Converted from \"" + name + "\" (" + read.format + ") by KML Interactive Map.", read.features);
            KmlFileResponse saved = uploads.upload(new Converted(base + ".kml", kml), CurrentUser.id());
            keepSource(saved.id(), temp, name, report);
            return new Result(saved, report);
        } catch (IOException e) {
            log.error("The import of \"{}\" failed.", name, e);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_ERROR", "The file could not be read or saved on the server.");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException e) {
                    log.warn("A temporary import file could not be deleted: {}", temp.getFileName());
                }
            }
        }
    }

    private void keepSource(String fileId, Path temp, String name, Report report) throws IOException {
        DocumentStorage.Stored stored = storage.storeSource(temp);
        db.run("INSERT INTO import_sources (file_id, format, original_name, stored_name, size_bytes, sha256, report, imported_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                fileId, report.format(), name, stored.name(), stored.size(), stored.sha256(), report, Db.now());
    }

    /** The format is told by the content first; the name only decides between formats that look alike. */
    private Imported read(Path file, String name, Integer epsg, boolean closeTracks) throws IOException {
        byte[] head;
        try (InputStream in = Files.newInputStream(file)) {
            head = in.readNBytes(4096);
        }
        String start = new String(head, StandardCharsets.ISO_8859_1);
        String lower = name.toLowerCase(Locale.ROOT);
        try {
            if (start.startsWith("SQLite format 3")) {
                return GeoPackages.read(file, epsg);
            }
            if (start.startsWith("PK\u0003\u0004")) {
                return lower.endsWith(".kmz") || !hasShapefile(file) ? kmz(file) : Shapefiles.read(file, epsg);
            }
            String text = start.replace("\u00ef\u00bb\u00bf", "").stripLeading();
            if (text.startsWith("{")) {
                return TextFormats.geoJson(file, epsg, db.json());
            }
            if (text.startsWith("<")) {
                if (lower.endsWith(".kml") || text.contains("<kml")) {
                    throw refused("USE_UPLOAD", "This is a KML file; it does not need an import.");
                }
                return TextFormats.gpx(file, closeTracks);
            }
            if (lower.endsWith(".csv") || lower.endsWith(".txt") || lower.endsWith(".tsv")) {
                return TextFormats.csv(file, epsg);
            }
        } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
            log.info("\"{}\" could not be converted: {}", name, e.toString());
            throw refused("UNREADABLE_FILE", "The file has a structure that cannot be read, for example a line with one point or an open ring.");
        }
        throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_FORMAT", "\"" + name + "\" has no supported format. "
                + "Accepted: KML, KMZ, GeoJSON, GPX, CSV, zipped Shapefile and GeoPackage.");
    }

    private static boolean hasShapefile(Path file) throws IOException {
        return Archive.read(file, n -> false).keySet().stream().anyMatch(n -> n.toLowerCase(Locale.ROOT).endsWith(".shp"));
    }

    private static Imported kmz(Path file) throws IOException {
        Map<String, byte[]> files = Archive.read(file, n -> n.toLowerCase(Locale.ROOT).endsWith(".kml"));
        List<String> documents = files.keySet().stream().filter(n -> files.get(n) != null).toList();
        if (documents.isEmpty()) {
            throw refused("NO_KML_INSIDE", "The archive contains neither a KML file nor a shapefile.");
        }
        // The KML in the main folder comes first (doc.kml by convention).
        String main = documents.stream().filter(n -> n.equalsIgnoreCase("doc.kml")).findFirst()
                .orElse(documents.stream().filter(n -> !n.contains("/")).findFirst().orElse(documents.get(0)));
        Imported out = new Imported("KMZ");
        out.kml = files.get(main);
        out.notes.add("The document \"" + main + "\" was taken out of the archive and stored exactly as it is.");
        for (String n : files.keySet()) {
            if (!n.equals(main)) {
                out.leftOut((files.get(n) != null ? "Further KML document: " : "Picture, model or other file: ") + n);
            }
        }
        if (new String(out.kml, StandardCharsets.UTF_8).contains("<GroundOverlay")) {
            out.leftOut("Ground overlays (pictures on the map); add the picture as a survey plan instead");
        }
        return out;
    }

    private Report report(Imported i) {
        if (i.kml != null) {
            KmlSummary k = parser.parse(new java.io.ByteArrayInputStream(i.kml), maxPlacemarks);
            i.notes.addAll(k.warnings());
            return new Report(i.format, i.coordinateSystem, k.featureCount(), k.polygonCount(), k.lineCount(), k.pointCount(), i.unsupported(), i.notes);
        }
        int areas = 0;
        int lines = 0;
        int points = 0;
        for (Imported.Feature f : i.features) {
            switch (f.geometry().getDimension()) {
                case 2 -> areas++;
                case 1 -> lines++;
                default -> points++;
            }
        }
        return new Report(i.format, i.coordinateSystem, i.features.size(), areas, lines, points, i.unsupported(), i.notes);
    }

    private Source find(String fileId) {
        return db.one(Source.class, "SELECT s.file_id, s.format, s.original_name, s.size_bytes, s.sha256, s.report, s.imported_at FROM import_sources s "
                + "JOIN kml_files f ON f.id = s.file_id WHERE s.file_id = ? AND f.owner_id = ?", fileId, CurrentUser.id())
                .orElseThrow(() -> ApiException.notFound("This file was not imported from another format."));
    }

    public List<Source> list() {
        return db.list(Source.class, "SELECT s.file_id, s.format, s.original_name, s.size_bytes, s.sha256, s.report, s.imported_at FROM import_sources s "
                + "JOIN kml_files f ON f.id = s.file_id WHERE f.owner_id = ? ORDER BY s.imported_at DESC", CurrentUser.id());
    }

    public record Download(Path path, String name) {
    }

    public Download source(String fileId) {
        Source s = find(fileId);
        return new Download(storage.resolve(db.one(String.class, "SELECT stored_name FROM import_sources WHERE file_id = ?", fileId).orElseThrow()), s.originalName());
    }

    // ---- Calculated areas as a new file ----------------------------------------------------------------

    public record NewArea(String name, String description, JsonNode geometry) {
    }

    public record NewFile(String name, String origin, List<NewArea> areas) {
    }

    /** Saves results of geometry calculations as a new KML file; no existing land is touched. */
    public KmlFileResponse saveAreas(NewFile r) {
        String name = Text.required(r.name(), "name", 120);
        String origin = Text.optional(r.origin(), "origin", 500);
        if (r.areas() == null || r.areas().isEmpty() || r.areas().size() > 500) {
            throw ApiException.badRequest("NO_AREAS", "There is nothing to save.");
        }
        List<Imported.Feature> features = new ArrayList<>();
        for (int i = 0; i < r.areas().size(); i++) {
            NewArea a = r.areas().get(i);
            LandGeometry.Check check = LandGeometry.check(a.geometry());
            if (!check.valid()) {
                throw refused("INVALID_GEOMETRY", "Area " + (i + 1) + " cannot be saved: " + check.firstError());
            }
            Map<String, String> attributes = new LinkedHashMap<>();
            attributes.put("Origin", origin == null ? "Drawn or calculated in KML Interactive Map" : origin);
            attributes.put("Created", Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString());
            features.add(new Imported.Feature(Text.required(a.name(), "area name", 200), Text.optional(a.description(), "description", 1000), attributes, GeoJson.of(check.shape())));
        }
        String safe = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").strip();
        return uploads.upload(new Converted((safe.isEmpty() ? "areas" : safe) + ".kml", KmlBuilder.write(name, "Created in KML Interactive Map. Not a surveyed or legal boundary.", features)),
                CurrentUser.id());
    }

    /** A converted document, handed to the normal upload. */
    private record Converted(String fileName, byte[] content) implements MultipartFile {
        @Override
        public String getName() {
            return "file";
        }

        @Override
        public String getOriginalFilename() {
            return fileName;
        }

        @Override
        public String getContentType() {
            return "application/vnd.google-earth.kml+xml";
        }

        @Override
        public boolean isEmpty() {
            return content.length == 0;
        }

        @Override
        public long getSize() {
            return content.length;
        }

        @Override
        public byte[] getBytes() {
            return content;
        }

        @Override
        public InputStream getInputStream() {
            return new ByteArrayInputStream(content);
        }

        @Override
        public void transferTo(File to) throws IOException {
            Files.write(to.toPath(), content);
        }
    }
}
