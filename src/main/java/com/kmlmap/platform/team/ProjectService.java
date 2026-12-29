package com.kmlmap.platform.team;

import com.kmlmap.auth.AppUser;
import com.kmlmap.auth.AuthProperties;
import com.kmlmap.auth.CurrentUser;
import com.kmlmap.auth.RateLimiter;
import com.kmlmap.auth.Tokens;
import com.kmlmap.exception.ApiException;
import com.kmlmap.mail.EmailTemplates;
import com.kmlmap.mail.MailService;
import com.kmlmap.platform.core.Db;
import com.kmlmap.platform.core.Text;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

/**
 * Projects: lands that several accounts work on. The person who makes a project is its administrator. A land can
 * only be added by the owner of its KML file, and the owner can take it out again at any time.
 */
@Service
public class ProjectService {

    private static final Duration INVITATION_VALID = Duration.ofDays(7);

    private final Db db;
    private final ActivityService activity;
    private final MailService mail;
    private final EmailTemplates templates;
    private final AuthProperties auth;
    private final AccessService access;
    private final RateLimiter invitations = new RateLimiter("invitations", 30, Duration.ofHours(1));

    public ProjectService(Db db, ActivityService activity, MailService mail, EmailTemplates templates,
                          AuthProperties auth, AccessService access) {
        this.db = db;
        this.activity = activity;
        this.mail = mail;
        this.templates = templates;
        this.auth = auth;
        this.access = access;
    }

    public record Summary(long id, String name, String description, boolean approvalRequired, String role, boolean owned,
                          int members, int lands, double netArea, int pending, Instant createdAt) {
    }

    public record Member(long userId, String name, String email, String role, boolean owner, Instant joinedAt) {
    }

    public record Invitation(long id, String email, String role, String invitedBy, Instant createdAt, Instant expiresAt) {
    }

    public record ProjectLand(long id, String name, String fileName, double netArea, Long assigneeId, String assignee,
                              String ownerName, boolean mine) {
    }

    public record Detail(Summary project, List<Member> members, List<Invitation> invitations, List<ProjectLand> lands,
                         List<ActivityService.Entry> activity) {
    }

    public record Invited(boolean emailSent, String message) {
    }

    private record Row(long id, long ownerId, String name, String role) {
    }

    private static final String SUMMARY = """
            SELECT p.id, p.name, p.description, p.approval_required, m.role, p.owner_id = m.user_id AS owned,
                (SELECT COUNT(*) FROM project_members x WHERE x.project_id = p.id) AS members,
                (SELECT COUNT(*) FROM project_lands x JOIN land_records r ON r.file_id = x.file_id
                    AND r.feature_index = x.feature_index WHERE x.project_id = p.id) AS lands,
                (SELECT COALESCE(SUM(q.net_area_m2), 0) FROM project_lands x JOIN land_records r ON r.file_id = x.file_id
                    AND r.feature_index = x.feature_index JOIN land_measurements q ON q.land_id = r.id
                    WHERE x.project_id = p.id) AS net_area,
                (SELECT COUNT(*) FROM project_lands x JOIN edit_proposals e ON e.file_id = x.file_id
                    AND e.feature_index = x.feature_index AND e.status = 'PENDING' WHERE x.project_id = p.id) AS pending,
                p.created_at
            FROM projects p JOIN project_members m ON m.project_id = p.id WHERE m.user_id = ?""";

    public List<Summary> list() {
        return db.list(Summary.class, SUMMARY + " ORDER BY p.created_at DESC", CurrentUser.id());
    }

    private Row member(long projectId, ProjectRole needed) {
        Row row = db.one(Row.class, "SELECT p.id, p.owner_id, p.name, m.role FROM projects p JOIN project_members m "
                + "ON m.project_id = p.id WHERE p.id = ? AND m.user_id = ?", projectId, CurrentUser.id())
                .orElseThrow(() -> ApiException.notFound("There is no project with the number " + projectId + "."));
        if (ProjectRole.valueOf(row.role()).compareTo(needed) < 0) {
            throw new ApiException(HttpStatus.FORBIDDEN, "NOT_ALLOWED", "Only an administrator of the project can do this.");
        }
        return row;
    }

    public Detail get(long id) {
        Row p = member(id, ProjectRole.VIEWER);
        boolean admin = ProjectRole.valueOf(p.role()) == ProjectRole.ADMIN;
        Summary summary = db.one(Summary.class, SUMMARY + " AND p.id = ?", CurrentUser.id(), id).orElseThrow();
        List<Member> members = db.list(Member.class, "SELECT u.id AS user_id, u.full_name AS name, u.email, m.role, "
                + "u.id = p.owner_id AS owner, m.joined_at FROM project_members m JOIN users u ON u.id = m.user_id "
                + "JOIN projects p ON p.id = m.project_id WHERE p.id = ? ORDER BY m.joined_at", id);
        List<Invitation> open = admin ? db.list(Invitation.class, "SELECT id, email, role, invited_by, created_at, expires_at "
                + "FROM project_invitations WHERE project_id = ? AND accepted_at IS NULL ORDER BY created_at DESC", id) : List.of();
        List<ProjectLand> lands = db.list(ProjectLand.class, """
                SELECT l.id, COALESCE(JSON_UNQUOTE(JSON_EXTRACT(e.details, '$.name')), l.name) AS name,
                    f.original_file_name AS file_name, q.net_area_m2 AS net_area, pl.assignee_id, a.full_name AS assignee,
                    o.full_name AS owner_name, f.owner_id = ? AS mine
                FROM project_lands pl JOIN land_records l ON l.file_id = pl.file_id AND l.feature_index = pl.feature_index
                JOIN land_measurements q ON q.land_id = l.id JOIN kml_files f ON f.id = l.file_id
                JOIN users o ON o.id = f.owner_id LEFT JOIN users a ON a.id = pl.assignee_id
                LEFT JOIN land_edits e ON e.file_id = l.file_id AND e.feature_index = l.feature_index
                WHERE pl.project_id = ? ORDER BY pl.added_at, l.id""", CurrentUser.id(), id);
        return new Detail(summary, members, open, lands, activity.ofProject(id, 30));
    }

    @Transactional
    public Detail create(String name, String description, boolean approvalRequired) {
        AppUser user = CurrentUser.require();
        long id = db.insert("INSERT INTO projects (owner_id, name, description, approval_required, created_at) VALUES (?, ?, ?, ?, ?)",
                user.id(), Text.required(name, "name", 120), Text.optional(description, "description", 1000), approvalRequired, Db.now());
        db.run("INSERT INTO project_members (project_id, user_id, role, joined_at) VALUES (?, ?, 'ADMIN', ?)", id, user.id(), Db.now());
        activity.logProject(id, user.id(), "PROJECT", "Created the project");
        return get(id);
    }

    @Transactional
    public Detail update(long id, String name, String description, boolean approvalRequired) {
        Row p = member(id, ProjectRole.ADMIN);
        db.run("UPDATE projects SET name = ?, description = ?, approval_required = ? WHERE id = ?",
                Text.required(name, "name", 120), Text.optional(description, "description", 1000), approvalRequired, id);
        activity.logProject(id, p.ownerId(), "PROJECT", "Changed the project settings; boundary changes "
                + (approvalRequired ? "need approval" : "are saved directly"));
        return get(id);
    }

    /** Deletes the project, never its lands: they stay in their owners' accounts. */
    @Transactional
    public void delete(long id) {
        Row p = member(id, ProjectRole.ADMIN);
        if (p.ownerId() != CurrentUser.id()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "NOT_ALLOWED", "Only the person who made the project can delete it.");
        }
        db.run("DELETE FROM projects WHERE id = ?", id);
    }

    // ---- Lands -----------------------------------------------------------------------------------

    @Transactional
    public Detail addLands(long id, List<Long> landIds) {
        Row p = member(id, ProjectRole.EDITOR);
        if (landIds == null || landIds.isEmpty() || landIds.size() > 500) {
            throw ApiException.badRequest("INVALID_LANDS", "Choose between 1 and 500 land records.");
        }
        int added = 0;
        for (long landId : landIds.stream().distinct().toList()) {
            AccessService.Land land = access.require(landId, Access.OWNER);
            added += db.run("INSERT IGNORE INTO project_lands (project_id, file_id, feature_index, added_at) VALUES (?, ?, ?, ?)",
                    id, land.fileId(), land.featureIndex(), Db.now());
        }
        if (added > 0) {
            activity.logProject(id, p.ownerId(), "PROJECT", "Added " + added + (added == 1 ? " land" : " lands"));
            activity.notify(memberIds(id), "PROJECT", CurrentUser.require().fullName() + " added " + added
                    + (added == 1 ? " land" : " lands") + " to " + p.name(), "projects.html#project=" + id);
        }
        return get(id);
    }

    @Transactional
    public Detail removeLand(long id, long landId) {
        Row p = member(id, ProjectRole.VIEWER);
        AccessService.Land land = access.require(landId, Access.VIEW);
        if (land.ownerId() != CurrentUser.id() && ProjectRole.valueOf(p.role()) != ProjectRole.ADMIN) {
            throw new ApiException(HttpStatus.FORBIDDEN, "NOT_ALLOWED", "Only the land's owner or a project administrator can remove it.");
        }
        if (db.run("DELETE FROM project_lands WHERE project_id = ? AND file_id = ? AND feature_index = ?", id, land.fileId(),
                land.featureIndex()) > 0) {
            activity.logProject(id, p.ownerId(), "PROJECT", "Removed a land from the project");
        }
        return get(id);
    }

    @Transactional
    public Detail assign(long id, long landId, Long userId) {
        Row p = member(id, ProjectRole.ADMIN);
        AccessService.Land land = access.require(landId, Access.VIEW);
        if (userId != null && !memberIds(id).contains(userId)) {
            throw ApiException.badRequest("NOT_A_MEMBER", "Only a member of the project can be assigned.");
        }
        if (db.run("UPDATE project_lands SET assignee_id = ? WHERE project_id = ? AND file_id = ? AND feature_index = ?",
                userId, id, land.fileId(), land.featureIndex()) == 0) {
            throw ApiException.notFound("This land is not in the project.");
        }
        if (userId != null) {
            activity.notify(List.of(userId), "ASSIGNED", CurrentUser.require().fullName() + " assigned a land to you in "
                    + p.name(), "intel.html#land=" + landId);
        }
        return get(id);
    }

    private List<Long> memberIds(long id) {
        return db.list(Long.class, "SELECT user_id FROM project_members WHERE project_id = ?", id);
    }

    // ---- Members and invitations -------------------------------------------------------------------

    @Transactional
    public Detail changeRole(long id, long userId, String role) {
        Row p = member(id, ProjectRole.ADMIN);
        ProjectRole r = Text.choice(ProjectRole.class, role, "role");
        if (userId == p.ownerId()) {
            throw ApiException.badRequest("PROJECT_OWNER", "The person who made the project stays its administrator.");
        }
        db.run("UPDATE project_members SET role = ? WHERE project_id = ? AND user_id = ?", r, id, userId);
        activity.logProject(id, p.ownerId(), "MEMBER", "Changed a member's role to " + r.name().toLowerCase(Locale.ROOT));
        return get(id);
    }

    /** An administrator removes a member, or a member leaves. The member's own lands leave the project too. */
    @Transactional
    public void removeMember(long id, long userId) {
        boolean leaving = userId == CurrentUser.id();
        Row p = member(id, leaving ? ProjectRole.VIEWER : ProjectRole.ADMIN);
        if (userId == p.ownerId()) {
            throw ApiException.badRequest("PROJECT_OWNER", "The person who made the project cannot leave it; delete the project instead.");
        }
        db.run("DELETE pl FROM project_lands pl JOIN kml_files f ON f.id = pl.file_id WHERE pl.project_id = ? AND f.owner_id = ?", id, userId);
        db.run("UPDATE project_lands SET assignee_id = NULL WHERE project_id = ? AND assignee_id = ?", id, userId);
        db.run("DELETE FROM project_members WHERE project_id = ? AND user_id = ?", id, userId);
        activity.logProject(id, p.ownerId(), "MEMBER", leaving ? "Left the project" : "Removed a member");
    }

    /** Sends an invitation by email. The answer never says whether the address has an account. */
    public Invited invite(long id, String address, String role) {
        Row p = member(id, ProjectRole.ADMIN);
        ProjectRole r = Text.choice(ProjectRole.class, role, "role");
        String email = Text.required(address, "email", 254).toLowerCase(Locale.ROOT);
        if (!email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) {
            throw ApiException.badRequest("INVALID_EMAIL", "This is not an email address.");
        }
        if (db.count("SELECT COUNT(*) FROM project_members m JOIN users u ON u.id = m.user_id WHERE m.project_id = ? AND u.email = ?", id, email) > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "ALREADY_MEMBER", "This person is already in the project.");
        }
        mail.requireConfigured();
        invitations.acquire("u" + CurrentUser.id());
        AppUser user = CurrentUser.require();
        String token = Tokens.newToken();
        db.run("DELETE FROM project_invitations WHERE project_id = ? AND email = ? AND accepted_at IS NULL", id, email);
        db.run("INSERT INTO project_invitations (project_id, email, role, token_hash, invited_by, created_at, expires_at) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)", id, email, r, Tokens.sha256(token), user.fullName(), Db.now(), Db.now().plus(INVITATION_VALID));
        activity.logProject(id, p.ownerId(), "MEMBER", "Invited a person as " + r.name().toLowerCase(Locale.ROOT));
        try {
            mail.send(templates.projectInvitation(user.fullName(), p.name(), r.name().toLowerCase(Locale.ROOT),
                    auth.baseUrl() + "/projects.html#invitation=" + token, INVITATION_VALID), email);
            return new Invited(true, "The invitation was sent. It is valid for 7 days.");
        } catch (ApiException e) {
            return new Invited(false, "The invitation was saved, but the email could not be sent: " + e.getMessage());
        }
    }

    @Transactional
    public void withdraw(long id, long invitationId) {
        member(id, ProjectRole.ADMIN);
        db.run("DELETE FROM project_invitations WHERE id = ? AND project_id = ? AND accepted_at IS NULL", invitationId, id);
    }

    /** Joins the project. The invitation only works for the account with the invited email address. */
    @Transactional
    public Detail accept(String token) {
        record Open(long id, long projectId, String email, String role, Instant expiresAt, String name, long ownerId) {
        }
        AppUser user = CurrentUser.require();
        Open i = !Tokens.looksValid(token) ? null : db.one(Open.class, "SELECT i.id, i.project_id, i.email, i.role, i.expires_at, p.name, "
                + "p.owner_id FROM project_invitations i JOIN projects p ON p.id = i.project_id WHERE i.token_hash = ? "
                + "AND i.accepted_at IS NULL", Tokens.sha256(token)).orElse(null);
        if (i == null || i.expiresAt().isBefore(Instant.now())) {
            throw new ApiException(HttpStatus.GONE, "INVITATION_INVALID", "This invitation was already used, was withdrawn or has expired.");
        }
        if (!i.email().equalsIgnoreCase(user.email())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "OTHER_ACCOUNT", "This invitation was sent to another email address. "
                    + "Log in with the account that has that address.");
        }
        db.run("INSERT IGNORE INTO project_members (project_id, user_id, role, joined_at) VALUES (?, ?, ?, ?)", i.projectId(), user.id(), i.role(), Db.now());
        db.run("UPDATE project_invitations SET accepted_at = ? WHERE id = ?", Db.now(), i.id());
        activity.logProject(i.projectId(), i.ownerId(), "MEMBER", "Joined the project");
        activity.notify(List.of(i.ownerId()), "MEMBER", user.fullName() + " joined " + i.name(), "projects.html#project=" + i.projectId());
        return get(i.projectId());
    }
}
