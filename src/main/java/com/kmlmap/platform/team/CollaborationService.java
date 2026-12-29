package com.kmlmap.platform.team;

import com.kmlmap.auth.AppUser;
import com.kmlmap.auth.AuthProperties;
import com.kmlmap.auth.CurrentUser;
import com.kmlmap.auth.Tokens;
import com.kmlmap.dto.LandEditing;
import com.kmlmap.exception.ApiException;
import com.kmlmap.land.LandEditService;
import com.kmlmap.land.LandGeometry;
import com.kmlmap.platform.core.Db;
import com.kmlmap.platform.core.Text;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** What people do together on one land: comments, private links, and boundary changes that need approval. */
@Service
public class CollaborationService {

    private final Db db;
    private final AccessService access;
    private final ActivityService activity;
    private final LandEditService editing;
    private final AuthProperties auth;

    public CollaborationService(Db db, AccessService access, ActivityService activity, LandEditService editing, AuthProperties auth) {
        this.db = db;
        this.access = access;
        this.activity = activity;
        this.editing = editing;
        this.auth = auth;
    }

    // ---- Rights ----------------------------------------------------------------------------------

    /** What the signed-in account may do with the land; the pages use it to hide what would be refused. */
    public record Rights(String access, boolean canEdit, boolean canManage, boolean owner, boolean needsApproval,
                         String ownerName, List<String> projects) {
    }

    public Rights rights(long landId) {
        AccessService.Land land = access.require(landId, Access.VIEW);
        Access a = access.of(land.fileId(), land.featureIndex(), CurrentUser.id());
        return new Rights(a.name(), a.atLeast(Access.EDIT), a.atLeast(Access.MANAGE), a == Access.OWNER,
                access.needsApproval(land.fileId(), land.featureIndex(), CurrentUser.id()),
                db.one(String.class, "SELECT full_name FROM users WHERE id = ?", land.ownerId()).orElse(""),
                db.list(String.class, "SELECT p.name FROM projects p JOIN project_lands pl ON pl.project_id = p.id "
                        + "JOIN project_members m ON m.project_id = p.id AND m.user_id = ? WHERE pl.file_id = ? "
                        + "AND pl.feature_index = ? ORDER BY p.name", CurrentUser.id(), land.fileId(), land.featureIndex()));
    }

    // ---- Comments --------------------------------------------------------------------------------

    public record Comment(long id, String userName, String body, Double latitude, Double longitude, Instant createdAt, boolean mine) {
    }

    public List<Comment> comments(long landId) {
        AccessService.Land land = access.require(landId, Access.VIEW);
        return db.list(Comment.class, "SELECT id, user_name, body, latitude, longitude, created_at, "
                + "COALESCE(user_id = ?, 0) AS mine FROM land_comments WHERE file_id = ? AND feature_index = ? ORDER BY created_at, id",
                CurrentUser.id(), land.fileId(), land.featureIndex());
    }

    @Transactional
    public List<Comment> comment(long landId, String body, Double latitude, Double longitude) {
        AccessService.Land land = access.require(landId, Access.VIEW);
        AppUser user = CurrentUser.require();
        if (latitude != null && longitude != null) {
            Text.coordinates(latitude, longitude);
        }
        db.run("INSERT INTO land_comments (file_id, feature_index, user_id, user_name, body, latitude, longitude, created_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)", land.fileId(), land.featureIndex(), user.id(), user.fullName(),
                Text.required(body, "comment", 2000), longitude == null ? null : latitude, latitude == null ? null : longitude, Db.now());
        activity.notify(access.people(land), "COMMENT", user.fullName() + " commented on a land", "intel.html#land=" + landId + "&tool=discuss");
        return comments(landId);
    }

    /** People delete their own comments; the land's managers may delete any. */
    @Transactional
    public List<Comment> deleteComment(long landId, long commentId) {
        AccessService.Land land = access.require(landId, Access.VIEW);
        boolean manager = access.of(land.fileId(), land.featureIndex(), CurrentUser.id()).atLeast(Access.MANAGE);
        if (db.run("DELETE FROM land_comments WHERE id = ? AND file_id = ? AND feature_index = ? AND (? OR user_id = ?)",
                commentId, land.fileId(), land.featureIndex(), manager, CurrentUser.id()) == 0) {
            throw new ApiException(HttpStatus.FORBIDDEN, "NOT_ALLOWED", "You can only delete your own comments.");
        }
        return comments(landId);
    }

    // ---- Private links -----------------------------------------------------------------------------

    /** {@code url} is only filled in once, in the answer that creates the link: the server keeps just a hash of it. */
    public record Link(long id, String label, Instant createdAt, Instant expiresAt, boolean active, int people, String url) {
    }

    private static final String LINKS = "SELECT s.id, s.label, s.created_at, s.expires_at, s.revoked_at IS NULL AND s.expires_at > ? "
            + "AS active, (SELECT COUNT(*) FROM share_link_users u WHERE u.link_id = s.id) AS people, NULL AS url FROM share_links s ";

    public List<Link> links(long landId) {
        AccessService.Land land = access.require(landId, Access.MANAGE);
        return db.list(Link.class, LINKS + "WHERE s.file_id = ? AND s.feature_index = ? ORDER BY s.created_at DESC", Db.now(),
                land.fileId(), land.featureIndex());
    }

    @Transactional
    public Link createLink(long landId, String label, Integer days) {
        AccessService.Land land = access.require(landId, Access.MANAGE);
        int valid = days == null ? 7 : days;
        if (valid < 1 || valid > 90) {
            throw ApiException.badRequest("INVALID_DURATION", "A link can be valid for 1 to 90 days.");
        }
        String token = Tokens.newToken();
        long id = db.insert("INSERT INTO share_links (file_id, feature_index, token_hash, label, created_by, created_at, expires_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)", land.fileId(), land.featureIndex(), Tokens.sha256(token),
                Text.optional(label, "label", 120), CurrentUser.id(), Db.now(), Db.now().plus(Duration.ofDays(valid)));
        activity.log(land, "SHARE", "Made a private link, valid for " + valid + (valid == 1 ? " day" : " days"));
        Link l = db.one(Link.class, LINKS + "WHERE s.id = ?", Db.now(), id).orElseThrow();
        return new Link(l.id(), l.label(), l.createdAt(), l.expiresAt(), l.active(), l.people(), auth.link("intel.html#share=" + token));
    }

    @Transactional
    public List<Link> revokeLink(long landId, long linkId) {
        AccessService.Land land = access.require(landId, Access.MANAGE);
        if (db.run("UPDATE share_links SET revoked_at = ? WHERE id = ? AND file_id = ? AND feature_index = ? AND revoked_at IS NULL",
                Db.now(), linkId, land.fileId(), land.featureIndex()) > 0) {
            activity.log(land, "SHARE", "Switched off a private link");
        }
        return links(landId);
    }

    /** Opens a private link for the signed-in account, which can read this one land until the link ends. */
    @Transactional
    public Map<String, Object> openLink(String token) {
        record Found(long id, String fileId, int featureIndex) {
        }
        Found link = !Tokens.looksValid(token) ? null : db.one(Found.class, "SELECT id, file_id, feature_index FROM share_links "
                + "WHERE token_hash = ? AND revoked_at IS NULL AND expires_at > ?", Tokens.sha256(token), Db.now()).orElse(null);
        Long landId = link == null ? null : db.one(Long.class, "SELECT id FROM land_records WHERE file_id = ? AND feature_index = ?",
                link.fileId(), link.featureIndex()).orElse(null);
        if (landId == null) {
            throw new ApiException(HttpStatus.GONE, "LINK_INVALID", "This link was switched off or has expired. Ask for a new one.");
        }
        db.run("INSERT IGNORE INTO share_link_users (link_id, user_id, opened_at) VALUES (?, ?, ?)", link.id(), CurrentUser.id(), Db.now());
        return Map.of("landId", landId);
    }

    // ---- Proposals ---------------------------------------------------------------------------------

    public record Proposal(long id, long landId, String landName, int baseVersion, JsonNode geometry, String message, double netArea,
                           double currentArea, String status, String proposedByName, Instant createdAt, String decidedByName,
                           Instant decidedAt, String decisionNote, boolean canDecide) {
    }

    private record ProposalRow(long id, long landId, String fileId, int featureIndex, long ownerId, String landName, int baseVersion,
                               JsonNode geometry, String message, double netAreaM2, double currentArea, String status, Long proposedBy,
                               String proposedByName, Instant createdAt, String decidedByName, Instant decidedAt, String decisionNote) {
    }

    private static final String PROPOSALS = """
            SELECT p.id, l.id AS land_id, p.file_id, p.feature_index, f.owner_id,
                COALESCE(JSON_UNQUOTE(JSON_EXTRACT(e.details, '$.name')), l.name) AS land_name, p.base_version, p.geometry,
                p.message, p.net_area_m2, q.net_area_m2 AS current_area, p.status, p.proposed_by, p.proposed_by_name,
                p.created_at, p.decided_by_name, p.decided_at, p.decision_note
            FROM edit_proposals p JOIN land_records l ON l.file_id = p.file_id AND l.feature_index = p.feature_index
            JOIN land_measurements q ON q.land_id = l.id JOIN kml_files f ON f.id = p.file_id
            LEFT JOIN land_edits e ON e.file_id = p.file_id AND e.feature_index = p.feature_index """;

    private Proposal toProposal(ProposalRow r) {
        boolean decide = "PENDING".equals(r.status()) && access.of(r.fileId(), r.featureIndex(), CurrentUser.id()).atLeast(Access.MANAGE);
        return new Proposal(r.id(), r.landId(), r.landName(), r.baseVersion(), r.geometry(), r.message(), r.netAreaM2(), r.currentArea(),
                r.status(), r.proposedByName(), r.createdAt(), r.decidedByName(), r.decidedAt(), r.decisionNote(), decide);
    }

    public List<Proposal> proposals(long landId) {
        AccessService.Land land = access.require(landId, Access.VIEW);
        return db.list(ProposalRow.class, PROPOSALS + " WHERE p.file_id = ? AND p.feature_index = ? ORDER BY p.created_at DESC LIMIT 100",
                land.fileId(), land.featureIndex()).stream().map(this::toProposal).toList();
    }

    /** Open proposals the account can decide on, and its own open ones. */
    public List<Proposal> pending() {
        long user = CurrentUser.id();
        return db.list(ProposalRow.class, PROPOSALS + " WHERE p.status = 'PENDING' AND (f.owner_id = ? OR p.proposed_by = ? "
                + "OR EXISTS (SELECT 1 FROM project_lands pl JOIN project_members m ON m.project_id = pl.project_id WHERE pl.file_id = p.file_id "
                + "AND pl.feature_index = p.feature_index AND m.user_id = ? AND m.role = 'ADMIN')) ORDER BY p.created_at DESC LIMIT 200",
                user, user, user).stream().filter(r -> access.of(r.fileId(), r.featureIndex(), user) != Access.NONE).map(this::toProposal).toList();
    }

    @Transactional
    public Proposal propose(long landId, Integer baseVersion, JsonNode geometry, String message) {
        AccessService.Land land = access.require(landId, Access.EDIT);
        LandEditing.ValidationResponse check = editing.validate(landId, geometry);
        if (!check.valid()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_GEOMETRY", "The boundary was not sent: "
                    + check.problems().stream().filter(p -> "error".equals(p.severity())).map(LandEditing.Problem::message).findFirst()
                    .orElse("it is not a valid boundary."), Map.of("problems", check.problems()));
        }
        if (baseVersion == null || baseVersion != editing.geometry(landId).version()) {
            throw new ApiException(HttpStatus.CONFLICT, "VERSION_CONFLICT", "This land was changed in the meantime. Reload the page and make the change again.");
        }
        AppUser user = CurrentUser.require();
        long id = db.insert("INSERT INTO edit_proposals (file_id, feature_index, base_version, geometry, message, net_area_m2, status, "
                + "proposed_by, proposed_by_name, created_at) VALUES (?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?)", land.fileId(), land.featureIndex(),
                baseVersion, db.json().writeValueAsString(LandGeometry.toGeoJson(LandGeometry.check(geometry).shape())),
                Text.optional(message, "message", 500), check.calculated().netArea().squareMetres(), user.id(), user.fullName(), Db.now());
        activity.log(land, "PROPOSAL", "Sent a boundary change for approval");
        activity.notify(access.managers(land), "APPROVAL", user.fullName() + " sent a boundary change for approval", "intel.html#land=" + landId + "&tool=timeline");
        return toProposal(db.one(ProposalRow.class, PROPOSALS + " WHERE p.id = ?", id).orElseThrow());
    }

    /** Approving saves the boundary as a new version. A proposal made on an older version cannot be approved. */
    @Transactional
    public Proposal decide(long proposalId, boolean approve, String note) {
        ProposalRow p = db.one(ProposalRow.class, PROPOSALS + " WHERE p.id = ? FOR UPDATE", proposalId)
                .orElseThrow(() -> ApiException.notFound("There is no such proposal."));
        AccessService.Land land = access.require(p.landId(), Access.MANAGE);
        if (!"PENDING".equals(p.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "ALREADY_DECIDED", "This proposal was already decided by " + p.decidedByName() + ".");
        }
        String text = Text.optional(note, "note", 500);
        if (approve) {
            String description = "Proposed by " + p.proposedByName() + (p.message() == null ? "" : ": " + p.message());
            editing.updateGeometry(p.landId(), new LandEditing.GeometryUpdate(p.baseVersion(), p.geometry(), null,
                    description.length() > 500 ? description.substring(0, 500) : description));
        }
        db.run("UPDATE edit_proposals SET status = ?, decided_by_name = ?, decided_at = ?, decision_note = ? WHERE id = ?",
                approve ? "APPROVED" : "REJECTED", CurrentUser.require().fullName(), Db.now(), text, proposalId);
        activity.log(land, "PROPOSAL", approve ? "Approved a boundary change of " + p.proposedByName() : "Declined a boundary change of " + p.proposedByName());
        if (p.proposedBy() != null) {
            activity.notify(List.of(p.proposedBy()), "APPROVAL", CurrentUser.require().fullName() + (approve ? " approved" : " declined")
                    + " your boundary change" + (text == null ? "" : ": " + text), "intel.html#land=" + p.landId() + "&tool=timeline");
        }
        return toProposal(db.one(ProposalRow.class, PROPOSALS + " WHERE p.id = ?", proposalId).orElseThrow());
    }
}
