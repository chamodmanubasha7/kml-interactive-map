package com.kmlmap.platform.team;

import com.kmlmap.auth.CurrentUser;
import com.kmlmap.exception.ApiException;
import com.kmlmap.platform.core.Db;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * The one place that decides who may open a land. Rights come from three sources: owning the KML file, being a
 * member of a project the land is in, and having opened a private link that is still valid. Every rule is a query
 * on the server's own data; nothing the browser sends can raise a right.
 */
@Service
public class AccessService {

    /** SQL: the lands an account can see, as (file_id, feature_index). Parameters: user, user, user, now. */
    public static final String VISIBLE = """
            SELECT l.file_id, l.feature_index FROM land_records l JOIN kml_files f ON f.id = l.file_id WHERE f.owner_id = ?
            UNION SELECT pl.file_id, pl.feature_index FROM project_lands pl JOIN project_members m
                ON m.project_id = pl.project_id WHERE m.user_id = ?
            UNION SELECT s.file_id, s.feature_index FROM share_links s JOIN share_link_users u ON u.link_id = s.id
                WHERE u.user_id = ? AND s.revoked_at IS NULL AND s.expires_at > ?""";

    private final Db db;

    public AccessService(Db db) {
        this.db = db;
    }

    /** A land as every new table names it, with the number it has at the moment. */
    public record Land(long id, String fileId, int featureIndex, long ownerId) {
    }

    private record Grant(String role, boolean approvalRequired) {
    }

    public Access of(String fileId, int featureIndex, long userId) {
        if (db.count("SELECT COUNT(*) FROM kml_files WHERE id = ? AND owner_id = ?", fileId, userId) > 0) {
            return Access.OWNER;
        }
        Access best = grants(fileId, featureIndex, userId).stream().map(g -> ProjectRole.valueOf(g.role()).access())
                .max(Access::compareTo).orElse(Access.NONE);
        if (best == Access.NONE && db.count("SELECT COUNT(*) FROM share_links s JOIN share_link_users u ON u.link_id = s.id "
                + "WHERE s.file_id = ? AND s.feature_index = ? AND u.user_id = ? AND s.revoked_at IS NULL AND s.expires_at > ?",
                fileId, featureIndex, userId, Db.now()) > 0) {
            return Access.VIEW;
        }
        return best;
    }

    /**
     * True when the account may only propose boundary changes: it can edit through projects, and every project
     * that lets it edit asks for approval.
     */
    public boolean needsApproval(String fileId, int featureIndex, long userId) {
        if (of(fileId, featureIndex, userId) != Access.EDIT) {
            return false;
        }
        return grants(fileId, featureIndex, userId).stream().filter(g -> ProjectRole.valueOf(g.role()) == ProjectRole.EDITOR)
                .allMatch(Grant::approvalRequired);
    }

    private List<Grant> grants(String fileId, int featureIndex, long userId) {
        return db.list(Grant.class, "SELECT m.role, p.approval_required FROM project_lands pl JOIN projects p "
                + "ON p.id = pl.project_id JOIN project_members m ON m.project_id = p.id "
                + "WHERE pl.file_id = ? AND pl.feature_index = ? AND m.user_id = ?", fileId, featureIndex, userId);
    }

    /** The land, when the signed-in account has at least this right. Without any right it does not exist (404). */
    public Land require(long landId, Access needed) {
        Land land = db.one(Land.class, "SELECT l.id, l.file_id, l.feature_index, f.owner_id FROM land_records l "
                + "JOIN kml_files f ON f.id = l.file_id WHERE l.id = ?", landId).orElseThrow(() -> missing(landId));
        check(land.fileId(), land.featureIndex(), landId, needed);
        return land;
    }

    public void check(String fileId, int featureIndex, long landId, Access needed) {
        Access has = of(fileId, featureIndex, CurrentUser.id());
        if (has == Access.NONE) {
            throw missing(landId);
        }
        if (!has.atLeast(needed)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "NOT_ALLOWED", switch (needed) {
                case EDIT -> "You can view this land, but not change it. Ask the project's owner for the editor role.";
                case MANAGE -> "Only the owner or a project administrator can do this.";
                default -> "Only the owner of the KML file can do this.";
            });
        }
    }

    public static ApiException missing(long landId) {
        return ApiException.notFound("There is no land record with the number " + landId
                + ". Its KML file may have been deleted.");
    }

    /** Everybody who manages the land: its owner and the administrators of its projects. */
    public List<Long> managers(Land land) {
        return db.list(Long.class, "SELECT ? UNION SELECT m.user_id FROM project_members m JOIN project_lands pl "
                + "ON pl.project_id = m.project_id WHERE pl.file_id = ? AND pl.feature_index = ? AND m.role = 'ADMIN'",
                land.ownerId(), land.fileId(), land.featureIndex());
    }

    /** The owner and every project member who can open the land. */
    public List<Long> people(Land land) {
        return db.list(Long.class, "SELECT ? UNION SELECT m.user_id FROM project_members m JOIN project_lands pl "
                + "ON pl.project_id = m.project_id WHERE pl.file_id = ? AND pl.feature_index = ?",
                land.ownerId(), land.fileId(), land.featureIndex());
    }
}
