# Testing

[Back to the README](../README.md)

The unit tests are in `src/test` and run in every Docker build. The browser and API checks below were run with separate scripts that are
not part of the repository.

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
