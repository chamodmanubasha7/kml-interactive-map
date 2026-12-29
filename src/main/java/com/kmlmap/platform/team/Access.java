package com.kmlmap.platform.team;

/**
 * What an account may do with a land. VIEW: read it. EDIT: also change it, add documents and inspections.
 * MANAGE: also approve changes and share it. OWNER: the account that uploaded the KML file.
 */
public enum Access {
    NONE, VIEW, EDIT, MANAGE, OWNER;

    public boolean atLeast(Access other) {
        return compareTo(other) >= 0;
    }
}
