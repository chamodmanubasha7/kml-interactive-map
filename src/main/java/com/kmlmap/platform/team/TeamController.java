package com.kmlmap.platform.team;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

/** Projects, members, invitations, comments, private links, approvals and notifications. */
@RestController
@RequestMapping("/api")
public class TeamController {

    private final ProjectService projects;
    private final CollaborationService together;
    private final ActivityService activity;

    public TeamController(ProjectService projects, CollaborationService together, ActivityService activity) {
        this.projects = projects;
        this.together = together;
        this.activity = activity;
    }

    public record ProjectRequest(String name, String description, boolean approvalRequired) {
    }

    public record LandsRequest(List<Long> landIds) {
    }

    public record AssignRequest(Long userId) {
    }

    public record RoleRequest(String role) {
    }

    public record InviteRequest(String email, String role) {
    }

    public record TokenRequest(String token) {
    }

    public record CommentRequest(String body, Double latitude, Double longitude) {
    }

    public record LinkRequest(String label, Integer days) {
    }

    public record ProposalRequest(Integer baseVersion, JsonNode geometry, String message) {
    }

    public record DecisionRequest(boolean approve, String note) {
    }

    @GetMapping("/projects")
    public List<ProjectService.Summary> list() {
        return projects.list();
    }

    @PostMapping("/projects")
    @ResponseStatus(HttpStatus.CREATED)
    public ProjectService.Detail create(@RequestBody ProjectRequest r) {
        return projects.create(r.name(), r.description(), r.approvalRequired());
    }

    @GetMapping("/projects/{id}")
    public ProjectService.Detail get(@PathVariable long id) {
        return projects.get(id);
    }

    @PutMapping("/projects/{id}")
    public ProjectService.Detail update(@PathVariable long id, @RequestBody ProjectRequest r) {
        return projects.update(id, r.name(), r.description(), r.approvalRequired());
    }

    @DeleteMapping("/projects/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        projects.delete(id);
    }

    @PostMapping("/projects/{id}/lands")
    public ProjectService.Detail addLands(@PathVariable long id, @RequestBody LandsRequest r) {
        return projects.addLands(id, r.landIds());
    }

    @DeleteMapping("/projects/{id}/lands/{landId}")
    public ProjectService.Detail removeLand(@PathVariable long id, @PathVariable long landId) {
        return projects.removeLand(id, landId);
    }

    @PutMapping("/projects/{id}/lands/{landId}/assignee")
    public ProjectService.Detail assign(@PathVariable long id, @PathVariable long landId, @RequestBody AssignRequest r) {
        return projects.assign(id, landId, r.userId());
    }

    @PutMapping("/projects/{id}/members/{userId}")
    public ProjectService.Detail role(@PathVariable long id, @PathVariable long userId, @RequestBody RoleRequest r) {
        return projects.changeRole(id, userId, r.role());
    }

    @DeleteMapping("/projects/{id}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMember(@PathVariable long id, @PathVariable long userId) {
        projects.removeMember(id, userId);
    }

    @PostMapping("/projects/{id}/invitations")
    public ProjectService.Invited invite(@PathVariable long id, @RequestBody InviteRequest r) {
        return projects.invite(id, r.email(), r.role());
    }

    @DeleteMapping("/projects/{id}/invitations/{invitationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void withdraw(@PathVariable long id, @PathVariable long invitationId) {
        projects.withdraw(id, invitationId);
    }

    @PostMapping("/invitations/accept")
    public ProjectService.Detail accept(@RequestBody TokenRequest r) {
        return projects.accept(r.token());
    }

    @GetMapping("/lands/{id}/rights")
    public CollaborationService.Rights rights(@PathVariable long id) {
        return together.rights(id);
    }

    @GetMapping("/lands/{id}/comments")
    public List<CollaborationService.Comment> comments(@PathVariable long id) {
        return together.comments(id);
    }

    @PostMapping("/lands/{id}/comments")
    public List<CollaborationService.Comment> comment(@PathVariable long id, @RequestBody CommentRequest r) {
        return together.comment(id, r.body(), r.latitude(), r.longitude());
    }

    @DeleteMapping("/lands/{id}/comments/{commentId}")
    public List<CollaborationService.Comment> deleteComment(@PathVariable long id, @PathVariable long commentId) {
        return together.deleteComment(id, commentId);
    }

    @GetMapping("/lands/{id}/links")
    public List<CollaborationService.Link> links(@PathVariable long id) {
        return together.links(id);
    }

    @PostMapping("/lands/{id}/links")
    public CollaborationService.Link createLink(@PathVariable long id, @RequestBody LinkRequest r) {
        return together.createLink(id, r.label(), r.days());
    }

    @DeleteMapping("/lands/{id}/links/{linkId}")
    public List<CollaborationService.Link> revokeLink(@PathVariable long id, @PathVariable long linkId) {
        return together.revokeLink(id, linkId);
    }

    @PostMapping("/links/open")
    public Map<String, Object> openLink(@RequestBody TokenRequest r) {
        return together.openLink(r.token());
    }

    @GetMapping("/lands/{id}/proposals")
    public List<CollaborationService.Proposal> proposals(@PathVariable long id) {
        return together.proposals(id);
    }

    @PostMapping("/lands/{id}/proposals")
    public CollaborationService.Proposal propose(@PathVariable long id, @RequestBody ProposalRequest r) {
        return together.propose(id, r.baseVersion(), r.geometry(), r.message());
    }

    @GetMapping("/proposals")
    public List<CollaborationService.Proposal> pending() {
        return together.pending();
    }

    @PostMapping("/proposals/{id}/decision")
    public CollaborationService.Proposal decide(@PathVariable long id, @RequestBody DecisionRequest r) {
        return together.decide(id, r.approve(), r.note());
    }

    @GetMapping("/notifications")
    public Map<String, Object> notifications() {
        return Map.of("unread", activity.unread(), "items", activity.notifications(50));
    }

    @PostMapping("/notifications/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markRead() {
        activity.markRead();
    }
}
