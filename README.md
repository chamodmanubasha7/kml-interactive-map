<div align="center">

# KML Interactive Map

**Turn KML files into measured, editable and shareable land records.**

A self-hosted land information platform: upload a map file, see its parcels on satellite imagery, measure and edit their
boundaries, study what surrounds them, and work on them with other people.

![Java 21](https://img.shields.io/badge/Java-21-437291?logo=openjdk&logoColor=white)
![Spring Boot 4.2](https://img.shields.io/badge/Spring_Boot-4.2-6DB33F?logo=springboot&logoColor=white)
![MySQL 8.0](https://img.shields.io/badge/MySQL-8.0-4479A1?logo=mysql&logoColor=white)
![Leaflet 1.9](https://img.shields.io/badge/Leaflet-1.9-199900?logo=leaflet&logoColor=white)
![Bootstrap 5.3](https://img.shields.io/badge/Bootstrap-5.3-7952B3?logo=bootstrap&logoColor=white)
![Docker Compose](https://img.shields.io/badge/Docker-Compose-2496ED?logo=docker&logoColor=white)
[![License: MIT](https://img.shields.io/badge/License-MIT-green)](LICENSE)

[Quick start](#installation-and-setup) · [Features](#key-features) · [Screenshots](#screenshots) · [Architecture](#system-architecture) · [Documentation](#documentation)

![The homepage: a valley drawn in 3D from elevation data](docs/images/home.webp)

</div>

## Table of contents

- [Overview](#overview)
- [Main objectives](#main-objectives)
- [Key features](#key-features)
- [Screenshots](#screenshots)
- [Technologies](#technologies)
- [System architecture](#system-architecture)
- [Database](#database)
- [Folder structure](#folder-structure)
- [Installation and setup](#installation-and-setup)
- [Environment configuration](#environment-configuration)
- [Database configuration](#database-configuration)
- [Running the project](#running-the-project)
- [Main modules](#main-modules)
- [User roles and permissions](#user-roles-and-permissions)
- [Testing](#testing)
- [Documentation](#documentation)
- [Known limits and future improvements](#known-limits-and-future-improvements)
- [Contributing](#contributing)
- [License](#license)
- [Author](#author)

## Overview

KML is the file format in which land boundaries, routes and places are often passed around, but a KML file by itself is
only a drawing. This application turns it into something people can work with: each polygon becomes a **land record** with
a calculated area, a numbered boundary, a history of changes, and information about its neighbours, roads, terrain and
environment.

It is a complete web application with a Java backend, a MySQL database and a browser frontend. Accounts are private by
default, and one Docker command starts everything.

Three rules shaped the design:

- **The original file is never changed.** Edits are stored as versions beside it.
- **Every value names its source:** the file, a calculation, an outside service, or a person.
- **Missing data is reported as missing.** The application does not guess owners, prices or legal status.

> [!IMPORTANT]
> Measurements are calculated from map data. They do not replace a licensed survey, and the application does not show who
> owns land.

## Main objectives

- Let people open and understand KML files without desktop GIS software.
- Measure land accurately on the WGS 84 ellipsoid instead of on a flat map.
- Make boundary editing safe, with validation on the server, a version history and a way back.
- Collect what is publicly known about a parcel's surroundings, together with its source and limits.
- Let several people work on the same land with clear rights and an approval step.
- Keep the data under the control of whoever runs the application.

## Key features

| Area | What you can do |
|---|---|
| **Files and formats** | Import KML, KMZ, GeoJSON, GPX, CSV, zipped Shapefile and GeoPackage. Export to the same formats. Invalid files are refused with a readable reason. |
| **Interactive map** | Satellite, street, hybrid and terrain maps, file layers, search, marker clusters, distance and area tools, imagery date and resolution. |
| **Land measurement** | Net area in acres, hectares, perches, square metres and more; perimeter, centroid, extent, and the length and bearing of every side. Holes and multi-part parcels are supported. |
| **Boundary editing** | Move, add and delete points with undo and redo. The server checks every shape. Each save is a new version that can be restored. |
| **Shape tools** | Split, merge, intersection, difference, buffer, simplify and repair, with a preview before anything is saved. |
| **Land intelligence** | Neighbours, overlaps and gaps, roads and access, heights and slope, protected areas, floods, land cover and surface water. |
| **Survey plans** | Lay a PDF or picture over the map with control points. The fitting error is shown. |
| **Imagery comparison** | Compare satellite releases since 2014 with a slider, side by side or faded. |
| **Field inspections** | Record observations, photographs and positions on a phone, also without a connection. |
| **Collaboration** | Projects with roles, email invitations, comments, notifications, private links and approval of boundary changes. |
| **Portfolio and reports** | Filter and search many lands, check them for overlaps, and design PDF reports. |
| **Questions about a land** | Answered from the stored data, with sources. An AI answer is optional and needs your own API key. |
| **Accounts** | Email verification, password reset, remember me, profile, sign-out of other devices, account deletion. |

The complete list is in [docs/features.md](docs/features.md).

## Screenshots

All pictures show the running application with the sample files of this repository.

**Map viewer:** files, satellite imagery and the measurements of the selected parcel

![Map viewer with a list of files, a parcel on satellite imagery and its measurements](docs/images/map-viewer.webp)

| Boundary editor | Land intelligence |
|---|---|
| ![Numbered boundary points that can be moved on the map](docs/images/boundary-editor.webp) | ![Measurements of the sample parcel beside its boundary](docs/images/land-intelligence.webp) |
| **Imagery comparison** | **Dashboard** |
| ![The same parcel in 2014 and in the newest imagery, with a slider between them](docs/images/compare.webp) | ![Totals and a map of all land records](docs/images/dashboard.webp) |
| **Portfolio** | **Report designer** |
| ![List of lands with filters beside a world map](docs/images/portfolio.webp) | ![Choice of report parts beside a preview of the report](docs/images/report-designer.webp) |

<sub>Imagery: Esri, Maxar, Vantor, Earthstar Geographics, and the GIS User Community. Homepage: U.S. Geological Survey.</sub>

## Technologies

### Frontend

| Technology | Used for |
|---|---|
| HTML5, CSS3, JavaScript (ES modules) | All pages, without a frontend framework or build step |
| Bootstrap 5.3, Bootstrap Icons, Inter | Layout, components, icons and typeface |
| Leaflet 1.9, Leaflet.markercluster | Maps and grouped markers |
| Leaflet-Geoman | Drawing and moving boundary points |
| toGeoJSON 7.1 | KML to GeoJSON in the browser |
| WebGL 2, GSAP | 3D valley and scroll scenes of the homepage |
| Service worker, IndexedDB | Field inspections without a connection |

The application serves all libraries itself; no CDN is used.

### Backend

| Technology | Used for |
|---|---|
| Java 21, Spring Boot 4.2, Spring Web MVC | Application and REST API |
| Spring Security 7 | Sessions, CSRF protection, access rules, BCrypt password hashes |
| Spring Data JPA / Hibernate 7, Bean Validation | Data access and input checks |
| GeographicLib | Geodesic areas and lengths |
| JTS 1.20, Proj4J 1.5 | Shape operations and coordinate systems |
| PDFBox 3 | PDF reports and survey plans |
| SQLite JDBC | GeoPackage files |
| JavaMailSender | Account emails and invitations over SMTP |
| springdoc OpenAPI | Swagger UI |
| Anthropic Java SDK | Optional AI answers, off without a key |

### Database and infrastructure

| Technology | Used for |
|---|---|
| MySQL 8.0 | Accounts, files, land records, versions, projects |
| Docker, Docker Compose | Build and run: application, database and test inbox |
| Mailpit | Local test inbox for emails during development |
| Maven Wrapper, JUnit | Build and unit tests |

## System architecture

```mermaid
flowchart LR
    subgraph Browser
        UI["Pages and ES modules"]
        MAP["Leaflet maps"]
        OFF["Service worker, IndexedDB<br/>(field inspections)"]
    end

    subgraph App["Spring Boot application"]
        SEC["Spring Security<br/>sessions, CSRF, roles"]
        API["REST controllers"]
        SVC["Services<br/>files, land, GIS, projects, reports"]
    end

    DB[("MySQL 8.0")]
    VOL[["File volumes<br/>originals, documents, pictures"]]
    MAIL["SMTP server<br/>(Mailpit by default)"]
    EXT["Open data services<br/>OpenStreetMap, heights, environment"]
    TILES["Map tile providers<br/>Esri, OpenStreetMap"]

    UI --> SEC
    OFF --> SEC
    SEC --> API --> SVC
    SVC --> DB
    SVC --> VOL
    SVC --> MAIL
    SVC -. "only when a user starts a lookup" .-> EXT
    MAP --> TILES
```

The browser talks to a JSON API of the same origin. Every request passes Spring Security, then a controller, then a service
that checks the person's right to the land or project. A KML upload is parsed by a hardened streaming parser, stored
unchanged under a generated name, and its polygons are measured on the server.

More detail, including the upload flow: [docs/architecture.md](docs/architecture.md).

## Database

The schema has **35 tables** in two files, [schema.sql](src/main/resources/schema.sql) and
[schema-platform.sql](src/main/resources/schema-platform.sql). The central relations are:

```mermaid
erDiagram
    users ||--o{ kml_files : uploads
    kml_files ||--o{ kml_features : contains
    kml_files ||--o{ land_records : "has polygons"
    land_records ||--|| land_measurements : "measured as"
    land_records ||--o{ land_boundary_points : "bounded by"
    kml_files ||--o{ land_versions : "edited in"
    kml_files ||--o{ land_inspections : "inspected in"
    kml_files ||--o{ land_documents : "documented by"
    users ||--o{ projects : owns
    projects ||--o{ project_members : has
    users ||--o{ project_members : "joins as"
    projects ||--o{ project_lands : shares
    kml_files ||--o{ project_lands : "shared in"
```

Edits, inspections and documents belong to a file and the number of the shape in it, so they survive when a land is measured
again. All tables are described in [docs/database.md](docs/database.md).

## Folder structure

```text
KML-Interactive-Map/
├── docs/                       Documentation and screenshots
├── postman/                    Postman collection of the REST API
├── samples/                    Sample files to try the application
├── src/
│   ├── main/
│   │   ├── java/com/kmlmap/
│   │   │   ├── auth/           Security, accounts, sessions, passwords
│   │   │   ├── config/         Web, upload, map and OpenAPI settings
│   │   │   ├── controller/     REST controllers for files, land and accounts
│   │   │   ├── dto/            Request and response types
│   │   │   ├── entity/         JPA entities
│   │   │   ├── exception/      Errors as JSON
│   │   │   ├── land/           Measurement, editing, surroundings, reports
│   │   │   ├── mail/           Emails and templates
│   │   │   ├── platform/       GIS tools, projects, field work, formats, portfolio, assistant
│   │   │   ├── repository/     Spring Data repositories
│   │   │   └── service/        KML upload, parsing and storage
│   │   └── resources/
│   │       ├── static/         Pages, css/, js/, images/, vendor/
│   │       ├── application.properties
│   │       ├── schema.sql
│   │       └── schema-platform.sql
│   └── test/                   Unit tests and test files
├── .env.example                Template for your settings
├── docker-compose.yml
├── Dockerfile
└── pom.xml
```

## Installation and setup

**You need** [Git](https://git-scm.com/) and [Docker Desktop](https://www.docker.com/products/docker-desktop/) (or Docker
Engine with Compose). Java and Maven are not needed: the image is built and tested inside a container.

**1. Get the code**

```bash
git clone https://github.com/chamodmanubasha7/KML-Interactive-Map.git
cd KML-Interactive-Map
```

**2. Create your settings file**

```bash
cp .env.example .env
```

In PowerShell: `Copy-Item .env.example .env`

**3. Set two passwords** in `.env`: `DB_PASSWORD` and `DB_ROOT_PASSWORD`. Choose them before the first start, because MySQL
uses them when it creates the database.

**4. Build and start**

```bash
docker compose up -d --build
docker compose ps
```

The first build downloads the libraries and takes a few minutes. The site is ready when `app` and `db` are "healthy".

**5. Create an account**

1. Open http://localhost:8090 and choose **Create account**.
2. Open the test inbox at http://localhost:8025 and follow the link in the verification email.
3. Sign in and upload a file from [`samples/`](samples), for example `land-parcels.kml`.

## Environment configuration

All settings are in `.env`, which Git ignores. Only the two database passwords are required. The most useful ones:

| Setting | Default | Meaning |
|---|---|---|
| `DB_PASSWORD`, `DB_ROOT_PASSWORD` | none, **required** | Database passwords |
| `APP_PORT` | `8090` | Port of the website |
| `APP_BIND` | `127.0.0.1` | `0.0.0.0` opens the site to your network |
| `APP_BASE_URL` | `http://localhost:8090` | Address used in the links of emails |
| `APP_ADMIN_EMAILS` | empty | Verified accounts that are administrators |
| `COOKIE_SECURE` | `false` | Set to `true` when the site uses HTTPS |
| `KML_MAX_FILE_SIZE` | `50MB` | Largest accepted file |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_SECURITY`, `MAIL_USERNAME`, `MAIL_PASSWORD` | Mailpit | Your SMTP server, for real emails |
| `IMAGERY_PROVIDER` | `auto` | Satellite imagery: Esri, MapTiler or your own provider |
| `ENVIRONMENT_ENABLED` | `true` | `false` switches terrain and nature lookups off |
| `ASSISTANT_API_KEY` | empty | Claude API key for optional AI answers |

**Email.** Emails go to the local test inbox until you enter an SMTP server. Nothing reaches a real mailbox before that.

**External data.** Lookups send the position of a land to public services, only when someone starts them. Each source has its
own licence; the protected-area data needs permission for commercial use.

Every setting, the mail providers and the licences are described in [docs/configuration.md](docs/configuration.md).

> [!WARNING]
> Never commit `.env`. It holds your passwords and keys.

## Database configuration

No manual setup is needed. On the first start, Docker Compose creates the database `kml_map` and the user `kml_app`, and the
application creates its tables. The scripts only use `CREATE TABLE IF NOT EXISTS`, so a restart never empties anything, and
Hibernate only validates the schema.

To look at the data with MySQL Workbench or another client:

| Setting | Value |
|---|---|
| Host | `127.0.0.1` |
| Port | `3309` (change with `DB_HOST_PORT`) |
| Schema | `kml_map` |
| User | `kml_app` |
| Password | `DB_PASSWORD` from your `.env` |

## Running the project

```bash
docker compose up -d        # start
docker compose logs -f app  # follow the application log
docker compose stop         # stop, data is kept
docker compose up -d --build  # rebuild after a code change
```

| What | Address |
|---|---|
| Website | http://localhost:8090 |
| API documentation (Swagger UI) | http://localhost:8090/swagger-ui.html |
| Health check | http://localhost:8090/api/health |
| Test inbox | http://localhost:8025 |

> [!CAUTION]
> `docker compose down -v` deletes the database and all uploaded files.

Backups, development without Docker, and solutions for common problems are in [docs/running.md](docs/running.md).

## Main modules

| Module | Pages | Backend | What it does |
|---|---|---|---|
| **Accounts** | Sign in, register, profile, settings | `auth`, `mail` | Registration, verification, sessions, password recovery |
| **Files** | KML Files | `service`, `platform/exchange` | Upload, validation, duplicate detection, import and export |
| **Map** | Map Viewer | `controller`, `platform/workspace` | Layers, search, saved views, notes |
| **Land analysis** | Land Analysis, Edit land | `land` | Measurements, boundary, details, versions, surroundings |
| **Land intelligence** | Land intelligence, Compare pictures | `platform/gis` | Neighbours, roads, terrain, nature, shape operations |
| **Field work** | Field inspection | `platform/field` | Inspections, photographs, documents, survey plans |
| **Teamwork** | Projects | `platform/team` | Members, rights, links, approvals, notifications |
| **Portfolio** | Dashboard, Portfolio | `platform/workspace` | Totals, filters, saved searches, bookmarks |
| **Reports** | Report designer | `land` | PDF reports from selected parts |
| **Assistant** | Questions in Land intelligence | `platform/assistant` | Answers from stored data, optional AI |

## User roles and permissions

**Account roles** apply to the whole site.

| Role | Rights |
|---|---|
| Visitor | Homepage, About, Terms and the account pages |
| User | Everything with their own files, and lands shared with them |
| Administrator | Also lists accounts and enables or disables them, and sees application starts. These functions are in the REST API; there is no administration page. Administrators cannot open other people's files. |

**Land rights** apply to one land. They come from owning the file, from a role in a project, or from a private link.

| Action | Private link | Viewer | Editor | Project administrator | Owner of the file |
|---|:-:|:-:|:-:|:-:|:-:|
| Open the land and comment | ✓ | ✓ | ✓ | ✓ | ✓ |
| Change details, add documents and inspections | | | ✓ | ✓ | ✓ |
| Change the boundary | | | ✓ ¹ | ✓ | ✓ |
| Approve changes, make private links | | | | ✓ | ✓ |
| Add the land to a project | | | | | ✓ |

¹ A project can require approval. The editor's change then waits for the owner or a project administrator.

Project administrators also invite members, change roles, assign lands and change the project's settings. Private links need a
signed-in account, expire after 1 to 90 days and can be withdrawn.

All rights are checked on the server. A land someone may not see answers `404`, as if it did not exist.

## Testing

**102 unit tests** cover the KML parser and its attack protection, coordinates, measurement, shape operations, formats, reports
and account rules. They run in every Docker build, and a failing test stops the build. To run them alone you need Java 21:

```bash
./mvnw test
```

The API and the pages were also tested end to end against a separate Docker stack. Those scripts are not part of this
repository; what they covered is in [docs/testing.md](docs/testing.md).

## Documentation

| Document | Content |
|---|---|
| [Features](docs/features.md) | Every page and function in detail |
| [Architecture](docs/architecture.md) | Request path, upload flow, code structure, technical notes |
| [Database](docs/database.md) | All tables, example queries, storage |
| [REST API](docs/api.md) | Endpoints, error codes, example calls |
| [Configuration](docs/configuration.md) | All settings, email, imagery, external data |
| [Running](docs/running.md) | Commands, backups, development without Docker, troubleshooting |
| [Testing](docs/testing.md) | Unit tests, end-to-end checks, accuracy |
| [Credits](CREDITS.md) | Pictures, map services, data sources and libraries |
| [Postman collection](postman/KML-Interactive-Map.postman_collection.json) | Ready-made API requests |

## Known limits and future improvements

These are ideas, not finished functions.

- [ ] An administration page for the account functions that now exist only in the API
- [ ] Automatic tests on every push with GitHub Actions, including the browser tests
- [ ] Sessions that survive a restart (they are kept in memory now)
- [ ] An automatic retry when two people register at the same moment (one of them can get an error now)
- [ ] Compressed CSS and JavaScript for faster first visits
- [ ] MySQL 8.4 LTS, because MySQL 8.0 no longer receives updates
- [ ] A public demo over HTTPS
- [ ] More languages (the interface is in English)

## Contributing

Suggestions and corrections are welcome. [CONTRIBUTING.md](CONTRIBUTING.md) explains the setup, the rules of the code and how
to propose a change.

## License

The code is released under the [MIT License](LICENSE).

Libraries, map services, data and pictures keep their own licenses, which are listed in [CREDITS.md](CREDITS.md). Some data
sources limit commercial use; see [External data](docs/configuration.md#external-data).

## Author

**chamodmanubasha7** · [GitHub profile](https://github.com/chamodmanubasha7)
