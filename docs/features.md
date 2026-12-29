# Features

[Back to the README](../README.md)

## Pages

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

## Upload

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

## Map (Leaflet + satellite imagery + OpenStreetMap)

- **Satellite** (the default): real satellite and aerial imagery from **Esri World Imagery**
  (or MapTiler / another licensed provider, see [Configuration](configuration.md#satellite-imagery)). **Street**: OpenStreetMap Standard.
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

## Layers, locations and search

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

## Land details (polygons)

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

## Accounts and security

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
  (`/api/admin/**`, `/api/system/**`; there is no administration page). No request can change a role, so nobody can make themselves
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

## Dashboard

Totals counted by the database (files, features, points, routes, areas, ...) and
a table of all files with size, upload date and counts.

## Land intelligence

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
  data with the source of every statement; an AI answer is optional (see [Assistant](configuration.md#assistant-optional)).
- Every value carries its kind: from your file, calculated, external source, entered by a user, or AI text.

## Working together

- Projects with the roles viewer, editor and administrator. A project can require that boundary changes of editors are
  approved by the owner of the land or an administrator. All rights are checked on the server.
- Private links open a land read-only for signed-in people. They can be withdrawn and they expire.
- The owner of a record in this application is the account that uploaded it. That says nothing about legal ownership.

## Field inspections without a connection

- After one visit with a connection, `field.html` opens offline. Inspections and photographs wait on the device and are sent
  when the connection is back; a record leaves the device only after the server has confirmed it.
- Browsers allow positions and offline pages only on **https** addresses and on `localhost`. To use this on a phone, serve
  the site over https.

## Reliability

- Exactly one Leaflet map per page; a file is never drawn twice; restoring after a refresh does
  not duplicate anything.
- A file that cannot be drawn shows its error with *Try again*; the map and other files keep working.
- Large files are converted in small time slices so the page keeps reacting.
- The status dot in the top bar shows whether the server and the database are reachable.

## Styles in the code

`css/tokens.css` has the colours, type and spacing, `css/base.css` the page frame, `css/components.css` buttons, forms, tables and
dialogs, and `css/pages/` one file per kind of page.
