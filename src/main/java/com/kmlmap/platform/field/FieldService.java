package com.kmlmap.platform.field;

import com.kmlmap.auth.AppUser;
import com.kmlmap.auth.CurrentUser;
import com.kmlmap.exception.ApiException;
import com.kmlmap.platform.core.Db;
import com.kmlmap.platform.core.Text;
import com.kmlmap.platform.team.Access;
import com.kmlmap.platform.team.AccessService;
import com.kmlmap.platform.team.ActivityService;
import com.kmlmap.service.FileNames;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** Documents, survey plans laid over the map, and inspections of a land. */
@Service
public class FieldService {

    private static final long MAX_DOCUMENT = 40L * 1024 * 1024;

    public enum Kind {
        SURVEY_PLAN("survey plan"), HISTORICAL_MAP("historical map"), PHOTO("photograph"), DOCUMENT("document");

        final String label;

        Kind(String label) {
            this.label = label;
        }
    }

    public enum Condition { GOOD, FAIR, POOR }

    private final Db db;
    private final AccessService access;
    private final ActivityService activity;
    private final DocumentStorage storage;

    public FieldService(Db db, AccessService access, ActivityService activity, DocumentStorage storage) {
        this.db = db;
        this.access = access;
        this.activity = activity;
        this.storage = storage;
    }

    // ---- Documents ---------------------------------------------------------------------------------

    public record Document(long id, Long inspectionId, Kind kind, String originalName, String mediaType, long sizeBytes, String sha256,
                           int pageCount, String uploadedByName, Instant createdAt) {
    }

    private record Location(long id, String fileId, int featureIndex, String storedName, String originalName, String mediaType,
                            int pageCount, Long uploadedBy, Kind kind) {
    }

    private static final String DOCUMENT = "SELECT id, inspection_id, kind, original_name, media_type, size_bytes, sha256, page_count, "
            + "uploaded_by_name, created_at FROM land_documents ";

    public List<Document> documents(long landId) {
        AccessService.Land land = access.require(landId, Access.VIEW);
        return db.list(Document.class, DOCUMENT + "WHERE file_id = ? AND feature_index = ? ORDER BY created_at DESC, id DESC", land.fileId(), land.featureIndex());
    }

    /** {@code clientId}: made by the page; a photograph that is sent twice (weak connection) is stored once. */
    public Document upload(long landId, MultipartFile file, String kindName, Long inspectionId, String clientId) {
        AccessService.Land land = access.require(landId, Access.EDIT);
        Kind kind = Text.choice(Kind.class, kindName, "kind");
        String client = clientId(clientId, false);
        if (client != null) {
            Document known = db.one(Document.class, DOCUMENT + "WHERE client_id = ? AND file_id = ? AND feature_index = ?", client, land.fileId(), land.featureIndex()).orElse(null);
            if (known != null) {
                return known;
            }
        }
        if (inspectionId != null && db.count("SELECT COUNT(*) FROM land_inspections WHERE id = ? AND file_id = ? AND feature_index = ?",
                inspectionId, land.fileId(), land.featureIndex()) == 0) {
            throw ApiException.notFound("This inspection does not belong to the land.");
        }
        String name = FileNames.displayName(file.getOriginalFilename());
        DocumentStorage.Stored stored;
        try {
            stored = storage.store(file.getInputStream(), name, MAX_DOCUMENT);
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "STORAGE_ERROR", "The document could not be saved on the server.");
        }
        try {
            if (kind != Kind.DOCUMENT && !stored.type().isPicture()) {
                throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "NOT_A_PICTURE", "A " + kind.label + " must be a PDF, PNG, JPEG or TIFF file.");
            }
            AppUser user = CurrentUser.require();
            long id = db.insert("INSERT INTO land_documents (client_id, file_id, feature_index, inspection_id, kind, original_name, stored_name, media_type, "
                    + "size_bytes, sha256, page_count, uploaded_by, uploaded_by_name, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", client, land.fileId(),
                    land.featureIndex(), inspectionId, kind, name, stored.name(), stored.type().mediaType(), stored.size(), stored.sha256(), stored.pages(),
                    user.id(), user.fullName(), Db.now());
            if (inspectionId == null) {
                activity.log(land, "DOCUMENT", "Added the " + kind.label + " \"" + name + "\"");
            }
            return db.one(Document.class, DOCUMENT + "WHERE id = ?", id).orElseThrow();
        } catch (RuntimeException e) {
            storage.delete(stored.name());
            throw e;
        }
    }

    private Location document(long documentId, Access needed) {
        Location d = db.one(Location.class, "SELECT id, file_id, feature_index, stored_name, original_name, media_type, page_count, uploaded_by, kind "
                + "FROM land_documents WHERE id = ?", documentId).orElseThrow(FieldService::noDocument);
        if (access.of(d.fileId(), d.featureIndex(), CurrentUser.id()) == Access.NONE) {
            throw noDocument();
        }
        access.check(d.fileId(), d.featureIndex(), 0, needed);
        return d;
    }

    private static ApiException noDocument() {
        return ApiException.notFound("This document does not exist. It may have been deleted.");
    }

    public record Content(Path path, String name, String mediaType) {
    }

    public Content original(long documentId) {
        Location d = document(documentId, Access.VIEW);
        return new Content(storage.resolve(d.storedName()), d.originalName(), d.mediaType());
    }

    public Path picture(long documentId, int page, boolean small) {
        return storage.picture(document(documentId, Access.VIEW).storedName(), page, small);
    }

    public void deleteDocument(long documentId) {
        Location d = document(documentId, Access.EDIT);
        boolean own = d.uploadedBy() != null && d.uploadedBy() == CurrentUser.id();
        if (!own) {
            access.check(d.fileId(), d.featureIndex(), 0, Access.MANAGE);
        }
        db.run("DELETE FROM land_documents WHERE id = ?", documentId);
        storage.delete(d.storedName());
        activity.log(landOf(d.fileId(), d.featureIndex()), "DOCUMENT", "Deleted the " + d.kind().label + " \"" + d.originalName() + "\"");
    }

    private AccessService.Land landOf(String fileId, int featureIndex) {
        return db.one(AccessService.Land.class, "SELECT l.id, l.file_id, l.feature_index, f.owner_id FROM land_records l JOIN kml_files f "
                + "ON f.id = l.file_id WHERE l.file_id = ? AND l.feature_index = ?", fileId, featureIndex).orElseThrow(() -> AccessService.missing(0));
    }

    // ---- Survey plans on the map --------------------------------------------------------------------

    public record Overlay(long id, long documentId, int pageNo, String title, String kind, JsonNode controlPoints, double opacity, String method,
                          JsonNode transform, Double rmsErrorM, String createdByName, Instant createdAt, Instant updatedAt) {
    }

    private static final String OVERLAY = "SELECT o.id, o.document_id, o.page_no, o.title, d.kind, o.control_points, o.opacity, o.method, o.transform, "
            + "o.rms_error_m, o.created_by_name, o.created_at, o.updated_at FROM survey_overlays o JOIN land_documents d ON d.id = o.document_id ";

    public List<Overlay> overlays(long landId) {
        AccessService.Land land = access.require(landId, Access.VIEW);
        return db.list(Overlay.class, OVERLAY + "WHERE d.file_id = ? AND d.feature_index = ? ORDER BY o.created_at", land.fileId(), land.featureIndex());
    }

    /** Calculates where the plan would lie, without saving. */
    public Georeference.Fit tryFit(long documentId, int page, List<Georeference.ControlPoint> points) {
        Location d = document(documentId, Access.VIEW);
        int[] size = storage.pictureSize(d.storedName(), page);
        return Georeference.fit(points, size[0], size[1]);
    }

    @Transactional
    public Overlay saveOverlay(long documentId, int page, String title, Double opacity, List<Georeference.ControlPoint> points) {
        Location d = document(documentId, Access.EDIT);
        if (d.kind() != Kind.SURVEY_PLAN && d.kind() != Kind.HISTORICAL_MAP) {
            throw ApiException.badRequest("NOT_A_PLAN", "Only survey plans and historical maps can be laid over the map.");
        }
        if (page < 1 || page > d.pageCount()) {
            throw ApiException.badRequest("INVALID_PAGE", "This document has no page " + page + ".");
        }
        Georeference.Fit fit = tryFit(documentId, page, points);
        double shown = opacity == null ? 0.7 : Math.clamp(opacity, 0, 1);
        db.run("INSERT INTO survey_overlays (document_id, page_no, title, control_points, opacity, method, transform, rms_error_m, created_by_name, created_at, updated_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE title = VALUES(title), control_points = VALUES(control_points), "
                + "opacity = VALUES(opacity), method = VALUES(method), transform = VALUES(transform), rms_error_m = VALUES(rms_error_m), updated_at = VALUES(updated_at)",
                documentId, page, Text.required(title == null || title.isBlank() ? d.originalName() : title, "title", 200), points, shown, fit.method(),
                fit.placement(), fit.rmsError(), CurrentUser.require().fullName(), Db.now(), Db.now());
        activity.log(landOf(d.fileId(), d.featureIndex()), "OVERLAY", "Placed the " + d.kind().label + " \"" + d.originalName() + "\" on the map with "
                + points.size() + " points (estimated alignment)");
        return db.one(Overlay.class, OVERLAY + "WHERE o.document_id = ? AND o.page_no = ?", documentId, page).orElseThrow();
    }

    private Location overlayDocument(long overlayId, Access needed) {
        return document(db.one(Long.class, "SELECT document_id FROM survey_overlays WHERE id = ?", overlayId).orElseThrow(FieldService::noDocument), needed);
    }

    public void setOpacity(long overlayId, double opacity) {
        overlayDocument(overlayId, Access.EDIT);
        db.run("UPDATE survey_overlays SET opacity = ? WHERE id = ?", Math.clamp(opacity, 0, 1), overlayId);
    }

    public void deleteOverlay(long overlayId) {
        overlayDocument(overlayId, Access.EDIT);
        db.run("DELETE FROM survey_overlays WHERE id = ?", overlayId);
    }

    // ---- Inspections --------------------------------------------------------------------------------

    /** Something seen in the field. {@code accuracy}: metres, as the phone reported it. */
    public record Observation(String text, Double latitude, Double longitude, Double accuracy, Double altitude, Instant at) {
    }

    public record InspectionRequest(String clientId, Instant inspectedAt, String title, String condition, String notes, List<Observation> observations,
                                    boolean recordedOffline) {
    }

    public record Inspection(long id, String clientId, Instant inspectedAt, String title, String landCondition, String notes, JsonNode observations,
                             boolean recordedOffline, String createdByName, Instant createdAt, int documents) {
    }

    private static final String INSPECTION = "SELECT i.id, i.client_id, i.inspected_at, i.title, i.land_condition, i.notes, i.observations, i.recorded_offline, "
            + "i.created_by_name, i.created_at, (SELECT COUNT(*) FROM land_documents d WHERE d.inspection_id = i.id) AS documents FROM land_inspections i ";

    public List<Inspection> inspections(long landId) {
        AccessService.Land land = access.require(landId, Access.VIEW);
        return db.list(Inspection.class, INSPECTION + "WHERE i.file_id = ? AND i.feature_index = ? ORDER BY i.inspected_at DESC, i.id DESC", land.fileId(), land.featureIndex());
    }

    @Transactional
    public Inspection record(long landId, InspectionRequest r) {
        AccessService.Land land = access.require(landId, Access.EDIT);
        String client = clientId(r.clientId(), true);
        Inspection known = db.one(Inspection.class, INSPECTION + "WHERE i.client_id = ? AND i.file_id = ? AND i.feature_index = ?", client, land.fileId(), land.featureIndex()).orElse(null);
        if (known != null) {
            return known; // sent again after a lost answer
        }
        if (r.inspectedAt() == null || r.inspectedAt().isAfter(Instant.now().plus(Duration.ofDays(1)))) {
            throw ApiException.badRequest("INVALID_DATE", "The inspection date is missing or lies in the future.");
        }
        List<Observation> seen = r.observations() == null ? List.of() : r.observations();
        if (seen.size() > 500) {
            throw ApiException.badRequest("TOO_MANY", "An inspection can have at most 500 observations.");
        }
        seen = seen.stream().map(o -> {
            if (o.latitude() != null || o.longitude() != null) {
                Text.coordinates(o.latitude() == null ? Double.NaN : o.latitude(), o.longitude() == null ? Double.NaN : o.longitude());
            }
            return new Observation(Text.required(o.text(), "observation", 1000), o.latitude(), o.longitude(), o.accuracy(), o.altitude(), o.at());
        }).toList();
        AppUser user = CurrentUser.require();
        String title = Text.required(r.title(), "title", 200);
        long id = db.insert("INSERT INTO land_inspections (client_id, file_id, feature_index, inspected_at, title, land_condition, notes, observations, "
                + "recorded_offline, created_by, created_by_name, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", client, land.fileId(), land.featureIndex(),
                r.inspectedAt(), title, r.condition() == null || r.condition().isBlank() ? null : Text.choice(Condition.class, r.condition(), "condition"),
                Text.optional(r.notes(), "notes", 4000), seen, r.recordedOffline(), user.id(), user.fullName(), Db.now());
        activity.log(land, "INSPECTION", "Recorded the inspection \"" + title + "\"");
        activity.notify(access.people(land), "INSPECTION", user.fullName() + " recorded an inspection: " + title, "intel.html#land=" + landId + "&tool=inspections");
        return db.one(Inspection.class, INSPECTION + "WHERE i.id = ?", id).orElseThrow();
    }

    /** Deletes an inspection with its photographs: only the person who recorded it, or a manager of the land. */
    @Transactional
    public void deleteInspection(long landId, long inspectionId) {
        AccessService.Land land = access.require(landId, Access.EDIT);
        Long by = db.one(Long.class, "SELECT COALESCE(created_by, 0) FROM land_inspections WHERE id = ? AND file_id = ? AND feature_index = ?",
                inspectionId, land.fileId(), land.featureIndex()).orElseThrow(() -> ApiException.notFound("There is no such inspection."));
        if (by != CurrentUser.id()) {
            access.require(landId, Access.MANAGE);
        }
        List<String> stored = db.list(String.class, "SELECT stored_name FROM land_documents WHERE inspection_id = ?", inspectionId);
        db.run("DELETE FROM land_inspections WHERE id = ?", inspectionId);
        stored.forEach(storage::delete);
        activity.log(land, "INSPECTION", "Deleted an inspection");
    }

    private static String clientId(String value, boolean required) {
        if (value == null && !required) {
            return null;
        }
        if (value == null || !value.matches("[0-9a-fA-F-]{36}")) {
            throw ApiException.badRequest("INVALID_CLIENT_ID", "clientId must be a UUID.");
        }
        return value.toLowerCase(java.util.Locale.ROOT);
    }
}
