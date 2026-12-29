# Architecture

[Back to the README](../README.md)

## Path of a request

```mermaid
sequenceDiagram
    participant B as Browser
    participant S as Spring Security
    participant C as Controller
    participant V as Service
    participant D as MySQL
    B->>S: Request with session cookie and CSRF token
    S->>S: Check session, token, account status and role
    S->>C: Forward
    C->>V: Validated input
    V->>D: Check the right to the land or project
    V->>D: Read or write
    V-->>B: JSON, or an error with code and message
```

Every changing request needs the CSRF token. `AccountSessionFilter` compares the session with the account in the database, so a
disabled account or a changed password takes effect at once. `AccessService` decides what a person may do with a land; without any
right the answer is 404.

## Frontend

Each page is an HTML file with its own module in `js/pages/`. Shared code is in the other folders:

| Folder of `static/js/` | Content |
|---|---|
| `core/` | requests (`api.js`), session, navigation, formats, dialogs, charts, motion |
| `map/` | the Leaflet map, base maps, layers, KML parsing, search, measuring tools, plans |
| `editing/` | the boundary editor and its geometry |
| `land/`, `intel/` | the sections of Land Analysis and the tools of Land intelligence |
| `files/`, `account/`, `home/` | uploads and file lists, account forms, the opening of the homepage |
| `field/` | the store for work without a connection; `field-worker.js` is its service worker |

## From upload to map

1. The browser uploads a file (`POST /api/kml-files`).
2. The server streams it to a temporary file, computes SHA-256, parses it with a secure StAX
   parser, counts the placemarks and their extent, and refuses invalid content.
3. The original is moved into the storage folder as `<uuid>.kml`; the file record and one row per
   placemark are saved in MySQL in one transaction (if that fails, the stored file is removed again).
4. The page downloads the original (`GET /api/kml-files/{id}/content`), converts it with
   **toGeoJSON** into GeoJSON and draws it with **Leaflet** (GeoJSON `[lon, lat, alt]` → Leaflet
   `[lat, lon]` is done by `L.geoJSON`).
5. On every page load the list comes from MySQL (`GET /api/kml-files`) and the shown files are
   drawn again. The browser stores no KML data (only the base map and style choices).

The server and the browser apply the same rules to coordinates, so placemark number *N* in the
browser is row `feature_index = N` in the database, and the counts on the page match the database.

Other formats are first converted to KML by `platform/exchange`; the file that was chosen is kept unchanged beside it.

## Editing

The uploaded KML is never changed. An edit is stored as GeoJSON in `land_edits` (current state) and `land_versions` (history), per
file and number of the shape. A save names the version it started from; if someone else saved in between, it is refused instead of
overwriting their work. After a save the land is measured again.

## Backend packages

| Package of `com.kmlmap` | Content |
|---|---|
| `auth` | `SecurityConfig`, `AccountSessionFilter`, accounts, remember me, password policy, rate limits, tokens |
| `config` | CORS and caching, security headers (CSP), request guard, upload and map settings, OpenAPI |
| `controller` | REST endpoints for accounts, files, lands, editing, search, settings and health |
| `service` | `KmlUploadService`, `KmlParser` (streaming, XXE-safe), storage, consistency check at startup |
| `land` | `LandMeasurer`, `LandEditService`, surroundings, exports, PDF reports |
| `platform/core` | SQL access and GeoJSON helpers |
| `platform/gis` | shape operations, neighbours, roads, terrain, environment |
| `platform/team` | projects, `AccessService`, comments, links, approvals, notifications |
| `platform/field` | documents, survey plans, inspections |
| `platform/exchange` | import and export formats |
| `platform/workspace` | portfolio, map layers, saved views, notes, bookmarks |
| `platform/assistant` | questions about a land |
| `mail`, `entity`, `repository`, `dto`, `exception` | emails, JPA entities and repositories, API types, errors as JSON |

## Technical notes

- **Spring Boot version:** the project uses Spring Boot **4.2** (the current release line). The
  Spring Boot 3.x line no longer receives free security updates (open-source support for 3.5 ended
  in June 2026).
- **MySQL 8.0** reached its end of life in April 2026. It works, but plan an upgrade to MySQL 8.4 LTS
  (change `image: mysql:8.0` to `mysql:8.4` after taking a backup).
- The browser cannot convert KML in a Web Worker (toGeoJSON needs the browser's XML parser, which
  workers do not have), so the conversion runs in short time slices on the page instead.
