# KML Interactive Map

A land information platform built around **KML files**. Upload a file, see its parcels on satellite and street maps,
measure and edit them, study what surrounds them, and work on them with other people.

![The homepage: a valley drawn in 3D from elevation data](docs/images/home.webp)

**What it does**

- **Measures land** on the WGS 84 ellipsoid: acres, hectares, perches, perimeter and every boundary point.
- **Edits boundaries** on the map. Every change is a new version; the original file is never altered.
- **Reads** KML, KMZ, GeoJSON, GPX, CSV, Shapefile and GeoPackage, and exports the same formats.
- **Shows the surroundings:** neighbouring parcels, overlaps, roads, heights, protected areas and water, each with its source and limits.
- **Compares** satellite pictures of different years and lays survey plans over the map.
- **Records inspections** in the field, also without a connection.
- **Shares lands** in projects with roles, comments and approval of boundary changes.
- **Creates PDF reports** from the parts you choose.

| Land intelligence | Dashboard |
|---|---|
| ![Measurements of the sample parcel beside its boundary on the satellite map](docs/images/land-intelligence.webp) | ![Totals and a map of all land records](docs/images/dashboard.webp) |

Imagery in the pictures: Esri, Vantor, Earthstar Geographics, and the GIS User Community. Homepage: U.S. Geological Survey.

> Measurements are calculated from map data. They do not replace a licensed survey and do not show who owns land.

Every person has their own **account**; files and land records are private until their owner shares them. Everything is kept
in a **MySQL** database and survives a restart.

**Built with**

- **Backend:** Java 21, Spring Boot 4.2, Spring Web MVC, Spring Security 7, Spring Data JPA / Hibernate 7, Jakarta Bean Validation, JavaMailSender (SMTP), Maven Wrapper
- **Database:** MySQL 8.0 (Connector/J)
- **Frontend:** HTML5, CSS3, JavaScript (ES modules), Bootstrap 5.3, Bootstrap Icons, GSAP with ScrollTrigger (homepage scroll scenes only), and WebGL 2 without a library for the 3D valley that opens the homepage
- **Mapping:** Leaflet 1.9.4, OpenStreetMap tiles, toGeoJSON 7.1.4, GeoJSON, Leaflet.markercluster 1.5.3
- **Geography on the server:** GeographicLib (geodesic measurements), JTS 1.20 (shape operations), Proj4J 1.5 with EPSG data (coordinate systems), PDFBox 3 (plans and reports), SQLite JDBC (GeoPackage)
- **Run:** Docker + Docker Compose (app container + MySQL container + Mailpit, a local test inbox for the account emails)
- **API docs:** OpenAPI / Swagger UI (springdoc), Postman collection in `postman/`

No PHP, no CodeIgniter, no Google Maps. All libraries are served by the application itself (no CDN).

---

## 1. Quick start (Windows PowerShell)

You only need **Docker Desktop**. Java and Maven are not needed on your computer: the Docker
build compiles and tests the application inside a container.

```powershell
cd KML-Interactive-Map   # the folder of the project

# First time only: create your settings file and set two passwords in it
Copy-Item .env.example .env
notepad .env          # set DB_PASSWORD and DB_ROOT_PASSWORD, save, close

# Build and start (the first build downloads libraries and takes a few minutes)
docker compose up -d --build

# Wait until both containers are "healthy"
docker compose ps
```

Open the website: **http://localhost:8090**, choose **Create account**, then open the
verification link in the test inbox at **http://localhost:8025** and sign in.

| What | Address |
|---|---|
| Website | http://localhost:8090 |
| API documentation (Swagger UI) | http://localhost:8090/swagger-ui.html |
| Health check | http://localhost:8090/api/health |
| Test inbox (every email the site sends) | http://localhost:8025 |
| MySQL (Workbench) | host `127.0.0.1`, port `3309`, user `kml_app`, the password from `.env` |

Try it with the sample files in `samples/` (real coordinates of well-known places).

---

## 2. Features

**Pages** (`css/tokens.css` has the colours, type and spacing, `css/base.css` the page frame, `css/components.css`
buttons, forms, tables and dialogs, and `css/pages/` one file per kind of page; pictures and licences are in `CREDITS.md`)

| Page | Address | Content |
|---|---|---|
| Home | `/` | introduction with a labelled sample parcel (a static picture, never in the database) |
| Dashboard | `/dashboard.html` | totals from the database, a map of your land records, recent changes |
| Map Viewer | `/map.html` | the interactive map with files, locations, styles, search and the land panel (`?panel=lands`, `?file=<id>`, `#land=<id>`) |
| KML Files | `/files.html` | upload by drag and drop, the file library (show/hide, download, delete) |
| Land Analysis | `/land.html` | one land record: overview, measurements, boundary, surroundings, KML information, editing history (`#land=<id>&section=history`) |
| Edit land | `/land-edit.html` | boundary and details (`#land=<id>&mode=boundary`) |
| Land intelligence | `/intel.html` | one land in eleven tools: overview, neighbours, roads, terrain, nature, plans, shapes, inspections, timeline, discussion, questions (`#land=<id>&tool=terrain`) |
| Portfolio | `/portfolio.html` | totals, search, filters, map selection, saved searches, boundary check and export of many lands |
| Projects | `/projects.html` | shared projects, roles, invitations, approvals, notifications |
| Compare pictures | `/compare.html` | two maps with a slider, side by side or faded; satellite releases since 2014 |
| Field inspection | `/field.html` | inspections on the phone, also without a connection |
| Report designer | `/report.html` | choose the parts of a PDF report, with preview |
| About | `/about.html` | how to use the map, data sources, credits |
| Sign in | `/login.html` | email, password, "remember me", forgot password (`?next=` returns to the page you wanted) |
| Create account | `/register.html` | name, email, password with strength meter, terms of use |
| Forgot / reset password | `/forgot-password.html`, `/reset-password.html` | reset link by email |
| Verify email | `/verify-email.html` | opened from the verification email |
| Profile | `/profile.html` | picture, name, email (change with confirmation), role, status, dates |
| Account settings | `/settings.html` | email verification, password, sign out other devices, delete account |
| Terms of use | `/terms.html` | the rules of the site |

Home, About, Terms and the account pages are public. All other pages need a signed-in account (otherwise the server redirects to the
sign-in page).

Old links to the start page with `#land=…` open the Map Viewer.

**Upload**
- Drag one or more files anywhere onto the page, or click *Choose files*.
- **Other formats** (KMZ, GeoJSON, GPX, CSV with coordinates or WKT, zipped Shapefile, GeoPackage) are checked first; a
  summary says what will be taken over and what will not, then they are converted to KML. The file you chose is kept
  unchanged and can be downloaded from *KML Files*. When a file does not name its coordinate system, the page asks for the
  EPSG number; it never guesses.
- Several files are uploaded one after another, with a progress bar, *Cancel*, and a summary per file.
- The browser checks name, size and emptiness first; the server checks everything again.
- The server validates the real XML content (not only the extension or MIME type): it must be a
  KML document with placemarks. Document type declarations are refused (protection against XXE
  and "billion laughs" attacks); the XML parser never loads external resources.
- Size limit (default 50 MB) and placemark limit (default 100,000) per file.
- Files are stored under server-generated names (`<uuid>.kml`); the uploaded name is only a label.
- Duplicate detection by **SHA-256**: the same content is never stored twice ("Already uploaded").
- Readable reasons for every refusal (for example "line 8: the element type ... must be terminated").

**Map (Leaflet + satellite imagery + OpenStreetMap)**
- **Satellite** (the default): real satellite and aerial imagery from **Esri World Imagery**
  (or MapTiler / another licensed provider, see section 6). **Street**: OpenStreetMap Standard.
  **Hybrid**: the imagery with roads, borders and place names (Esri reference layers).
  **Terrain**: OpenTopoMap (relief, contour lines). More: OpenStreetMap Humanitarian and Dark.
- A **Satellite / Street** switch at the top right, and the **map style panel** (stack button)
  with live previews of every map, the **map layers** (land boundary, points, numbers, side
  lengths, centroid, extent, surroundings: each can be switched on or off) and the imagery details.
  Switching only swaps the background tiles: KML data and land overlays stay; the choice is
  remembered in the browser.
- **Imagery date and resolution**: for Esri imagery the capture date, resolution (for example
  "34 cm per pixel") and published positional accuracy at the map centre are read from Esri's
  metadata service and shown at the bottom right. Imagery is **not live**: it is a mosaic of
  photographs taken on different dates, and its date and sharpness differ from place to place.
- **No blank tiles at deep zoom**: the deepest level with real imagery at the map centre (from
  Esri's metadata, usually 18–19, in some cities up to 23) is used; zooming further enlarges it
  instead of showing "Map data not yet available" tiles.
- Failed tiles are left transparent and reported ("Satellite map is not available"); a refused
  API key is reported as such. The KML data and the other maps keep working.
- On imagery, KML lines and boundaries get a light halo so they stay readable on dark ground.
- Zoom, full screen, scale bar, **show everything**, **distance and area measurement**, and the coordinates under the mouse pointer (also on
  the Land Analysis page).
- Visible buildings, roads and field edges in imagery are **not** legal property boundaries; the
  KML boundary is drawn at its exact coordinates, and imagery may be offset from it by up to the
  published accuracy.
- Points as pin markers, grouped into clusters when they overlap (files with more than 2,000
  points are always clustered). Lines and polygons are drawn on a canvas (fast with large files).
- Polygons with holes, MultiGeometry, gx:Track, folders and nested folders, names, descriptions
  (HTML descriptions are shown through a safe allowlist), ExtendedData attributes, altitude.
- Coordinates are never changed. Unusable coordinates (not numbers, outside -180..180 / -90..90)
  are left out and reported as warnings; unsupported elements (GroundOverlay images, NetworkLinks)
  are counted and reported, never followed.

**Layers, locations and search**
- Each file is its own map layer: show/hide (saved on the server), zoom to it, download the
  original, file details, delete (with confirmation). *Show all / Hide all / Zoom to all*.
- **Locations** tab: all placemarks of the shown files, filterable by name, description, folder
  and attribute, and by kind (points, routes, areas).
- **Search** box (top bar): searches the placemarks of all files in the database, also of hidden
  files; choosing a result shows its file, zooms there and opens the details.
- **Details panel**: name, kind, file, folder, latitude/longitude (or centre), altitude, number
  of coordinates, route length, description, ExtendedData attributes; *Zoom to*, *Show
  surroundings*, *Copy coordinates*.
- **Style** tab: marker colour and size, route colour and thickness, polygon border, fill and
  opacity, clustering, always-visible names, or the colours written in the KML files.
  (Styles are a display preference of your browser; they never change the files.)

**Land details (polygons)**
- Every polygon in an uploaded file is measured automatically on the server (also the files that
  were uploaded before this feature existed: they are measured at the next start). Files with a
  polygon open the land panel right after the upload.
- **Area** on the WGS 84 ellipsoid with GeographicLib (Karney's geodesic algorithm) in m², km²,
  hectares, acres, square feet and perches; outer area, holes and **net area**; outer, inner and
  total **boundary length**; **centroid** (and whether it lies inside the land); north/south/east/
  west extent and bounding box size. Multi-part polygons (MultiGeometry) are added up.
- **Boundary coordinates**: every point exactly as in the file, with the length and bearing of the
  side to the next point. Clicking a row (or a point on the map) highlights it; a two-point tool
  measures the distance between any two boundary points.
- **Map**: the boundary in blue with a transparent blue fill over the satellite imagery, the
  land's name, numbered points, side lengths, centroid cross, bounding box with its size, north
  arrow and scale; each can be switched on or off in the map style panel. *Measure area* joins the
  *Measure distance* tool (both geodesic).
- **Surrounding area** (OpenStreetMap through the Overpass API): roads, buildings, residential
  and agricultural land, forest, water, rivers, schools, health, shops, parks and landmarks within
  100 m, 250 m, 500 m, 1 km or 2 km of the boundary, with distance, direction and whether a feature
  touches, crosses, contains or lies inside the land, plus the administrative area. Only looked up
  when you open the view; the answer is stored in MySQL and reused (a larger distance also serves
  the smaller ones). The source, licence and data date are shown.
- **Land report**: PDF with an OpenStreetMap map of the land, all measurements, the coordinates,
  the surroundings and the data sources; also **CSV** (coordinates), **GeoJSON** (RFC 7946, land
  and surroundings) and the original KML.
- **Five views** over the map: Map View, Land Details, Boundary Coordinates, Surrounding Area,
  Land Report. The chosen land and view are kept in the address (`#land=2&view=details`), so a
  refresh or a shared link opens the same place.
- **Honest data**: every value is labelled *KML file*, *Calculated*, *OpenStreetMap* or *This
  application*. Missing values say so ("Not in the KML file"). Nothing is invented: no owner,
  price, survey number, zoning or legal status; polygons are never presented as registered
  boundaries, and the measurements as an official survey. Self-crossing or unclosed boundaries
  are reported as warnings.

**Accounts and security**
- **Registration** with full name, email and password (at least 10 characters with upper- and
  lower-case letters, a number and a symbol; not a well-known password; not the email address).
  Passwords are hashed with **BCrypt** (cost 12) and never stored, logged or emailed.
- **Email verification**: the account stays inactive until the link sent to the address is opened
  (24 hours, single use). Registering an address that already has an account creates nothing and
  sends that address a notice instead, so the page never reveals which addresses are registered.
- **Sign-in** with a server-side session (Spring Security): the session cookie `KMLSESSION` is
  HTTP-only and SameSite=Lax (and HTTPS-only with `COOKIE_SECURE=true`); a new session id is issued
  at sign-in; sessions end after 30 minutes without activity. **Remember me** keeps you signed in
  for 14 days with a separate HTTP-only cookie whose secret is stored only as a SHA-256 hash.
- **Login rate limiting**: 5 wrong passwords for one account (or 30 from one network) in 15 minutes
  pause sign-in. Unknown addresses and wrong passwords get the same answer and take the same time.
- **Password reset**: a link valid for 15 minutes, used once, stored only as a SHA-256 hash; a new
  request invalidates older links. The reset ends every session and "remember me" sign-in of the
  account, and a notice is emailed. "Forgot password" answers the same for every address.
- **Profile**: picture (PNG or JPEG up to 5 MB, re-encoded as a 256 x 256 PNG and shown only to its
  owner), name, email change (needs the current password, takes effect after the new address is
  confirmed; the old address is notified).
- **Settings**: change password (current password required; all other sessions end), sign out
  other devices, and **delete account** (dialog that lists what is lost, current password, typing
  DELETE). Deletion runs in one transaction and removes the account, its own KML files, their
  placemarks, land measurements and surroundings, its tokens and picture. Other accounts' files are
  never touched.
- **Ownership**: every KML file belongs to the account that uploaded it. The server checks the owner
  in every query (files, placemarks, search, statistics, land records, boundary, surroundings,
  exports, report); another account's file answers 404, like a file that does not exist. The same
  file can be uploaded by different accounts; duplicate detection works per account.
- **Roles**: `USER` and `ADMIN`. Verified accounts listed in `APP_ADMIN_EMAILS` are administrators
  (`/api/admin/**`, `/api/system/**`). No request can change a role, so nobody can make themselves
  an administrator; an administrator cannot disable their own account.
- **CSRF protection**: every changing request needs the token from the `XSRF-TOKEN` cookie in the
  `X-XSRF-TOKEN` header (the pages send it automatically), plus `X-Requested-With: XMLHttpRequest`.
- Nothing about the sign-in is kept in `localStorage`; tokens from email links are removed from the
  address bar as soon as the page has read them; links in emails use `APP_BASE_URL`, never the
  request's Host header.
- **Emails** (plain text + HTML): verification, welcome (registration confirmation), password
  reset, password changed, email change confirmation, email changed (to the old address), account
  deleted, and "address already registered". If an email cannot be sent, the page says so and why
  (for example "the mail server refused the sign-in"); it never shows a success message for an
  email that was not sent.

**Dashboard**: totals counted by the database (files, features, points, routes, areas, ...) and
a table of all files with size, upload date and counts.

**Land intelligence**
- **Neighbours:** shared boundaries with their lengths, overlaps and gaps between lands you uploaded or may see. Nothing is
  said about parcels that are not in your files.
- **Roads and access:** nearest roads, frontage and possible access points from OpenStreetMap. A road next to a land does
  not mean a legal right of access.
- **Terrain:** heights, slope, contour lines and a profile along a line you draw.
- **Nature and water:** protected areas, modelled river floods, land cover, surface water and (United States) wetlands, each
  with its source, coverage, date and limits. No risk class is invented; "nothing recorded" does not mean "nothing there".
- **Plans:** PDF or picture laid over the map with control points. The page states the fitting error and calls the position
  an estimate, never an official cadastral boundary.
- **Shapes:** split, merge, shared area, difference, buffer, simplify, repair. Calculated and checked on the server; the result
  is shown first and saved only on request, as a new version or as a new file.
- **Inspections, timeline, discussion, private links and questions** about the land. Questions are answered from the stored
  data with the source of every statement; an AI answer is optional (see *Assistant* in section 6).
- Every value carries its kind: from your file, calculated, external source, entered by a user, or AI text.

**Working together**
- Projects with the roles viewer, editor and administrator. A project can require that boundary changes of editors are
  approved by the owner of the land or an administrator. All rights are checked on the server.
- Private links open a land read-only for signed-in people. They can be withdrawn and they expire.
- The owner of a record in this application is the account that uploaded it. That says nothing about legal ownership.

**Field inspections without a connection**
- After one visit with a connection, `field.html` opens offline. Inspections and photographs wait on the device and are sent
  when the connection is back; a record leaves the device only after the server has confirmed it.
- Browsers allow positions and offline pages only on **https** addresses and on `localhost`. To use this on a phone, serve
  the site over https.

**Reliability**
- Exactly one Leaflet map per page; a file is never drawn twice; restoring after a refresh does
  not duplicate anything.
- A file that cannot be drawn shows its error with *Try again*; the map and other files keep working.
- Large files are converted in small time slices so the page keeps reacting.
- The status dot in the top bar shows whether the server and the database are reachable.

---

## 3. Architecture

```
Every request first passes Spring Security (session, CSRF token, access rules, AccountSessionFilter
that checks the account against the database); the controllers then serve only the signed-in
account's own data.

Browser (index.html + ES modules)                       Spring Boot (port 8080 in the container)
 app.js ──── map-view.js   one Leaflet map, base maps,   KmlFileController   /api/kml-files ...
   │          └─ basemaps.js  imagery providers (config)
   │   ├──── layers.js     one layer per saved file ───► SearchController    /api/features/search, /api/stats
   │   │       ├─ kml-parse.js  KML → GeoJSON (toGeoJSON) SettingsController  /api/settings
   │   │       └─ kml-layer.js  GeoJSON → Leaflet layers  HealthController    /api/health
   │   ├──── file-list.js, locations.js, search.js            │
   │   ├──── uploader.js (XHR with progress) ────────────►  KmlUploadService → KmlParser (StAX, XXE-safe)
   │   ├──── map-tools.js, style-settings.js, dashboard.js    │                 KmlStorageService (files)
   └──── api.js (all requests, time limits, errors)           └─ KmlFileService → JPA repositories → MySQL
```

1. The browser uploads a file (`POST /api/kml-files`).
2. The server streams it to a temporary file, computes SHA-256, parses it with a secure StAX
   parser, counts the placemarks and their area, and refuses invalid content.
3. The original is moved into the storage folder as `<uuid>.kml`; the file record and one row per
   placemark are saved in MySQL in one transaction (if that fails, the stored file is removed again).
4. The page downloads the original (`GET /api/kml-files/{id}/content`), converts it with
   **toGeoJSON** into GeoJSON and draws it with **Leaflet** (GeoJSON `[lon, lat, alt]` → Leaflet
   `[lat, lon]` is done by `L.geoJSON`).
5. On every page load the list comes from MySQL (`GET /api/kml-files`) and the shown files are
   drawn again. The browser stores no KML data (only the base map and style choices).

The server and the browser apply the same rules to coordinates, so placemark number *N* in the
browser is row `feature_index = N` in the database, and the counts on the page match the database.

### Project structure

```
KML-Interactive-Map/
├── Dockerfile, docker-compose.yml, .env.example, .dockerignore, .gitignore
├── pom.xml, mvnw, mvnw.cmd, .mvn/          Maven Wrapper (no Maven installation needed)
├── postman/KML-Interactive-Map.postman_collection.json
├── samples/                                world-landmarks.kml, routes-and-areas.kml, land-parcels.kml, sample-parcel.geojson,
│                                           example-plan.png (an example drawing, not a survey plan)
└── src/
    ├── main/java/com/kmlmap/
    │   ├── KmlMapApplication.java
    │   ├── auth/        SecurityConfig, AccountSessionFilter, AuthService, AccountService, AdminService,
    │   │                RememberMeService, ProfilePictureService, PasswordPolicy, RateLimiter, Tokens, ...
    │   ├── mail/        MailService (SMTP, honest errors), EmailTemplates, MailProperties
    │   ├── config/      WebConfig (CORS, caching), SecurityHeadersFilter (CSP ...), RequestGuardInterceptor,
    │   │                UploadConfig, KmlProperties, MapProperties, OpenApiConfig, DatabaseStartupWaiter
    │   ├── controller/  AuthController, UserController, AdminController, KmlFileController, SearchController,
    │   │                LandController, SettingsController, HealthController, SystemController
    │   ├── service/     KmlUploadService, KmlParser, KmlCoordinates, KmlStorageService, KmlFileService,
    │   │                StorageConsistencyCheck, FileNames, KmlText, HealthService, StartupRecordService
    │   ├── repository/  UserRepository, PasswordResetTokenRepository, EmailVerificationTokenRepository,
    │   │                KmlFileRepository, KmlFeatureRepository, LandRecordRepository, ...
    │   ├── entity/      User, PasswordResetToken, EmailVerificationToken, KmlFile, KmlFeature, LandRecord, ...
    │   ├── dto/         KmlFileResponse, FeatureResponse, FeaturePageResponse, SearchResultResponse,
    │   │                StatsResponse, VisibilityRequest, SettingsResponse, ApiError, Bounds, ...,
    │   │                account/ (RegisterRequest, LoginRequest, UserResponse, ...)
    │   ├── land/        measurements, editing with versions, surroundings, PDF reports
    │   ├── platform/    core (SQL access), team (projects, rights, approvals), field (documents, plans, inspections),
    │   │                gis (shapes, neighbours, roads, terrain, nature), exchange (import, export),
    │   │                workspace (portfolio, layers, views, notes), assistant
    │   └── exception/   GlobalExceptionHandler, ApiException, InvalidKmlException
    ├── main/resources/
    │   ├── application.properties, schema.sql, schema-platform.sql
    │   └── static/      *.html (22 pages), css/, js/ (core, home, map, files, land, editing, account, pages), images/, error/404.html, error/5xx.html,
    │                    vendor/ (Bootstrap, Bootstrap Icons, Leaflet, Leaflet.markercluster, Leaflet-Geoman, toGeoJSON, Inter)
    └── test/            102 unit tests (parser, coordinates, upload service, controller, land, accounts) + KML test files
```

---

## 4. MySQL

Database `kml_map` (set by `DB_NAME` in `.env`), user `kml_app`. The tables are created by
`src/main/resources/schema.sql` with `CREATE TABLE IF NOT EXISTS`; nothing is ever dropped or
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
| `land_boundary_points` | each boundary point with latitude/longitude as in the file, side length and bearing to the next point |
| `land_data_sources` | which source and method produced the data of a land (KML file, calculation, OpenStreetMap lookups) |
| `land_nearby_features` | stored OpenStreetMap features around a land per search distance, with distance, direction and relation |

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

All `land_*` rows are deleted with their KML file. Sessions are kept in the server's memory (a
restart signs everybody out, except "remember me"), so no session table is needed.

**Upgrading from a version without accounts:** `schema.sql` adds `owner_id` to `kml_files` (and
the per-owner unique key) only when it is missing. Files uploaded before accounts existed have no
owner and are not shown to anyone; once no such file is left, `owner_id` becomes required.

**MySQL Workbench:** new connection → Hostname `127.0.0.1`, Port `3309`, Username `kml_app`,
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

---

## 5. REST API

Base address `http://localhost:8090`. Interactive documentation: **/swagger-ui.html**
(OpenAPI JSON: `/v3/api-docs`). Postman: import `postman/KML-Interactive-Map.postman_collection.json`.

Everything except health, the account recovery requests and `GET /api/auth/session` needs a
signed-in account (401 `NOT_AUTHENTICATED` otherwise). The file, search, statistics and land
endpoints only ever answer with the signed-in account's own data.

Requests that change data (POST, PUT, PATCH, DELETE) must send the CSRF token (the value of the
`XSRF-TOKEN` cookie in the `X-XSRF-TOKEN` header; 403 `CSRF_TOKEN_INVALID` otherwise) and
`X-Requested-With: XMLHttpRequest` (403 `MISSING_REQUEST_HEADER`). The Postman collection does both.

**Accounts**

| Method | Path | Answer |
|---|---|---|
| POST | `/api/auth/register` | `{fullName, email, password, confirmPassword, acceptTerms}` → **202** (same answer for every address); 400 with `details.field`; 503 `MAIL_NOT_CONFIGURED` / `MAIL_DELIVERY_FAILED` (nothing saved) |
| POST | `/api/auth/verify-email` | `{token}` → 200; 400 `INVALID_TOKEN` / `TOKEN_USED` / `TOKEN_EXPIRED` |
| POST | `/api/auth/resend-verification` | `{email}` → 202 |
| POST | `/api/auth/login` | `{email, password, rememberMe}` → 200 profile + session cookie; 401 `INVALID_CREDENTIALS`; 403 `EMAIL_NOT_VERIFIED` / `ACCOUNT_DISABLED`; 429 `TOO_MANY_REQUESTS` (+ `Retry-After`) |
| POST | `/api/auth/logout` | 204 |
| POST | `/api/auth/forgot-password` | `{email}` → 202 (same answer for every address) |
| POST | `/api/auth/reset-password/validate` | `{token}` → 200 `{valid, expiresAt}` or 400 |
| POST | `/api/auth/reset-password` | `{token, password, confirmPassword}` → 200; ends all sessions |
| GET | `/api/auth/me` | 200 the signed-in account, 401 otherwise |
| GET | `/api/auth/session` | always 200 `{authenticated, user}` |
| GET / PUT | `/api/users/me` | profile / `{fullName, email?, currentPassword?}` (role and status cannot be changed) |
| DELETE | `/api/users/me/email-change` | cancel a pending email change |
| POST / GET / DELETE | `/api/users/me/profile-picture` | multipart field `file` (PNG/JPEG ≤ 5 MB) / the PNG / remove; 415 `UNSUPPORTED_IMAGE` |
| PUT | `/api/users/me/change-password` | `{currentPassword, newPassword, confirmPassword}` → 200; 400 `WRONG_PASSWORD`, `WEAK_PASSWORD`, `SAME_PASSWORD` |
| POST | `/api/users/me/sign-out-others` | `{currentPassword}` → 200 |
| DELETE | `/api/users/me` | `{currentPassword, confirmation: "DELETE"}` → 200; deletes the account and its data |
| GET | `/api/admin/users` | ADMIN only: all accounts (no passwords) |
| PATCH | `/api/admin/users/{id}/status` | ADMIN only: `{status: ACTIVE \| DISABLED}`; 403 `OWN_ACCOUNT` for yourself |

**Files and land** (the signed-in account's own)

| Method | Path | Answer |
|---|---|---|
| GET | `/api/health` | 200 / 503 with the status of the application and the database |
| GET | `/api/health/live` | 200 while the application runs |
| GET | `/api/settings` | upload limits and the satellite imagery provider (`imagery`) |
| POST | `/api/kml-files` (also `/api/kml/upload`) | multipart field `file` → **201** file details + `Location`; 400 invalid (`INVALID_XML`, `NOT_KML`, `UNSAFE_KML`, `NO_PLACEMARKS`, `INVALID_FILE_TYPE`, `KMZ_NOT_SUPPORTED`, `EMPTY_FILE`, ...), 409 `DUPLICATE_FILE`, 413 `FILE_TOO_LARGE` |
| GET | `/api/kml-files` (also `/api/kml`) | the account's files, oldest first |
| GET | `/api/kml-files/{id}` | one file; 404 `NOT_FOUND` |
| GET | `/api/kml-files/{id}/content` | the original KML (inline, ETag = SHA-256) |
| GET | `/api/kml-files/{id}/download` | the original KML as a download with its original name |
| GET | `/api/kml-files/{id}/features?page=0&size=100` | placemarks, page by page (size 1–1000) |
| PATCH | `/api/kml-files/{id}` (also `/api/kml/{id}/visibility`) | body `{"visible": true\|false}` → the updated file |
| DELETE | `/api/kml-files/{id}` | **204**; deletes the record, its placemarks and the stored file |
| GET | `/api/features/search?q=text&limit=20` | placemarks whose name or description contains the text (1–100 characters, limit 1–50) |
| GET | `/api/stats` (also `/api/dashboard/statistics`) | totals over the account's files |
| GET | `/api/system/startups` | ADMIN only: recent application starts |
| GET | `/api/lands` | all measured land polygons (id, reference, file, name, net area, bounds) |
| GET | `/api/lands/outlines` | simplified outlines of your lands for thumbnails and the overview map |
| GET | `/api/activity?limit=12` | your recent uploads and land changes |
| GET | `/api/lands/{id}` | one land: KML data, measurements, parts, warnings |
| GET | `/api/lands/{id}/boundary` | all boundary points with side lengths and bearings |
| GET | `/api/lands/{id}/surroundings?radius=500` | stored OpenStreetMap features within 100/250/500/1000/2000 m (`loaded: false` if not looked up yet) |
| POST | `/api/lands/{id}/surroundings?radius=500&refresh=false` | looks the surroundings up on OpenStreetMap (at most once per 10 minutes per land); 503 `SURROUNDINGS_UNAVAILABLE` if the servers are busy |
| GET | `/api/lands/{id}/boundary.csv` | boundary coordinates as CSV |
| GET | `/api/lands/{id}/land.geojson?radius=500` | the land (and stored surroundings) as GeoJSON |
| GET | `/api/lands/{id}/report.pdf?radius=500` | the PDF land report |

**Platform** (rights are checked for every land and project; bodies and answers are in Swagger UI and in the Postman collection)

| Path | What |
|---|---|
| `/api/lands/{id}/neighbours`, `/compare/{other}`, `/access`, `/terrain`, `/terrain/profile`, `/environment` | what surrounds a land; GET reads what is stored, POST looks it up |
| `POST /api/geometry/operations`, `POST /api/geometry/files` | calculate a shape (saves nothing) / save shapes as a new file |
| `/api/lands/{id}/documents`, `/api/documents/{id}/...`, `/api/overlays/{id}` | documents, pages as pictures, plan placement |
| `/api/lands/{id}/inspections`, `/timeline`, `/comments`, `/links`, `/proposals`, `/rights` | records of a land and what you may do |
| `/api/projects/...`, `/api/invitations/accept`, `/api/links/open`, `/api/proposals/...`, `/api/notifications` | working together |
| `/api/imports`, `/api/imports/{fileId}/source`, `/api/exports` | formats |
| `/api/portfolio`, `/lands`, `/issues`, `/searches`; `/api/map/layers`, `/imagery-archive`, `/views`, `/annotations` | portfolio and map workspace |
| `POST /api/lands/{id}/report` | designed PDF report: `{title, preparedBy, notes, sections, radius}` |
| `GET /api/assistant`, `POST /api/lands/{id}/questions` | questions about a land |

Every error is JSON: `{"status": 400, "error": "INVALID_XML", "message": "...", "path": "...", "timestamp": "...", "details": {...}}`.

PowerShell example with `curl.exe` (not the PowerShell alias `curl`): a cookie file keeps the
session and the CSRF token between the calls.

```powershell
$jar = "$env:TEMP\kml-cookies.txt"
curl.exe -s -c $jar http://localhost:8090/api/auth/session                      # receives XSRF-TOKEN
$xsrf = (Select-String -Path $jar -Pattern "XSRF-TOKEN\s+(\S+)$").Matches[0].Groups[1].Value
$h = @("-H", "X-XSRF-TOKEN: $xsrf", "-H", "X-Requested-With: XMLHttpRequest")
curl.exe -s -b $jar -c $jar @h -H "Content-Type: application/json" `
  -d '{\"email\":\"you@example.com\",\"password\":\"<your password>\",\"rememberMe\":false}' http://localhost:8090/api/auth/login
$xsrf = (Select-String -Path $jar -Pattern "XSRF-TOKEN\s+(\S+)$").Matches[0].Groups[1].Value   # new token after sign-in
$h = @("-H", "X-XSRF-TOKEN: $xsrf", "-H", "X-Requested-With: XMLHttpRequest")
curl.exe -s -b $jar @h -F "file=@samples/world-landmarks.kml" http://localhost:8090/api/kml-files
curl.exe -s -b $jar http://localhost:8090/api/kml-files
curl.exe -s -b $jar "http://localhost:8090/api/features/search?q=tower"
curl.exe -s -b $jar -o land-1.pdf http://localhost:8090/api/lands/1/report.pdf
```

---

## 6. Configuration (`.env`)

| Setting | Default | Meaning |
|---|---|---|
| `DB_NAME`, `DB_USERNAME` | `kml_map`, `kml_app` | database and user (created on the first start) |
| `DB_PASSWORD`, `DB_ROOT_PASSWORD` | – (required) | passwords; only used when MySQL creates the database |
| `APP_PORT`, `APP_BIND` | `8090`, `127.0.0.1` | website port; `APP_BIND=0.0.0.0` opens it to your network (phones) |
| `DB_HOST_PORT` | `3309` | MySQL port on this computer (Workbench) |
| `KML_MAX_FILE_SIZE`, `KML_MAX_PLACEMARKS` | `50MB`, `100000` | upload limits |
| `CORS_ALLOWED_ORIGINS` | empty | other websites allowed to call the API (comma-separated) |
| `IMAGERY_PROVIDER` | `auto` | satellite imagery: `esri`, `maptiler`, `custom`; `auto` = `custom` when `SATELLITE_TILE_URL` is set, else `esri` |
| `ESRI_API_KEY` | empty | optional ArcGIS Location Platform key for Esri imagery |
| `MAPTILER_API_KEY` | empty | MapTiler key (required for `IMAGERY_PROVIDER=maptiler`) |
| `SATELLITE_TILE_URL`, `SATELLITE_ATTRIBUTION`, `SATELLITE_MAX_ZOOM` | empty, empty, `19` | `custom` imagery: XYZ tile address (https, `{z}` `{x}` `{y}`), its credit line, last level |
| `API_DOCS_ENABLED` | `true` | Swagger UI and `/v3/api-docs` on/off |
| `SURROUNDINGS_ENABLED` | `true` | `false` = never contact OpenStreetMap's Overpass servers ("Surrounding area" is then switched off) |
| `OVERPASS_URLS` | four public servers | Overpass servers tried in order (comma-separated); a server that fails is asked last for 10 minutes |
| `REPORT_TILE_URL` | OpenStreetMap tiles | background map of the PDF report; empty = the land on a plain background |
| `EXTERNAL_USER_AGENT` | `KML-Interactive-Map/1.1 (self-hosted land information viewer)` | name sent to OpenStreetMap servers |

| `APP_BASE_URL` | `http://localhost:8090` | the site's address as users open it; used in the links of emails |
| `APP_ADMIN_EMAILS` | empty | verified accounts with these addresses (comma-separated) are administrators |
| `COOKIE_SECURE` | `false` | `true` = session cookies only over HTTPS (set it when the site uses HTTPS) |
| `SESSION_TIMEOUT` | `30m` | a session ends after this long without activity |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_SECURITY` | `mailpit`, `1025`, `none` | SMTP server; `MAIL_SECURITY` = `none`, `starttls` (port 587) or `ssl` (port 465) |
| `MAIL_USERNAME`, `MAIL_PASSWORD` | empty | SMTP sign-in (empty = none) |
| `MAIL_FROM`, `MAIL_FROM_NAME` | `no-reply@kml-map.local`, `KML Interactive Map` | sender of the account emails |
| `MAIL_LIMIT_PER_ADDRESS`, `MAIL_LIMIT_PER_IP` | `5`, `30` | account emails per hour for one address / from one IP address |
| `MAILPIT_UI_PORT` | `8025` | port of the test inbox page |

(`OVERPASS_URLS`, `REPORT_TILE_URL` and `EXTERNAL_USER_AGENT` are only read when set in the `app`
service's `environment` in `docker-compose.yml`.)

**Email (SMTP).** By default every email goes to **Mailpit**, a local test inbox that is part of
`docker-compose.yml` (http://localhost:8025, nothing is delivered to real mailboxes). To send real
emails, put your provider's values in `.env` and run `docker compose up -d`. Credentials belong
only in `.env`, never in the code or in Git.

- **Gmail:** turn on 2-step verification for the Google account, create an *app password*
  (Google Account → Security → App passwords), then
  `MAIL_HOST=smtp.gmail.com`, `MAIL_PORT=587`, `MAIL_SECURITY=starttls`,
  `MAIL_USERNAME=you@gmail.com`, `MAIL_PASSWORD=<the 16-character app password>`, `MAIL_FROM=you@gmail.com`.
- **Brevo (free tier):** create an SMTP key (SMTP & API → SMTP), verify your sender address, then
  `MAIL_HOST=smtp-relay.brevo.com`, `MAIL_PORT=587`, `MAIL_SECURITY=starttls`,
  `MAIL_USERNAME=<SMTP login>`, `MAIL_PASSWORD=<SMTP key>`, `MAIL_FROM=<verified sender>`.
- **Other providers** (Outlook/Microsoft 365, Amazon SES, Mailgun, SendGrid, your host's mail
  server): use their SMTP host, port 587 with `starttls` (or 465 with `ssl`) and their credentials.

Also set `APP_BASE_URL` to the address people use (for example `https://maps.example.org`), and
`COOKIE_SECURE=true` when the site is served over HTTPS. If the settings are wrong, the pages say
what failed (server not found, not reachable, sign-in refused) and the details are in
`docker compose logs app`.

**Privacy of "Surrounding area".** Opening it sends the area around the land (a box, not the
file or its names) to the public Overpass server. Set `SURROUNDINGS_ENABLED=false` if that is not
wanted; the land measurements never leave the computer.

**Satellite imagery.** The map opens on **Esri World Imagery**, which works without a key. The
tile addresses and credit lines of the providers are in `static/js/map/basemaps.js`; which one is
used is chosen in `.env`, so it can be changed without touching the map code:

| Provider | Settings | Notes |
|---|---|---|
| Esri World Imagery (default) | nothing, or `IMAGERY_PROVIDER=esri` + optional `ESRI_API_KEY` | free to use under [Esri's terms](https://goto.arcgisonline.com/maps/World_Imagery) with the "Powered by Esri" credit (shown on the map); for commercial or high-traffic sites Esri expects an ArcGIS account: create an ArcGIS Location Platform key with basemap access and set `ESRI_API_KEY` |
| MapTiler Satellite | `IMAGERY_PROVIDER=maptiler`, `MAPTILER_API_KEY=...` | key from https://cloud.maptiler.com/account/keys/; the free plan has a monthly request limit and is for non-commercial use |
| Any other licensed XYZ service | `IMAGERY_PROVIDER=custom`, `SATELLITE_TILE_URL`, `SATELLITE_ATTRIBUTION`, `SATELLITE_MAX_ZOOM` | the provider's required credit line is shown on the map |

then `docker compose up -d`. The app refuses to start with an incomplete setting (for example
`maptiler` without a key) and says which one. Google Maps is not used.

*About keys:* a tile key travels with every tile request, so the browser always sees it: it is
not a secret and is never written into the code. What protects it is the restriction you set in
the provider's console: allow only your website's address (for example
`http://localhost:8090` and your real domain). A refused key is reported on the map
("The imagery provider refused the API key (HTTP 403)...").

*About the imagery:* no provider offers live imagery. Esri's capture date, resolution and accuracy
are shown for the map centre (the page asks Esri's public metadata service for the centre's
coordinates; no file contents or names are sent). Where Esri publishes no date (the low-resolution
world imagery at small scales), the map says so.

**External data.** These services are asked only when someone starts a lookup or switches a layer on. The position of the land is
then sent to them; file contents and names are not. An empty address in `.env` switches a source off.

| Data | Source | Terms and limits | Setting |
|---|---|---|---|
| Heights | Terrain Tiles on AWS (Tilezen; SRTM, national models) | free with credit; about 30 m detail in most countries, so heights and slopes are approximate | `ELEVATION_TILE_URL` |
| Protected areas | World Database on Protected Areas, UNEP-WCMC and IUCN | **commercial use needs written permission from UNEP-WCMC**; positions can be generalised | `PROTECTED_AREAS_URL` |
| Land cover | Esri, Impact Observatory, Microsoft: Sentinel-2, 10 m | CC BY 4.0; classified by a computer model | `LAND_COVER_URL` |
| River floods | Global Flood Awareness System (Copernicus, JRC) | free with credit; a coarse model of large rivers, not an official flood zone | `FLOOD_WMS_URL`, `FLOOD_WMS_LAYER`, `FLOOD_NAME`, `FLOOD_ATTRIBUTION` |
| Surface water 1984 to 2021 | JRC Global Surface Water | free with credit; 30 m detail | `SURFACE_WATER_TILE_URL` |
| Wetlands | U.S. Fish and Wildlife Service | United States only | `WETLANDS_URL` |
| Earlier satellite pictures | Esri World Imagery Wayback | Esri's terms; the date is the day of publication, not of the photograph | `WAYBACK_CONFIG_URL` |
| Your own layer | any WMS, for example zoning of an authority | its own terms | `EXTRA_LAYER_NAME`, `EXTRA_LAYER_WMS_URL`, `EXTRA_LAYER_WMS_LAYERS`, `EXTRA_LAYER_ATTRIBUTION` |

`ENVIRONMENT_ENABLED=false` switches all terrain and nature lookups off. National cadastre, zoning and flood data are not
included: there is no open service for them that works everywhere. Connect one with the settings above.

**Assistant (optional).** Without any setting, questions about a land are answered from the stored data. With a Claude API key
from https://platform.claude.com in `ASSISTANT_API_KEY`, people can choose an AI answer: the question and the stored
statements about that land are then sent to Anthropic. The key stays on the server. `ASSISTANT_MODEL` (default
`claude-opus-5-6`, which needs an account with 30-day data retention) and `ASSISTANT_QUESTIONS_PER_HOUR` (default 20 per
person) can be changed. If the model declines a question, the request falls back to another Claude model. AI text is always marked.

**OpenStreetMap tiles** come from the OpenStreetMap Foundation's servers, which are free for
light use under their [tile usage policy](https://operations.osmfoundation.org/policies/tiles/)
(no bulk downloading). For heavy or commercial use, use a commercial tile provider.

The database password is only in `.env` (ignored by Git, not copied into the image) and is never
sent to the browser or written to the log.

---

## 7. Everyday commands (PowerShell)

```powershell
cd KML-Interactive-Map   # the folder of the project

docker compose up -d --build     # build (after code changes) and start
docker compose ps                # status: both should be "healthy"
docker compose logs -f app       # follow the application log (Ctrl+C to stop following)
docker compose logs db           # MySQL log
docker compose restart           # restart both containers (data is kept)
docker compose stop              # stop (data is kept)
docker compose start             # start again
docker compose down              # remove the containers (data is kept in the volumes)
Start-Process http://localhost:8090
```

**Never** run `docker compose down -v` unless you want to delete the database and all uploaded files.

Back up the database and the files:

```powershell
docker compose exec db sh -c 'mysqldump -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" --no-tablespaces "$MYSQL_DATABASE" > /tmp/kml_map-backup.sql'
docker compose cp db:/tmp/kml_map-backup.sql ./kml_map-backup.sql
docker compose cp app:/app/data/uploads ./uploads-backup
docker compose cp app:/app/data/profile-pictures ./profile-pictures-backup
docker compose cp app:/app/data/documents ./documents-backup
```

---

## 8. Development without Docker (optional)

Needed: Java 21 (for example Eclipse Temurin 21), a running MySQL 8.0.

```powershell
winget install EclipseAdoptium.Temurin.21.JDK
java -version                    # must say 21

$env:DB_HOST="127.0.0.1"; $env:DB_PORT="3309"; $env:DB_PASSWORD="<password from .env>"
.\mvnw.cmd test                  # the unit tests
.\mvnw.cmd spring-boot:run       # http://localhost:8080 (uses the MySQL container on port 3309)
```

Other tools: Git (`winget install Git.Git`), VS Code or IntelliJ IDEA, Docker Desktop
(`winget install Docker.DockerDesktop`; it sets up WSL 2 itself; if it asks, run `wsl --install`
in an administrator PowerShell and restart Windows), MySQL Workbench, Postman.

---

## 9. Tests

- **Unit tests (102):** run in every Docker build (a failing test stops the build), or with
  `.\mvnw.cmd test`: KML parser (valid files, XXE, billion laughs, broken XML, wrong root,
  namespaces, coordinates), coordinate rules, file names, upload service (storage, duplicates,
  clean-up when saving fails), controller (status codes, headers, validation, JSON errors), land
  measurement (irregular land, two holes, two parts, self-crossing boundary), nearby features,
  the PDF report, password rules, tokens, input checks, the rate limiter and the imagery
  provider settings.
- **Satellite map (end to end, 35 browser checks in Edge)** against a separate Docker stack: Esri
  imagery is the default and loads, Street / Hybrid / Terrain load, nine switches leave exactly one
  set of tile layers and all KML data, polygons, routes and markers of three files on the imagery,
  imagery date chip, map style panel (previews, layer switches, Esc), refresh keeps the map and
  data, full screen, the land page (boundary, numbered points, centroid, land name, fit and
  measure tools; boundary kept on Street), imagery tiles blocked at the network (message, no
  broken images, data kept, Street still works), the metadata service down, and a phone screen.
  Also checked: zooming to level 21 requests no imagery beyond the last real level (19 there) and
  shows "enlarged"; MapTiler with an invalid key reports the refused key; a missing key stops
  the start with a clear message.
- **Account tests (end to end, 152 API checks and 44 browser checks)** were run against a
  separate Docker stack with Mailpit: registration (valid, invalid email, weak password, mismatch,
  terms, duplicate, HTML in names), verification (valid, reused, invalid, expired), sign-in
  (valid, wrong password, unknown address, unverified, disabled, rate limit, remember me, forged
  cookie, logout), recovery (same answer for unknown addresses, expiry, reuse, invalid token, all
  sessions ended), profile (name, picture, fake image, email change with confirmation), password
  change, sign out other devices, deletion (wrong password, missing confirmation, data removed,
  other account untouched), ownership (another account's files, land, exports and report answer
  404; search and statistics are per account), admin endpoints (403 for users), CSRF, and the
  behaviour when the mail server is down (503, nothing saved, no fake success).
- **Area accuracy:** the land samples in `samples/land-parcels.kml` were measured independently
  with PROJ (pyproj, equal-area projection) and Shapely; the tests require agreement within
  0.01 m² and 0.001 m (the actual difference is below 0.0001 m²). MySQL's own `ST_Area` on SRID
  4326 agrees within 0.02 % (MySQL uses a less exact formula).
- **Platform tests** against a separate Docker stack with throw-away accounts: 160 API checks (shapes, neighbours, terrain and
  nature, plans, inspections, rights of every role, approvals, imports, exports, portfolio) and browser checks of every page
  at six screen sizes with an accessibility scan (axe). Areas and lengths were compared with GeographicLib and PROJ, and
  exported files were opened with GDAL. All requests of the Postman collection's platform folders were run with newman.
- **End-to-end tests** were run in Chrome against the Docker stack: upload (single, multiple,
  duplicate, invalid), drawing and counts, location list, map clicks on polygons, search,
  visibility, styles, map tools, download, dashboard, deletion, refresh (also 5 in a row),
  container restart and re-creation, a 10 MB real KML file with 10,893 placemarks, and phone,
  tablet, laptop and desktop screen sizes.

---

## 10. Troubleshooting

| Problem | Solution |
|---|---|
| `DB_PASSWORD is not set` | Create `.env` from `.env.example` and set both passwords. |
| The page does not open | `docker compose ps`: wait for "healthy"; `docker compose logs app` shows the reason. |
| Status dot orange "Database offline" | `docker compose ps db`, `docker compose logs db`, then `docker compose restart db`. |
| Port 8090 or 3309 in use | Change `APP_PORT` / `DB_HOST_PORT` in `.env`, then `docker compose up -d`. |
| Grey map, no tiles | No internet connection or the tile server is blocked; the KML layers still work. |
| "Map data not yet available" tiles at the highest zoom | The tile server has no tile at that zoom for that place; zoom out one level. |
| A file is refused | The message gives the reason and often the line number; other formats than KML are converted on upload. |
| Changes to the code do not appear | `docker compose up -d --build`, then reload the page (Ctrl+F5). |
| Changed the passwords in `.env` after the first start | MySQL keeps the old ones (they are stored in the volume): change them back. |
| No position or no offline work on the phone | Browsers allow both only over https (or on `localhost`). |
| A satellite release looks blurred | That release has no closer pictures of this place; the page enlarges the closest level it has. |
| No verification or reset email | Open http://localhost:8025 (test inbox). With a real provider: check the `MAIL_*` settings; the page shows the reason and `docker compose logs app` the details. |
| "Too many failed sign-in attempts" | Wait 15 minutes, or reset the password. |
| "The security token of this page is out of date" | Reload the page (the CSRF token changes at sign-in). |
| Signed out after a restart | Sessions are kept in memory; use "Remember me" to stay signed in across restarts. |

---

## Notes

- **Spring Boot version:** the project uses Spring Boot **4.2** (the current release line). The
  Spring Boot 3.x line no longer receives free security updates (open-source support for 3.5 ended
  in June 2026).
- **MySQL 8.0** reached its end of life in April 2026. It works, but plan an upgrade to MySQL 8.4 LTS
  (change `image: mysql:8.0` to `mysql:8.4` after taking a backup).
- The browser cannot convert KML in a Web Worker (toGeoJSON needs the browser's XML parser, which
  workers do not have), so the conversion runs in short time slices on the page instead.
