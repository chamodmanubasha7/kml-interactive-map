package com.kmlmap.platform.workspace;

import com.kmlmap.auth.CurrentUser;
import com.kmlmap.exception.ApiException;
import com.kmlmap.platform.core.Db;
import com.kmlmap.platform.core.GeoJson;
import com.kmlmap.platform.core.Text;
import com.kmlmap.platform.team.Access;
import com.kmlmap.platform.team.AccessService;
import org.locationtech.jts.geom.Geometry;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;

/** What an account keeps for itself: map views, annotations, saved searches and bookmarked lands. */
@Service
public class WorkspaceService {

    private static final int MAX = 500;

    private final Db db;
    private final AccessService access;

    public WorkspaceService(Db db, AccessService access) {
        this.db = db;
        this.access = access;
    }

    public record View(Long id, String name, double latitude, double longitude, double zoom, JsonNode layers, Instant createdAt) {
    }

    public record Annotation(Long id, String title, String note, String icon, String colour, JsonNode geometry, Instant createdAt) {
    }

    public record Search(Long id, String name, JsonNode filters, Instant createdAt) {
    }

    // ---- Views ---------------------------------------------------------------------------------------

    public List<View> views() {
        return db.list(View.class, "SELECT id, name, latitude, longitude, zoom, layers, created_at FROM map_views WHERE user_id = ? ORDER BY created_at DESC, id DESC", CurrentUser.id());
    }

    public List<View> addView(View v) {
        Text.coordinates(v.latitude(), v.longitude());
        if (!(v.zoom() >= 0 && v.zoom() <= 24)) {
            throw ApiException.badRequest("INVALID_ZOOM", "The zoom level is not valid.");
        }
        room("map_views");
        db.insert("INSERT INTO map_views (user_id, name, latitude, longitude, zoom, layers, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)", CurrentUser.id(),
                Text.required(v.name(), "name", 120), v.latitude(), v.longitude(), v.zoom(), object(v.layers()), Db.now());
        return views();
    }

    public List<View> deleteView(long id) {
        delete("map_views", id);
        return views();
    }

    // ---- Annotations ---------------------------------------------------------------------------------

    public List<Annotation> annotations() {
        return db.list(Annotation.class, "SELECT id, title, note, icon, colour, geometry, created_at FROM map_annotations WHERE user_id = ? ORDER BY created_at DESC, id DESC", CurrentUser.id());
    }

    public Annotation saveAnnotation(Annotation a, Long id) {
        Geometry g = GeoJson.read(a.geometry());
        if (g == null || g.isEmpty() || g.getNumPoints() > 2000) {
            throw ApiException.badRequest("INVALID_GEOMETRY", "The position of the note is missing or not valid.");
        }
        String colour = a.colour() == null ? "#1f7a53" : a.colour();
        String icon = a.icon() == null ? "pin" : a.icon();
        if (!colour.matches("#[0-9a-fA-F]{6}") || !icon.matches("[a-z0-9-]{1,30}")) {
            throw ApiException.badRequest("INVALID_CHOICE", "The colour or symbol is not valid.");
        }
        String title = Text.required(a.title(), "title", 200);
        String note = Text.optional(a.note(), "note", 2000);
        Long saved = id;
        if (id == null) {
            room("map_annotations");
            saved = db.insert("INSERT INTO map_annotations (user_id, title, note, icon, colour, geometry, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)", CurrentUser.id(), title, note, icon,
                    colour, a.geometry(), Db.now());
        } else if (db.run("UPDATE map_annotations SET title = ?, note = ?, icon = ?, colour = ?, geometry = ? WHERE id = ? AND user_id = ?", title, note, icon, colour, a.geometry(), id,
                CurrentUser.id()) == 0) {
            throw missing();
        }
        return db.one(Annotation.class, "SELECT id, title, note, icon, colour, geometry, created_at FROM map_annotations WHERE id = ?", saved).orElseThrow();
    }

    public void deleteAnnotation(long id) {
        delete("map_annotations", id);
    }

    // ---- Searches ------------------------------------------------------------------------------------

    public List<Search> searches() {
        return db.list(Search.class, "SELECT id, name, filters, created_at FROM saved_searches WHERE user_id = ? ORDER BY name, id", CurrentUser.id());
    }

    public List<Search> addSearch(Search s) {
        room("saved_searches");
        db.insert("INSERT INTO saved_searches (user_id, name, filters, created_at) VALUES (?, ?, ?, ?)", CurrentUser.id(), Text.required(s.name(), "name", 120), object(s.filters()), Db.now());
        return searches();
    }

    public List<Search> deleteSearch(long id) {
        delete("saved_searches", id);
        return searches();
    }

    // ---- Bookmarks -----------------------------------------------------------------------------------

    public void bookmark(long landId, boolean on) {
        AccessService.Land land = access.require(landId, Access.VIEW);
        if (on) {
            db.run("INSERT IGNORE INTO land_bookmarks (user_id, file_id, feature_index, created_at) VALUES (?, ?, ?, ?)", CurrentUser.id(), land.fileId(), land.featureIndex(), Db.now());
        } else {
            db.run("DELETE FROM land_bookmarks WHERE user_id = ? AND file_id = ? AND feature_index = ?", CurrentUser.id(), land.fileId(), land.featureIndex());
        }
    }

    // ---- Helpers -------------------------------------------------------------------------------------

    private void room(String table) {
        if (db.count("SELECT COUNT(*) FROM " + table + " WHERE user_id = ?", CurrentUser.id()) >= MAX) {
            throw ApiException.badRequest("TOO_MANY", "At most " + MAX + " can be saved. Delete some first.");
        }
    }

    private void delete(String table, long id) {
        if (db.run("DELETE FROM " + table + " WHERE id = ? AND user_id = ?", id, CurrentUser.id()) == 0) {
            throw missing();
        }
    }

    private static ApiException missing() {
        return ApiException.notFound("This entry does not exist. It may have been deleted.");
    }

    private static JsonNode object(JsonNode n) {
        if (n == null || !n.isObject() || n.toString().length() > 20_000) {
            throw ApiException.badRequest("INVALID_REQUEST", "The settings to save are missing or too large.");
        }
        return n;
    }
}
