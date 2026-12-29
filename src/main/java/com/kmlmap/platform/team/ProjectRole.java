package com.kmlmap.platform.team;

/** The role of a member in a project, and the right it gives for the project's lands. */
public enum ProjectRole {
    VIEWER(Access.VIEW), EDITOR(Access.EDIT), ADMIN(Access.MANAGE);

    private final Access access;

    ProjectRole(Access access) {
        this.access = access;
    }

    public Access access() {
        return access;
    }
}
