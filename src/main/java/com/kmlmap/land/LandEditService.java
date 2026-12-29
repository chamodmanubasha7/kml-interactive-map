package com.kmlmap.land;

import com.kmlmap.auth.AppUser;
import com.kmlmap.auth.CurrentUser;
import com.kmlmap.dto.LandDetails;
import com.kmlmap.dto.LandEditing;
import com.kmlmap.dto.LandEditing.CalculatedPreview;
import com.kmlmap.dto.LandEditing.VersionSummary;
import com.kmlmap.dto.LandResponse;
import com.kmlmap.entity.KmlFile;
import com.kmlmap.entity.LandEdit;
import com.kmlmap.entity.LandRecord;
import com.kmlmap.entity.LandVersion;
import com.kmlmap.entity.LandVersion.ChangeType;
import com.kmlmap.exception.ApiException;
import com.kmlmap.platform.team.Access;
import com.kmlmap.platform.team.AccessService;
import com.kmlmap.platform.team.ActivityService;
import com.kmlmap.repository.LandEditRepository;
import com.kmlmap.repository.LandRecordRepository;
import com.kmlmap.repository.LandVersionRepository;
import com.kmlmap.service.KmlFileService;
import com.kmlmap.service.LandShape;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Editing lands: their details and their boundary, with a version for every saved change.
 *
 * <ul>
 *   <li>Every method starts with {@link LandService#find}: the account needs a right for the land (its own file,
 *       a project or a private link); for anyone else the land does not exist (404).</li>
 *   <li>Boundaries are checked here with {@link LandGeometry#check}, whatever the page checked before.</li>
 *   <li>A save is one transaction: the new version, the current state, the land record, its measurements,
 *       parts and boundary points are all written, or nothing is.</li>
 *   <li>Saves name the version they started from; a save on top of a newer version is refused (409), and the
 *       current state row is locked while a save runs.</li>
 *   <li>The uploaded KML file is never changed. Version 1 records the land exactly as in the file.</li>
 * </ul>
 */
@Service
public class LandEditService {

    private static final Logger log = LoggerFactory.getLogger(LandEditService.class);
    private static final TypeReference<LinkedHashMap<String, String>> STRING_MAP = new TypeReference<>() { };
    private static final String NOTICE = "Edited in KML Interactive Map. The boundary and the calculated values are "
            + "not an official survey or a registered legal boundary.";

    private final LandService lands;
    private final LandRecordRepository records;
    private final LandEditRepository edits;
    private final LandVersionRepository versions;
    private final KmlFileService files;
    private final LandKmlWriter writer;
    private final JsonMapper json;
    private final AccessService access;
    private final ActivityService activity;

    public LandEditService(LandService lands, LandRecordRepository records, LandEditRepository edits,
                           LandVersionRepository versions, KmlFileService files, LandKmlWriter writer, JsonMapper json,
                           AccessService access, ActivityService activity) {
        this.access = access;
        this.activity = activity;
        this.lands = lands;
        this.records = records;
        this.edits = edits;
        this.versions = versions;
        this.files = files;
        this.writer = writer;
        this.json = json;
    }

    // ---- Boundary --------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public LandEditing.GeometryResponse geometry(long id) {
        LandRecord land = lands.find(id);
        LandEdit edit = edits.find(land.getFile().getId(), land.getFeatureIndex()).orElse(null);
        LandGeometry.Shape shape = currentShape(land, edit);
        return new LandEditing.GeometryResponse(id, edit == null ? 1 : edit.getCurrentVersion(),
                edit != null && edit.isGeometryEdited() ? "EDITED" : "KML_FILE", json.valueToTree(LandGeometry.toGeoJson(shape)),
                shape.pointCount(), shape.polygons().size(), shape.holeCount(), LandGeometry.MAX_POINTS);
    }

    /** Checks a boundary and calculates its measurements without saving anything. */
    @Transactional(readOnly = true)
    public LandEditing.ValidationResponse validate(long id, JsonNode geometry) {
        LandRecord land = lands.find(id);
        LandGeometry.Check check = LandGeometry.check(geometry);
        CalculatedPreview preview = null;
        if (check.shape() != null) {
            LandMeasurer.Result r = LandMeasurer.measure(shapeOf(land, check.shape()));
            preview = preview(r, check.shape());
        }
        return new LandEditing.ValidationResponse(check.valid(), problems(check), preview);
    }

    @Transactional
    public LandResponse updateDetails(long id, LandEditing.DetailsUpdate request) {
        LandRecord land = lands.find(id, Access.EDIT);
        save(land, checkedDetails(request.details()), null, ChangeType.DETAILS, request.changeDescription(), null,
                request.baseVersion());
        return lands.get(id);
    }

    @Transactional
    public LandResponse updateGeometry(long id, LandEditing.GeometryUpdate request) {
        LandRecord land = lands.find(id, Access.EDIT);
        requireDirectSaving(land);
        LandGeometry.Check check = LandGeometry.check(request.geometry());
        if (!check.valid()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_GEOMETRY",
                    "The boundary was not saved: " + lowerFirst(check.firstError()),
                    Map.of("problems", problems(check)));
        }
        LandDetails details = request.details() == null ? null : checkedDetails(request.details());
        save(land, details, check.shape(), details == null ? ChangeType.GEOMETRY : ChangeType.DETAILS_AND_GEOMETRY,
                request.changeDescription(), null, request.baseVersion());
        return lands.get(id);
    }

    // ---- History ---------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public LandEditing.HistoryResponse history(long id) {
        LandRecord land = lands.find(id);
        LandEdit edit = edits.find(land.getFile().getId(), land.getFeatureIndex()).orElse(null);
        if (edit == null) {
            return new LandEditing.HistoryResponse(id, false, 1, List.of());
        }
        List<VersionSummary> list = versions.history(land.getFile().getId(), land.getFeatureIndex()).stream()
                .map(v -> summary(v, edit.getCurrentVersion())).toList();
        return new LandEditing.HistoryResponse(id, edit.getCurrentVersion() > 1, edit.getCurrentVersion(), list);
    }

    @Transactional(readOnly = true)
    public LandEditing.VersionResponse version(long id, int number) {
        LandRecord land = lands.find(id);
        LandEdit edit = edits.find(land.getFile().getId(), land.getFeatureIndex()).orElse(null);
        LandVersion v = findVersion(land, number);
        return new LandEditing.VersionResponse(summary(v, edit == null ? 1 : edit.getCurrentVersion()),
                json.readValue(v.getDetails(), LandDetails.class), json.readTree(v.getGeometry()),
                v.getPreviousGeometry() == null ? null : json.readTree(v.getPreviousGeometry()));
    }

    /** Adds a new version with the details and boundary of an earlier one; no version is overwritten. */
    @Transactional
    public LandResponse restore(long id, int number, LandEditing.RestoreRequest request) {
        LandRecord land = lands.find(id, Access.EDIT);
        requireDirectSaving(land);
        LandVersion v = findVersion(land, number);
        LandGeometry.Shape shape = LandGeometry.check(json.readTree(v.getGeometry())).shape();
        if (shape == null) {
            throw new ApiException(HttpStatus.CONFLICT, "VERSION_UNREADABLE", "Version " + number
                    + " cannot be restored: its boundary could not be read.");
        }
        String description = request == null || request.changeDescription() == null
                || request.changeDescription().isBlank() ? "Restored version " + number : request.changeDescription();
        save(land, json.readValue(v.getDetails(), LandDetails.class), shape, ChangeType.RESTORE, description, number,
                request == null ? null : request.baseVersion());
        return lands.get(id);
    }

    /** Members of a project that asks for approval send boundary changes as proposals instead. */
    private void requireDirectSaving(LandRecord land) {
        if (access.needsApproval(land.getFile().getId(), land.getFeatureIndex(), CurrentUser.id())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "APPROVAL_REQUIRED", "Boundary changes of this project need "
                    + "approval. Send this change to the project's administrators instead of saving it.");
        }
    }

    private LandVersion findVersion(LandRecord land, int number) {
        return versions.find(land.getFile().getId(), land.getFeatureIndex(), number)
                .orElseThrow(() -> ApiException.notFound("This land has no version " + number + "."));
    }

    // ---- Saving ----------------------------------------------------------------------------------

    /**
     * Saves a new version. {@code details} or {@code shape} null keep the current ones.
     * {@code baseVersion} null (restore without it) skips the check for a newer version.
     */
    private void save(LandRecord land, LandDetails details, LandGeometry.Shape shape, ChangeType type,
                      String description, Integer restoredFrom, Integer baseVersion) {
        AppUser user = CurrentUser.require();
        KmlFile file = land.getFile();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        LandEdit edit = edits.findForUpdate(file.getId(), land.getFeatureIndex()).orElse(null);
        int current = edit == null ? 1 : edit.getCurrentVersion();
        if (baseVersion != null && baseVersion != current) {
            throw new ApiException(HttpStatus.CONFLICT, "VERSION_CONFLICT", "This land was changed in the meantime "
                    + "(it is now at version " + current + ", the page started from version " + baseVersion
                    + "). Reload the page and make the change again.", Map.of("currentVersion", current));
        }

        LandGeometry.Shape originalShape;
        LandGeometry.Shape currentShape;
        LandDetails currentDetails;
        if (edit == null) {
            // First edit: version 1 records the land exactly as in the KML file.
            originalShape = LandGeometry.fromRings(lands.boundary(land.getId()));
            currentShape = originalShape;
            currentDetails = LandResponse.EditInformation.unedited(land.getName(), land.getDescription()).details();
            LandResponse.Measurements m = lands.get(land.getId()).measurements();
            versions.save(new LandVersion(file, land.getFeatureIndex(), 1, ChangeType.ORIGINAL,
                    "As in the uploaded KML file", null, json.writeValueAsString(currentDetails),
                    json.writeValueAsString(LandGeometry.toGeoJson(originalShape)), null, m.netArea().squareMetres(),
                    m.outerPerimeter(), originalShape.pointCount(), originalShape.polygons().size(),
                    originalShape.holeCount(), null, "Uploaded KML file", file.getUploadedAt()));
            edit = new LandEdit(file, land.getFeatureIndex());
        } else {
            currentShape = LandGeometry.check(json.readTree(edit.getGeometry())).shape();
            currentDetails = lands.details(edit);
            originalShape = LandGeometry.check(json.readTree(findVersion(land, 1).getGeometry())).shape();
        }

        LandDetails newDetails = details == null ? currentDetails : details;
        LandGeometry.Shape newShape = shape == null ? currentShape : shape;
        boolean detailsChanged = !Objects.equals(newDetails, currentDetails);
        boolean geometryChanged = !sameShape(newShape, currentShape);
        if (!detailsChanged && !geometryChanged) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "NO_CHANGES", type == ChangeType.RESTORE
                    ? "Version " + restoredFrom + " is the same as the current version: nothing to restore."
                    : "Nothing was changed, so no new version was saved.");
        }
        if (type == ChangeType.DETAILS_AND_GEOMETRY && !detailsChanged) {
            type = ChangeType.GEOMETRY;
        } else if (type == ChangeType.DETAILS_AND_GEOMETRY && !geometryChanged) {
            type = ChangeType.DETAILS;
        } else if (type == ChangeType.GEOMETRY && !geometryChanged) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "NO_CHANGES", "The boundary was not changed, so no new "
                    + "version was saved.");
        }

        LandShape measured = shapeOf(land, newShape);
        LandMeasurer.Result result = geometryChanged ? lands.applyGeometry(land, measured, now)
                : LandMeasurer.measure(measured);
        int next = current + 1;
        String geometryJson = json.writeValueAsString(LandGeometry.toGeoJson(newShape));
        String detailsJson = json.writeValueAsString(newDetails);
        versions.save(new LandVersion(file, land.getFeatureIndex(), next, type, clean(description), restoredFrom,
                detailsJson, geometryJson, json.writeValueAsString(LandGeometry.toGeoJson(currentShape)),
                result.netArea(), result.outerPerimeter(), newShape.pointCount(), newShape.polygons().size(),
                newShape.holeCount(), user.id(), user.fullName(), now));
        edit.update(next, detailsJson, geometryJson, !sameShape(newShape, originalShape), now, user.id(), user.fullName());
        edits.save(edit);
        if (geometryChanged) {
            AccessService.Land shared = new AccessService.Land(land.getId(), file.getId(), land.getFeatureIndex(), file.getOwnerId());
            activity.notify(access.people(shared), "BOUNDARY", user.fullName() + " changed the boundary of "
                    + Objects.requireNonNullElse(newDetails.name(), "a land") + " (version " + next + ")",
                    "intel.html#land=" + land.getId() + "&tool=timeline");
        }
        log.info("Land {} (file {}, placemark {}) saved as version {} ({}) by user {}.", land.getId(), file.getId(),
                land.getFeatureIndex(), next, type, user.id());
    }

    /** The details as the user sent them, cleaned, with dates and the ownership confirmation checked. */
    private static LandDetails checkedDetails(LandDetails details) {
        if (details.recordedOwnership() != null && !details.recordedOwnership().isBlank()
                && !Boolean.TRUE.equals(details.ownershipAuthorised())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "OWNERSHIP_NOT_CONFIRMED", "Ownership information is "
                    + "only saved when you confirm that you are authorised to record it.",
                    Map.of("field", "ownershipAuthorised"));
        }
        LandDetails cleaned = details.cleaned();
        if (cleaned.surveyDate() != null) {
            try {
                LocalDate date = LocalDate.parse(cleaned.surveyDate());
                if (date.isAfter(LocalDate.now(ZoneOffset.UTC).plusDays(1))) {
                    throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE", "The survey date cannot be in "
                            + "the future.", Map.of("field", "surveyDate"));
                }
            } catch (DateTimeParseException e) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE", "The survey date is not a real date.",
                        Map.of("field", "surveyDate"));
            }
        }
        return cleaned;
    }

    private LandGeometry.Shape currentShape(LandRecord land, LandEdit edit) {
        if (edit != null) {
            LandGeometry.Shape shape = LandGeometry.check(json.readTree(edit.getGeometry())).shape();
            if (shape != null) {
                return shape;
            }
        }
        return LandGeometry.fromRings(lands.boundary(land.getId()));
    }

    private LandShape shapeOf(LandRecord land, LandGeometry.Shape shape) {
        Map<String, String> attributes = land.getAttributes() == null ? Map.of()
                : json.readValue(land.getAttributes(), STRING_MAP);
        return LandGeometry.toLandShape(shape, land.getFeatureIndex(), land.getName(), land.getDescription(),
                land.getAltitudeMode(), attributes);
    }

    /** Same sections, rings and coordinates (in the same order), altitudes included. */
    static boolean sameShape(LandGeometry.Shape a, LandGeometry.Shape b) {
        if (a == null || b == null || a.polygons().size() != b.polygons().size()) {
            return a == b;
        }
        for (int p = 0; p < a.polygons().size(); p++) {
            List<List<double[]>> ra = a.polygons().get(p);
            List<List<double[]>> rb = b.polygons().get(p);
            if (ra.size() != rb.size()) {
                return false;
            }
            for (int r = 0; r < ra.size(); r++) {
                if (!sameRing(ra.get(r), rb.get(r))) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Rings are compared as closed loops: the same points in the same or the reverse direction count as equal. */
    private static boolean sameRing(List<double[]> a, List<double[]> b) {
        if (a.size() != b.size()) {
            return false;
        }
        int n = a.size();
        for (int start = 0; start < n; start++) {
            if (!java.util.Arrays.equals(a.get(0), b.get(start))) {
                continue;
            }
            boolean forward = true;
            boolean backward = true;
            for (int i = 0; i < n && (forward || backward); i++) {
                forward &= java.util.Arrays.equals(a.get(i), b.get((start + i) % n));
                backward &= java.util.Arrays.equals(a.get(i), b.get(((start - i) % n + n) % n));
            }
            if (forward || backward) {
                return true;
            }
        }
        return false;
    }

    // ---- Downloads -------------------------------------------------------------------------------

    public record Download(byte[] content, String fileName) {
    }

    /** The KML file exactly as it was uploaded. */
    public KmlFileService.StoredContent original(long id) {
        LandRecord land = lands.find(id);
        return files.content(CurrentUser.id(), land.getFile().getId());
    }

    /** The whole KML file with every saved edit of its lands applied (the uploaded file is not changed). */
    @Transactional(readOnly = true)
    public Download updatedKml(long id) {
        LandRecord land = lands.find(id);
        return new Download(updatedFile(land.getFile().getId()), updatedName(land.getFile().getOriginalFileName()));
    }

    /** The same for the map (GET api/kml-files/{id}/content?edits=revision). */
    @Transactional(readOnly = true)
    public byte[] updatedFile(String fileId) {
        KmlFileService.StoredContent stored = files.content(CurrentUser.id(), fileId); // owner check
        Map<Integer, LandRecord> byIndex = new HashMap<>();
        records.list(CurrentUser.id(), fileId, org.springframework.data.domain.PageRequest.of(0, 100_000))
                .forEach(l -> byIndex.put(l.getFeatureIndex(), l));
        Map<Integer, LandKmlWriter.PlacemarkEdit> changes = new HashMap<>();
        int count = 0;
        for (LandEdit e : edits.findByFile(fileId)) {
            LandRecord land = byIndex.get(e.getFeatureIndex());
            LandDetails d = lands.details(e);
            LandGeometry.Shape shape = e.isGeometryEdited() ? LandGeometry.check(json.readTree(e.getGeometry())).shape() : null;
            String name = d.name() != null && land != null && !d.name().equals(land.getName()) ? d.name() : null;
            String description = d.description() != null && land != null && !d.description().equals(land.getDescription())
                    ? d.description() : null;
            changes.put(e.getFeatureIndex(), new LandKmlWriter.PlacemarkEdit(shape, name, description, data(d)));
            count++;
        }
        String note = count == 0 ? "Exported by KML Interactive Map: no land of this file was edited."
                : "Updated by KML Interactive Map on " + Instant.now().truncatedTo(ChronoUnit.SECONDS) + ": " + count
                        + " placemark(s) edited. " + NOTICE + " The original upload is kept unchanged.";
        try {
            return writer.write(stored.path(), changes, note);
        } catch (IOException e) {
            log.error("The stored file {} could not be read.", stored.path(), e);
            throw new ApiException(HttpStatus.NOT_FOUND, "CONTENT_MISSING",
                    "The stored KML file could not be read on the server.");
        }
    }

    /** User-entered details as KML ExtendedData (only those that are filled in). */
    private static Map<String, String> data(LandDetails d) {
        Map<String, String> out = new LinkedHashMap<>();
        put(out, "Land reference", d.referenceNumber());
        put(out, "Category", d.category());
        put(out, "Location", d.location());
        put(out, "Address", d.address());
        put(out, "Status", d.status());
        put(out, "Notes", d.notes());
        put(out, "Survey plan reference", d.surveyPlanReference());
        put(out, "Survey date", d.surveyDate());
        put(out, "Land identification", d.identification());
        put(out, "Recorded ownership (entered by the user)", d.recordedOwnership());
        if (d.attributes() != null) {
            d.attributes().forEach(a -> put(out, a.name(), a.value() == null ? "" : a.value()));
        }
        return out;
    }

    private static void put(Map<String, String> out, String key, String value) {
        if (value != null) {
            out.put(key, value);
        }
    }

    /** The land as GeoJSON with its current boundary, the user's details and the calculated values, labelled. */
    @Transactional(readOnly = true)
    public Download geoJson(long id) {
        LandRecord land = lands.find(id);
        LandResponse detail = lands.get(id);
        LandEdit edit = edits.find(land.getFile().getId(), land.getFeatureIndex()).orElse(null);
        LandGeometry.Shape shape = currentShape(land, edit);
        LandResponse.Measurements m = detail.measurements();
        Map<String, Object> calculated = new LinkedHashMap<>();
        calculated.put("netArea_m2", m.netArea().squareMetres());
        calculated.put("netArea_ha", m.netArea().hectares());
        calculated.put("netArea_acres", m.netArea().acres());
        calculated.put("netArea_perches", m.netArea().perches());
        calculated.put("outerPerimeter_m", m.outerPerimeter());
        calculated.put("holePerimeter_m", m.holePerimeter());
        calculated.put("centroid", List.of(m.centroidLongitude(), m.centroidLatitude()));
        calculated.put("bounds", m.bounds());
        calculated.put("method", m.method());
        calculated.put("calculatedAt", m.calculatedAt().toString());
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("reference", detail.reference());
        properties.put("version", detail.edit().version());
        properties.put("boundarySource", detail.edit().geometryEdited() ? "Edited in KML Interactive Map"
                : "KML file: " + land.getFile().getOriginalFileName());
        properties.put("lastModifiedAt", detail.edit().lastModifiedAt() == null ? null : detail.edit().lastModifiedAt().toString());
        properties.put("enteredByUser", detail.edit().details());
        properties.put("kml", Map.of("fileName", land.getFile().getOriginalFileName(),
                "placemark", land.getFeatureIndex() + 1,
                "name", Objects.toString(land.getName(), ""),
                "attributes", detail.kml().attributes()));
        properties.put("calculated", calculated);
        properties.put("notice", NOTICE);
        Map<String, Object> feature = new LinkedHashMap<>();
        feature.put("type", "Feature");
        feature.put("geometry", LandGeometry.toGeoJson(shape));
        feature.put("properties", properties);
        Map<String, Object> collection = new LinkedHashMap<>();
        collection.put("type", "FeatureCollection");
        collection.put("features", List.of(feature));
        return new Download(json.writeValueAsBytes(collection), detail.reference() + "-v" + detail.edit().version()
                + ".geojson");
    }

    static String updatedName(String original) {
        String base = original.toLowerCase(java.util.Locale.ROOT).endsWith(".kml")
                ? original.substring(0, original.length() - 4) : original;
        return base + "-updated.kml";
    }

    // ---- Answers ---------------------------------------------------------------------------------

    private VersionSummary summary(LandVersion v, int current) {
        boolean geometryChanged = v.getPreviousGeometry() == null
                || !Objects.equals(json.readTree(v.getPreviousGeometry()), json.readTree(v.getGeometry()));
        String name = json.readValue(v.getDetails(), LandDetails.class).name();
        return new VersionSummary(v.getVersionNo(), v.getChangeType(), v.getChangeDescription(), v.getRestoredFrom(),
                LandResponse.Area.of(v.getNetArea()), v.getPerimeter(), v.getPointCount(), v.getSectionCount(),
                v.getHoleCount(), v.getModifiedByName(), v.getCreatedAt(), v.getVersionNo() == current,
                geometryChanged, name);
    }

    private static CalculatedPreview preview(LandMeasurer.Result r, LandGeometry.Shape shape) {
        return new CalculatedPreview(LandResponse.Area.of(r.netArea()), LandResponse.Area.of(r.outerArea()),
                LandResponse.Area.of(r.holeArea()), r.outerPerimeter(), r.holePerimeter(), r.centroidLatitude(),
                r.centroidLongitude(), r.centroidInside(), r.bounds(), r.width(), r.height(), shape.pointCount(),
                shape.polygons().size(), shape.holeCount(), r.warnings(), LandMeasurer.METHOD);
    }

    private static List<LandEditing.Problem> problems(LandGeometry.Check check) {
        List<LandEditing.Problem> list = new ArrayList<>();
        for (LandGeometry.Problem p : check.problems()) {
            list.add(new LandEditing.Problem(p.severity(), p.code(), p.message(), p.polygon(), p.ring(), p.point()));
        }
        return list;
    }

    private static String clean(String text) {
        if (text == null) {
            return null;
        }
        String s = text.replaceAll("\\p{Cntrl}", " ").strip();
        return s.isEmpty() ? null : s.length() > 500 ? s.substring(0, 500) : s;
    }

    private static String lowerFirst(String text) {
        return text == null || text.isEmpty() ? "it is not a valid boundary." : text;
    }
}
