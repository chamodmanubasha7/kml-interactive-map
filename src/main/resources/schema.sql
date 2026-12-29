-- =====================================================================
--  KML Interactive Map - database schema (MySQL 8.0)
--
--  Spring Boot runs this script at every start (spring.sql.init.mode).
--  Tables are created with CREATE TABLE IF NOT EXISTS, so existing tables
--  and their rows are kept. Columns added later are added by the guarded
--  ALTER statements at the end of this file, which only run when the
--  column or key is still missing. Hibernate then checks that the Java
--  entities match these tables (ddl-auto=validate).
-- =====================================================================

-- One row per application start: proves that saving and reading records
-- works and that data survives container restarts.
CREATE TABLE IF NOT EXISTS startup_records (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    started_at   DATETIME(6)  NOT NULL,
    app_version  VARCHAR(40)  NOT NULL,
    java_version VARCHAR(40)  NOT NULL,
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ---- Accounts ----------------------------------------------------------
-- password_hash: BCrypt hash; the password itself is never stored.
-- account_status: PENDING (email not verified yet), ACTIVE or DISABLED.
-- session_version: increased when every session of the account must end
-- (password changed or reset, "sign out other devices", account disabled).
CREATE TABLE IF NOT EXISTS users (
    id              BIGINT        NOT NULL AUTO_INCREMENT,
    full_name       VARCHAR(100)  NOT NULL,
    email           VARCHAR(254)  NOT NULL,
    password_hash   VARCHAR(100)  NOT NULL,
    profile_image   VARCHAR(100)  NULL,
    role            VARCHAR(20)   NOT NULL,
    account_status  VARCHAR(20)   NOT NULL,
    email_verified  BIT(1)        NOT NULL,
    session_version INT           NOT NULL DEFAULT 0,
    created_at      DATETIME(6)   NOT NULL,
    updated_at      DATETIME(6)   NOT NULL,
    last_login      DATETIME(6)   NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_users_email (email),
    KEY idx_users_status (account_status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Password reset links: only the SHA-256 hash of the token is stored.
-- A token can be used once (used_at) and expires after 15 minutes.
CREATE TABLE IF NOT EXISTS password_reset_tokens (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    user_id    BIGINT       NOT NULL,
    token_hash VARCHAR(64)  NOT NULL,
    expires_at DATETIME(6)  NOT NULL,
    used_at    DATETIME(6)  NULL,
    created_at DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_password_reset_tokens_hash (token_hash),
    KEY idx_password_reset_tokens_user (user_id, used_at),
    CONSTRAINT fk_password_reset_tokens_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Email verification links (new account, or a change of address when
-- new_email is set). Only the SHA-256 hash of the token is stored.
CREATE TABLE IF NOT EXISTS email_verification_tokens (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    user_id    BIGINT       NOT NULL,
    token_hash VARCHAR(64)  NOT NULL,
    new_email  VARCHAR(254) NULL,
    expires_at DATETIME(6)  NOT NULL,
    used_at    DATETIME(6)  NULL,
    created_at DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_email_verification_tokens_hash (token_hash),
    KEY idx_email_verification_tokens_user (user_id, used_at),
    CONSTRAINT fk_email_verification_tokens_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- "Remember me" sign-ins: the cookie holds selector:validator; only the
-- SHA-256 hash of the validator is stored. Deleted on sign-out, password
-- change or reset, and with the account.
CREATE TABLE IF NOT EXISTS remember_me_tokens (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    user_id        BIGINT       NOT NULL,
    selector       VARCHAR(24)  NOT NULL,
    validator_hash VARCHAR(64)  NOT NULL,
    expires_at     DATETIME(6)  NOT NULL,
    created_at     DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_remember_me_tokens_selector (selector),
    KEY idx_remember_me_tokens_user (user_id),
    CONSTRAINT fk_remember_me_tokens_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- One row per uploaded KML file. The file itself is kept in the upload
-- folder under the name "<id>.kml"; this row holds its description.
-- owner_id: the account that uploaded it; only that account can see,
-- change or delete it. (owner_id, sha256) is unique, so one account cannot
-- store the same file twice.
CREATE TABLE IF NOT EXISTS kml_files (
    id                 VARCHAR(36)   NOT NULL,
    owner_id           BIGINT        NOT NULL,
    original_file_name VARCHAR(255)  NOT NULL,
    document_name      VARCHAR(255)  NULL,
    size_bytes         BIGINT        NOT NULL,
    sha256             VARCHAR(64)   NOT NULL,
    feature_count      INT           NOT NULL,
    point_count        INT           NOT NULL,
    line_count         INT           NOT NULL,
    polygon_count      INT           NOT NULL,
    mixed_count        INT           NOT NULL,
    no_location_count  INT           NOT NULL,
    west               DOUBLE        NULL,
    south              DOUBLE        NULL,
    east               DOUBLE        NULL,
    north              DOUBLE        NULL,
    warnings           VARCHAR(2000) NULL,
    visible            BIT(1)        NOT NULL,
    uploaded_at        DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_kml_files_owner_sha256 (owner_id, sha256),
    KEY idx_kml_files_owner_uploaded (owner_id, uploaded_at),
    KEY idx_kml_files_uploaded_at (uploaded_at),
    CONSTRAINT fk_kml_files_owner FOREIGN KEY (owner_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- One row per placemark of a file (feature_index = its position in the file,
-- the same order in which the browser draws them). Deleting a file row
-- deletes its placemarks too (ON DELETE CASCADE).
CREATE TABLE IF NOT EXISTS kml_features (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    file_id          VARCHAR(36)   NOT NULL,
    feature_index    INT           NOT NULL,
    name             VARCHAR(255)  NULL,
    description      VARCHAR(1000) NULL,
    geometry_type    VARCHAR(10)   NOT NULL,
    part_count       INT           NOT NULL,
    coordinate_count INT           NOT NULL,
    latitude         DOUBLE        NULL,
    longitude        DOUBLE        NULL,
    west             DOUBLE        NULL,
    south            DOUBLE        NULL,
    east             DOUBLE        NULL,
    north            DOUBLE        NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_kml_features_file_index (file_id, feature_index),
    KEY idx_kml_features_name (name),
    CONSTRAINT fk_kml_features_file FOREIGN KEY (file_id) REFERENCES kml_files (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- =====================================================================
--  Land information (measured from the polygons of the KML files)
--  Everything below is derived data: the original KML file is never
--  changed. Deleting a file row deletes all of it (ON DELETE CASCADE).
-- =====================================================================

-- One row per placemark that contains a polygon. name, description and
-- attributes are copied from the KML file. A KML polygon is not a legally
-- registered boundary, and nothing here claims so.
CREATE TABLE IF NOT EXISTS land_records (
    id              BIGINT        NOT NULL AUTO_INCREMENT,
    file_id         VARCHAR(36)   NOT NULL,
    feature_index   INT           NOT NULL,
    name            VARCHAR(255)  NULL,
    property_name   VARCHAR(255)  NULL,
    description     VARCHAR(1000) NULL,
    section_count   INT           NOT NULL,
    hole_count      INT           NOT NULL,
    point_count     INT           NOT NULL,
    altitude_min    DOUBLE        NULL,
    altitude_max    DOUBLE        NULL,
    altitude_mode   VARCHAR(40)   NULL,
    attributes      MEDIUMTEXT    NULL,
    warnings        VARCHAR(2000) NULL,
    boundary_stored BIT(1)        NOT NULL,
    created_at      DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_land_records_file_index (file_id, feature_index),
    CONSTRAINT fk_land_records_file FOREIGN KEY (file_id) REFERENCES kml_files (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- The calculated values of a land record, with the method and the date of
-- the calculation. Square metres and metres on the WGS 84 ellipsoid.
CREATE TABLE IF NOT EXISTS land_measurements (
    id                 BIGINT       NOT NULL AUTO_INCREMENT,
    land_id            BIGINT       NOT NULL,
    outer_area_m2      DOUBLE       NOT NULL,
    hole_area_m2       DOUBLE       NOT NULL,
    net_area_m2        DOUBLE       NOT NULL,
    outer_perimeter_m  DOUBLE       NOT NULL,
    hole_perimeter_m   DOUBLE       NOT NULL,
    centroid_latitude  DOUBLE       NOT NULL,
    centroid_longitude DOUBLE       NOT NULL,
    centroid_inside    BIT(1)       NOT NULL,
    west               DOUBLE       NOT NULL,
    south              DOUBLE       NOT NULL,
    east               DOUBLE       NOT NULL,
    north              DOUBLE       NOT NULL,
    width_m            DOUBLE       NOT NULL,
    height_m           DOUBLE       NOT NULL,
    method             VARCHAR(255) NOT NULL,
    calculated_at      DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_land_measurements_land (land_id),
    CONSTRAINT fk_land_measurements_land FOREIGN KEY (land_id) REFERENCES land_records (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- The parts of a land record: each polygon section (ring_no 0 = outer
-- boundary) and each inner boundary (ring_no 1, 2, ... = holes).
CREATE TABLE IF NOT EXISTS land_features (
    id           BIGINT      NOT NULL AUTO_INCREMENT,
    land_id      BIGINT      NOT NULL,
    section_no   INT         NOT NULL,
    ring_no      INT         NOT NULL,
    feature_type VARCHAR(20) NOT NULL,
    point_count  INT         NOT NULL,
    area_m2      DOUBLE      NOT NULL,
    perimeter_m  DOUBLE      NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_land_features_ring (land_id, section_no, ring_no),
    CONSTRAINT fk_land_features_land FOREIGN KEY (land_id) REFERENCES land_records (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Boundary coordinates exactly as in the KML file, numbered from 1 in each
-- ring; distance and bearing lead to the next point (the last to the first).
CREATE TABLE IF NOT EXISTS land_boundary_points (
    id                 BIGINT NOT NULL AUTO_INCREMENT,
    land_id            BIGINT NOT NULL,
    section_no         INT    NOT NULL,
    ring_no            INT    NOT NULL,
    point_no           INT    NOT NULL,
    latitude           DOUBLE NOT NULL,
    longitude          DOUBLE NOT NULL,
    altitude           DOUBLE NULL,
    distance_to_next_m DOUBLE NOT NULL,
    bearing_to_next    DOUBLE NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_land_boundary_points (land_id, section_no, ring_no, point_no),
    CONSTRAINT fk_land_boundary_points_land FOREIGN KEY (land_id) REFERENCES land_records (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Where information came from and when: one row per analysed KML file
-- (source_type KML_FILE, land_id NULL) and one per land and distance that was
-- looked up in OpenStreetMap (source_type OPENSTREETMAP).
CREATE TABLE IF NOT EXISTS land_data_sources (
    id           BIGINT        NOT NULL AUTO_INCREMENT,
    file_id      VARCHAR(36)   NOT NULL,
    land_id      BIGINT        NULL,
    source_type  VARCHAR(20)   NOT NULL,
    source_name  VARCHAR(255)  NOT NULL,
    source_url   VARCHAR(500)  NULL,
    licence      VARCHAR(255)  NULL,
    radius_m     INT           NULL,
    record_count INT           NOT NULL,
    data_date    DATETIME(6)   NULL,
    retrieved_at DATETIME(6)   NOT NULL,
    method       VARCHAR(255)  NULL,
    details      MEDIUMTEXT    NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_land_data_sources (land_id, source_type, radius_m),
    KEY idx_land_data_sources_file (file_id, source_type),
    CONSTRAINT fk_land_data_sources_file FOREIGN KEY (file_id) REFERENCES kml_files (id) ON DELETE CASCADE,
    CONSTRAINT fk_land_data_sources_land FOREIGN KEY (land_id) REFERENCES land_records (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Mapped features around a land record, from the data source in source_id.
CREATE TABLE IF NOT EXISTS land_nearby_features (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    land_id    BIGINT       NOT NULL,
    source_id  BIGINT       NOT NULL,
    category   VARCHAR(20)  NOT NULL,
    name       VARCHAR(255) NULL,
    kind       VARCHAR(120) NOT NULL,
    osm_type   VARCHAR(10)  NOT NULL,
    osm_id     BIGINT       NOT NULL,
    distance_m DOUBLE       NOT NULL,
    direction  VARCHAR(3)   NULL,
    relation   VARCHAR(10)  NOT NULL,
    latitude   DOUBLE       NOT NULL,
    longitude  DOUBLE       NOT NULL,
    tags       MEDIUMTEXT   NULL,
    geometry   MEDIUMTEXT   NULL,
    PRIMARY KEY (id),
    KEY idx_land_nearby_features_source (source_id, category, distance_m),
    KEY idx_land_nearby_features_land (land_id),
    CONSTRAINT fk_land_nearby_features_land FOREIGN KEY (land_id) REFERENCES land_records (id) ON DELETE CASCADE,
    CONSTRAINT fk_land_nearby_features_source FOREIGN KEY (source_id) REFERENCES land_data_sources (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- =====================================================================
--  Land editing (user-entered details and edited boundaries)
--  The uploaded KML file is never changed. Edits are kept per placemark
--  (file_id + feature_index), not per land_records.id: land records are
--  derived data that a new analysis may rebuild, and the analysis then
--  applies the latest edit again. Geometries are GeoJSON (RFC 7946)
--  Polygon or MultiPolygon objects in JSON columns.
-- =====================================================================

-- The current state of an edited land: its latest version.
CREATE TABLE IF NOT EXISTS land_edits (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    file_id          VARCHAR(36)   NOT NULL,
    feature_index    INT           NOT NULL,
    current_version  INT           NOT NULL,
    details          JSON          NOT NULL,
    geometry         JSON          NOT NULL,
    geometry_edited  BIT(1)        NOT NULL,
    updated_at       DATETIME(6)   NOT NULL,
    updated_by       BIGINT        NULL,
    updated_by_name  VARCHAR(100)  NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_land_edits_placemark (file_id, feature_index),
    CONSTRAINT fk_land_edits_file FOREIGN KEY (file_id) REFERENCES kml_files (id) ON DELETE CASCADE,
    CONSTRAINT fk_land_edits_user FOREIGN KEY (updated_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Every saved version; rows are only ever added, never changed. Version 1
-- is the land exactly as in the KML file, recorded when it is first edited.
-- change_type: ORIGINAL, DETAILS, GEOMETRY, DETAILS_AND_GEOMETRY or RESTORE.
CREATE TABLE IF NOT EXISTS land_versions (
    id                 BIGINT        NOT NULL AUTO_INCREMENT,
    file_id            VARCHAR(36)   NOT NULL,
    feature_index      INT           NOT NULL,
    version_no         INT           NOT NULL,
    change_type        VARCHAR(30)   NOT NULL,
    change_description VARCHAR(500)  NULL,
    restored_from      INT           NULL,
    details            JSON          NOT NULL,
    geometry           JSON          NOT NULL,
    previous_geometry  JSON          NULL,
    net_area_m2        DOUBLE        NOT NULL,
    perimeter_m        DOUBLE        NOT NULL,
    point_count        INT           NOT NULL,
    section_count      INT           NOT NULL,
    hole_count         INT           NOT NULL,
    modified_by        BIGINT        NULL,
    modified_by_name   VARCHAR(100)  NULL,
    created_at         DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_land_versions_no (file_id, feature_index, version_no),
    CONSTRAINT fk_land_versions_file FOREIGN KEY (file_id) REFERENCES kml_files (id) ON DELETE CASCADE,
    CONSTRAINT fk_land_versions_user FOREIGN KEY (modified_by) REFERENCES users (id) ON DELETE SET NULL
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ---- Upgrading a database made before accounts existed --------------------
-- Each step checks information_schema and only changes what is missing, so
-- running this script again changes nothing. Files uploaded before accounts
-- existed have no owner (owner_id NULL): no account can see them.
SET @has_owner := (SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'kml_files' AND column_name = 'owner_id');
SET @sql := IF(@has_owner = 0,
    'ALTER TABLE kml_files ADD COLUMN owner_id BIGINT NULL AFTER id, ADD KEY idx_kml_files_owner_uploaded (owner_id, uploaded_at)',
    'DO 0');
PREPARE step FROM @sql;
EXECUTE step;
DEALLOCATE PREPARE step;

SET @has_fk := (SELECT COUNT(*) FROM information_schema.table_constraints
    WHERE table_schema = DATABASE() AND table_name = 'kml_files' AND constraint_name = 'fk_kml_files_owner');
SET @sql := IF(@has_fk = 0,
    'ALTER TABLE kml_files ADD CONSTRAINT fk_kml_files_owner FOREIGN KEY (owner_id) REFERENCES users (id) ON DELETE CASCADE',
    'DO 0');
PREPARE step FROM @sql;
EXECUTE step;
DEALLOCATE PREPARE step;

-- The same content may now be uploaded by different accounts.
SET @has_owner_sha := (SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'kml_files' AND index_name = 'uk_kml_files_owner_sha256');
SET @sql := IF(@has_owner_sha = 0,
    'ALTER TABLE kml_files ADD UNIQUE KEY uk_kml_files_owner_sha256 (owner_id, sha256)',
    'DO 0');
PREPARE step FROM @sql;
EXECUTE step;
DEALLOCATE PREPARE step;

SET @has_old_sha := (SELECT COUNT(*) FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'kml_files' AND index_name = 'uk_kml_files_sha256');
SET @sql := IF(@has_old_sha > 0, 'ALTER TABLE kml_files DROP INDEX uk_kml_files_sha256', 'DO 0');
PREPARE step FROM @sql;
EXECUTE step;
DEALLOCATE PREPARE step;

-- Once no file without an owner is left, owner_id becomes required.
SET @owner_nullable := (SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'kml_files' AND column_name = 'owner_id' AND is_nullable = 'YES');
SET @ownerless := (SELECT COUNT(*) FROM kml_files WHERE owner_id IS NULL);
SET @sql := IF(@owner_nullable > 0 AND @ownerless = 0,
    'ALTER TABLE kml_files MODIFY owner_id BIGINT NOT NULL',
    'DO 0');
PREPARE step FROM @sql;
EXECUTE step;
DEALLOCATE PREPARE step;
