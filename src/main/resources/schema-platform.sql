-- =====================================================================
--  Land intelligence tables. Only CREATE TABLE IF NOT EXISTS: running this
--  again changes nothing, and no table of schema.sql is touched.
--
--  A land is named by its placemark (file_id, feature_index), like in
--  land_edits and land_versions: the number in land_records is given anew
--  when a file is analysed again. Deleting a KML file deletes its rows here.
-- =====================================================================

-- ---- Teams -----------------------------------------------------------
CREATE TABLE IF NOT EXISTS projects (
    id                BIGINT        NOT NULL AUTO_INCREMENT,
    owner_id          BIGINT        NOT NULL,
    name              VARCHAR(120)  NOT NULL,
    description       VARCHAR(1000) NULL,
    approval_required BIT(1)        NOT NULL,
    created_at        DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    KEY idx_projects_owner (owner_id),
    CONSTRAINT fk_projects_owner FOREIGN KEY (owner_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS project_members (
    project_id BIGINT      NOT NULL,
    user_id    BIGINT      NOT NULL,
    role       VARCHAR(10) NOT NULL,
    joined_at  DATETIME(6) NOT NULL,
    PRIMARY KEY (project_id, user_id),
    KEY idx_project_members_user (user_id),
    CONSTRAINT fk_project_members_project FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE CASCADE,
    CONSTRAINT fk_project_members_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- The token itself is only in the email; the database keeps its SHA-256.
CREATE TABLE IF NOT EXISTS project_invitations (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    project_id  BIGINT       NOT NULL,
    email       VARCHAR(254) NOT NULL,
    role        VARCHAR(10)  NOT NULL,
    token_hash  VARCHAR(64)  NOT NULL,
    invited_by  VARCHAR(100) NOT NULL,
    created_at  DATETIME(6)  NOT NULL,
    expires_at  DATETIME(6)  NOT NULL,
    accepted_at DATETIME(6)  NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_project_invitations_token (token_hash),
    KEY idx_project_invitations_email (email),
    CONSTRAINT fk_project_invitations_project FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS project_lands (
    project_id    BIGINT      NOT NULL,
    file_id       VARCHAR(36) NOT NULL,
    feature_index INT         NOT NULL,
    assignee_id   BIGINT      NULL,
    added_at      DATETIME(6) NOT NULL,
    PRIMARY KEY (project_id, file_id, feature_index),
    KEY idx_project_lands_land (file_id, feature_index),
    CONSTRAINT fk_project_lands_project FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE CASCADE,
    CONSTRAINT fk_project_lands_file FOREIGN KEY (file_id) REFERENCES kml_files (id) ON DELETE CASCADE,
    CONSTRAINT fk_project_lands_assignee FOREIGN KEY (assignee_id) REFERENCES users (id) ON DELETE SET NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS share_links (
    id            BIGINT      NOT NULL AUTO_INCREMENT,
    file_id       VARCHAR(36) NOT NULL,
    feature_index INT         NOT NULL,
    token_hash    VARCHAR(64) NOT NULL,
    label         VARCHAR(120) NULL,
    created_by    BIGINT      NOT NULL,
    created_at    DATETIME(6) NOT NULL,
    expires_at    DATETIME(6) NOT NULL,
    revoked_at    DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_share_links_token (token_hash),
    KEY idx_share_links_land (file_id, feature_index),
    CONSTRAINT fk_share_links_file FOREIGN KEY (file_id) REFERENCES kml_files (id) ON DELETE CASCADE,
    CONSTRAINT fk_share_links_user FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Accounts that opened a link; they can read the land while the link is valid.
CREATE TABLE IF NOT EXISTS share_link_users (
    link_id   BIGINT      NOT NULL,
    user_id   BIGINT      NOT NULL,
    opened_at DATETIME(6) NOT NULL,
    PRIMARY KEY (link_id, user_id),
    KEY idx_share_link_users_user (user_id),
    CONSTRAINT fk_share_link_users_link FOREIGN KEY (link_id) REFERENCES share_links (id) ON DELETE CASCADE,
    CONSTRAINT fk_share_link_users_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS land_comments (
    id            BIGINT        NOT NULL AUTO_INCREMENT,
    file_id       VARCHAR(36)   NOT NULL,
    feature_index INT           NOT NULL,
    user_id       BIGINT        NULL,
    user_name     VARCHAR(100)  NOT NULL,
    body          VARCHAR(2000) NOT NULL,
    latitude      DOUBLE        NULL,
    longitude     DOUBLE        NULL,
    created_at    DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    KEY idx_land_comments_land (file_id, feature_index, created_at),
    CONSTRAINT fk_land_comments_file FOREIGN KEY (file_id) REFERENCES kml_files (id) ON DELETE CASCADE,
    CONSTRAINT fk_land_comments_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE SET NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- A boundary change that waits for approval. Nothing of the land changes until then.
CREATE TABLE IF NOT EXISTS edit_proposals (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    file_id          VARCHAR(36)   NOT NULL,
    feature_index    INT           NOT NULL,
    base_version     INT           NOT NULL,
    geometry         JSON          NOT NULL,
    message          VARCHAR(500)  NULL,
    net_area_m2      DOUBLE        NOT NULL,
    status           VARCHAR(10)   NOT NULL,
    proposed_by      BIGINT        NULL,
    proposed_by_name VARCHAR(100)  NOT NULL,
    created_at       DATETIME(6)   NOT NULL,
    decided_by_name  VARCHAR(100)  NULL,
    decided_at       DATETIME(6)   NULL,
    decision_note    VARCHAR(500)  NULL,
    PRIMARY KEY (id),
    KEY idx_edit_proposals_land (file_id, feature_index, status),
    CONSTRAINT fk_edit_proposals_file FOREIGN KEY (file_id) REFERENCES kml_files (id) ON DELETE CASCADE,
    CONSTRAINT fk_edit_proposals_user FOREIGN KEY (proposed_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS notifications (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    user_id    BIGINT       NOT NULL,
    kind       VARCHAR(30)  NOT NULL,
    message    VARCHAR(500) NOT NULL,
    link       VARCHAR(300) NULL,
    created_at DATETIME(6)  NOT NULL,
    read_at    DATETIME(6)  NULL,
    PRIMARY KEY (id),
    KEY idx_notifications_user (user_id, read_at, created_at),
    CONSTRAINT fk_notifications_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Audit log. file_id has no foreign key: an entry outlives the file it is about.
CREATE TABLE IF NOT EXISTS activity_log (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    user_id       BIGINT       NULL,
    user_name     VARCHAR(100) NOT NULL,
    owner_id      BIGINT       NULL,
    project_id    BIGINT       NULL,
    file_id       VARCHAR(36)  NULL,
    feature_index INT          NULL,
    kind          VARCHAR(30)  NOT NULL,
    summary       VARCHAR(500) NOT NULL,
    created_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_activity_log_land (file_id, feature_index, created_at),
    KEY idx_activity_log_owner (owner_id, created_at),
    KEY idx_activity_log_project (project_id, created_at),
    CONSTRAINT fk_activity_log_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT fk_activity_log_owner FOREIGN KEY (owner_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_activity_log_project FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE SET NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ---- Field work and documents ----------------------------------------
-- client_id is made by the phone: a record that is sent twice is stored once.
CREATE TABLE IF NOT EXISTS land_inspections (
    id             BIGINT        NOT NULL AUTO_INCREMENT,
    client_id      VARCHAR(36)   NOT NULL,
    file_id        VARCHAR(36)   NOT NULL,
    feature_index  INT           NOT NULL,
    inspected_at   DATETIME(6)   NOT NULL,
    title          VARCHAR(200)  NOT NULL,
    land_condition VARCHAR(20)   NULL,
    notes          VARCHAR(4000) NULL,
    observations   JSON          NOT NULL,
    recorded_offline BIT(1)      NOT NULL,
    created_by     BIGINT        NULL,
    created_by_name VARCHAR(100) NOT NULL,
    created_at     DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_land_inspections_client (client_id),
    KEY idx_land_inspections_land (file_id, feature_index, inspected_at),
    CONSTRAINT fk_land_inspections_file FOREIGN KEY (file_id) REFERENCES kml_files (id) ON DELETE CASCADE,
    CONSTRAINT fk_land_inspections_user FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS land_documents (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    client_id        VARCHAR(36)  NULL,
    file_id          VARCHAR(36)  NOT NULL,
    feature_index    INT          NOT NULL,
    inspection_id    BIGINT       NULL,
    kind             VARCHAR(20)  NOT NULL,
    original_name    VARCHAR(255) NOT NULL,
    stored_name      VARCHAR(60)  NOT NULL,
    media_type       VARCHAR(60)  NOT NULL,
    size_bytes       BIGINT       NOT NULL,
    sha256           VARCHAR(64)  NOT NULL,
    page_count       INT          NOT NULL,
    uploaded_by      BIGINT       NULL,
    uploaded_by_name VARCHAR(100) NOT NULL,
    created_at       DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_land_documents_stored (stored_name),
    UNIQUE KEY uk_land_documents_client (client_id),
    KEY idx_land_documents_land (file_id, feature_index, kind),
    CONSTRAINT fk_land_documents_file FOREIGN KEY (file_id) REFERENCES kml_files (id) ON DELETE CASCADE,
    CONSTRAINT fk_land_documents_inspection FOREIGN KEY (inspection_id) REFERENCES land_inspections (id) ON DELETE CASCADE,
    CONSTRAINT fk_land_documents_user FOREIGN KEY (uploaded_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Where a survey plan lies on the map. control_points: [{x, y, latitude, longitude}], x and y as 0..1 of the page.
CREATE TABLE IF NOT EXISTS survey_overlays (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    document_id    BIGINT       NOT NULL,
    page_no        INT          NOT NULL,
    title          VARCHAR(200) NOT NULL,
    control_points JSON         NOT NULL,
    opacity        DOUBLE       NOT NULL,
    method         VARCHAR(12)  NOT NULL,
    transform      JSON         NOT NULL,
    rms_error_m    DOUBLE       NULL,
    created_by_name VARCHAR(100) NOT NULL,
    created_at     DATETIME(6)  NOT NULL,
    updated_at     DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_survey_overlays_page (document_id, page_no),
    CONSTRAINT fk_survey_overlays_document FOREIGN KEY (document_id) REFERENCES land_documents (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ---- External data ---------------------------------------------------
-- Answers of terrain and environment services for one version of a boundary.
CREATE TABLE IF NOT EXISTS land_external_data (
    id            BIGINT      NOT NULL AUTO_INCREMENT,
    file_id       VARCHAR(36) NOT NULL,
    feature_index INT         NOT NULL,
    kind          VARCHAR(20) NOT NULL,
    version_no    INT         NOT NULL,
    result        JSON        NOT NULL,
    retrieved_at  DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_land_external_data (file_id, feature_index, kind),
    CONSTRAINT fk_land_external_data_file FOREIGN KEY (file_id) REFERENCES kml_files (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ---- Map workspace ---------------------------------------------------
CREATE TABLE IF NOT EXISTS map_views (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    user_id    BIGINT       NOT NULL,
    name       VARCHAR(120) NOT NULL,
    latitude   DOUBLE       NOT NULL,
    longitude  DOUBLE       NOT NULL,
    zoom       DOUBLE       NOT NULL,
    layers     JSON         NOT NULL,
    created_at DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_map_views_user (user_id, created_at),
    CONSTRAINT fk_map_views_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS map_annotations (
    id         BIGINT        NOT NULL AUTO_INCREMENT,
    user_id    BIGINT        NOT NULL,
    title      VARCHAR(200)  NOT NULL,
    note       VARCHAR(2000) NULL,
    icon       VARCHAR(30)   NULL,
    colour     VARCHAR(7)    NOT NULL,
    geometry   JSON          NOT NULL,
    created_at DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    KEY idx_map_annotations_user (user_id),
    CONSTRAINT fk_map_annotations_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS saved_searches (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    user_id    BIGINT       NOT NULL,
    name       VARCHAR(120) NOT NULL,
    filters    JSON         NOT NULL,
    created_at DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_saved_searches_user (user_id),
    CONSTRAINT fk_saved_searches_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS land_bookmarks (
    user_id       BIGINT      NOT NULL,
    file_id       VARCHAR(36) NOT NULL,
    feature_index INT         NOT NULL,
    created_at    DATETIME(6) NOT NULL,
    PRIMARY KEY (user_id, file_id, feature_index),
    CONSTRAINT fk_land_bookmarks_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_land_bookmarks_file FOREIGN KEY (file_id) REFERENCES kml_files (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ---- Import and export -----------------------------------------------
-- The file as it was uploaded, for a KML file that was converted from another format.
CREATE TABLE IF NOT EXISTS import_sources (
    file_id       VARCHAR(36)  NOT NULL,
    format        VARCHAR(20)  NOT NULL,
    original_name VARCHAR(255) NOT NULL,
    stored_name   VARCHAR(60)  NOT NULL,
    size_bytes    BIGINT       NOT NULL,
    sha256        VARCHAR(64)  NOT NULL,
    report        JSON         NOT NULL,
    imported_at   DATETIME(6)  NOT NULL,
    PRIMARY KEY (file_id),
    KEY idx_import_sources_sha (sha256),
    CONSTRAINT fk_import_sources_file FOREIGN KEY (file_id) REFERENCES kml_files (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS export_records (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    user_id    BIGINT       NOT NULL,
    format     VARCHAR(20)  NOT NULL,
    land_count INT          NOT NULL,
    file_name  VARCHAR(255) NOT NULL,
    created_at DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY idx_export_records_user (user_id, created_at),
    CONSTRAINT fk_export_records_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
