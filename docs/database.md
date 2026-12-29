# Database

[Back to the README](../README.md)

Database `kml_map` (set by `DB_NAME` in `.env`), user `kml_app`. The 35 tables are created by
`schema.sql` and `schema-platform.sql` in `src/main/resources/` with `CREATE TABLE IF NOT EXISTS`; nothing is ever dropped or
emptied at startup. Hibernate only *validates* that the entities match the tables.

| Table | Content |
|---|---|
| `users` | one row per account: `full_name`, `email` (unique, lower case), `password_hash` (BCrypt), `profile_image`, `role` (USER/ADMIN), `account_status` (PENDING/ACTIVE/DISABLED), `email_verified`, `session_version`, `created_at`, `updated_at`, `last_login` |
| `email_verification_tokens` | verification and email-change links: `user_id` → `users.id` (ON DELETE CASCADE), `token_hash` (SHA-256, unique), `new_email`, `expires_at`, `used_at`, `created_at` |
| `password_reset_tokens` | reset links: `user_id` → `users.id` (ON DELETE CASCADE), `token_hash` (SHA-256, unique), `expires_at` (15 minutes), `used_at`, `created_at` |
| `remember_me_tokens` | "remember me" sign-ins: `user_id`, `selector`, `validator_hash` (SHA-256), `expires_at` |
| `kml_files` | one row per uploaded file: `id` (UUID = stored file name), `owner_id` → `users.id` (ON DELETE CASCADE), `original_file_name`, `document_name`, `size_bytes`, `sha256` (unique per owner), counts per kind, area (`west/south/east/north`), `warnings`, `visible`, `uploaded_at` |
| `kml_features` | one row per placemark: `file_id` → `kml_files.id` (ON DELETE CASCADE), `feature_index`, `name`, `description` (first 1000 characters), `geometry_type`, `part_count`, `coordinate_count`, `latitude/longitude`, area |
| `startup_records` | one row per application start (shows that data survives restarts) |
| `land_records` | one row per polygon placemark: `file_id` → `kml_files.id` (ON DELETE CASCADE), `feature_index`, name, description, geometry type, sections, holes, points, ExtendedData attributes (JSON), altitude |
| `land_measurements` | calculated values of a land (area, perimeter, centroid, extents, method and date); ON DELETE CASCADE |
| `land_features` | the parts of a land: each polygon section and each hole, with points, area and perimeter |
| `land_boundary_points` | each boundary point with latitude/longitude as in the file, side length and bearing to the next point |
| `land_data_sources` | which source and method produced the data of a land (KML file, calculation, OpenStreetMap lookups) |
| `land_nearby_features` | stored OpenStreetMap features around a land per search distance, with distance, direction and relation |
| `land_edits`, `land_versions` | the current state of an edited land (details and boundary as GeoJSON) and all earlier versions |

Tables of `schema-platform.sql` (also only `CREATE TABLE IF NOT EXISTS`):

| Table | Content |
|---|---|
| `projects`, `project_members`, `project_invitations`, `project_lands` | shared projects, roles, invitations (only a hash of the token), lands and who is responsible |
| `share_links`, `share_link_users` | private links (only a hash of the token) and who opened them |
| `edit_proposals` | boundary changes that wait for approval, and the decisions |
| `land_comments`, `notifications`, `activity_log` | discussion, messages, and who did what |
| `land_inspections`, `land_documents`, `survey_overlays` | field records, documents (the files are in the volume `land-documents`), placed plans with their control points |
| `land_external_data` | stored answers of outside services with source and date |
| `map_views`, `map_annotations`, `saved_searches`, `land_bookmarks` | the personal map workspace |
| `import_sources`, `export_records` | original files of imports with their SHA-256, and earlier exports |

All `land_*` rows are deleted with their KML file (`ON DELETE CASCADE`). Sessions are kept in the server's memory (a
restart signs everybody out, except "remember me"), so no session table is needed.

## Upgrading from a version without accounts

`schema.sql` adds `owner_id` to `kml_files` (and
the per-owner unique key) only when it is missing. Files uploaded before accounts existed have no
owner and are not shown to anyone; once no such file is left, `owner_id` becomes required.

## MySQL Workbench

New connection → Hostname `127.0.0.1`, Port `3309`, Username `kml_app`,
password from `.env` → default schema `kml_map`. Example queries:

```sql
SELECT id, full_name, email, role, account_status, email_verified+0 AS verified, created_at, last_login FROM users;
SELECT f.id, u.email AS owner, f.original_file_name, f.feature_count, f.visible+0 AS visible, f.uploaded_at
  FROM kml_files f JOIN users u ON u.id = f.owner_id ORDER BY f.uploaded_at;
SELECT geometry_type, COUNT(*) FROM kml_features GROUP BY geometry_type;
SELECT r.id, r.name, m.net_area_m2, m.net_area_m2 / 10000 AS hectares, m.outer_perimeter_m
  FROM land_records r JOIN land_measurements m ON m.land_id = r.id ORDER BY r.id;
```

From PowerShell, without Workbench:

```powershell
"SELECT original_file_name, feature_count, visible+0 AS visible FROM kml_files;" | docker compose exec -T db sh -c 'mysql -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" "$MYSQL_DATABASE"'
```

The original KML files are in the Docker volume `kml-interactive-map_kml-uploads`
(`/app/data/uploads` in the app container). At startup the application logs a storage check:
records without a file and files without a record are reported (nothing is deleted).
