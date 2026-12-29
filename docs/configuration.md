# Configuration

[Back to the README](../README.md)

## All settings

Copy `.env.example` to `.env` and change what you need. After a change run `docker compose up -d`.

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

## Email (SMTP)

By default every email goes to **Mailpit**, a local test inbox that is part of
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

## Privacy of "Surrounding area"

Opening it sends the area around the land (a box, not the
file or its names) to the public Overpass server. Set `SURROUNDINGS_ENABLED=false` if that is not
wanted; the land measurements never leave the computer.

## Satellite imagery

The map opens on **Esri World Imagery**, which works without a key. The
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

## External data

These services are asked only when someone starts a lookup or switches a layer on. The position of the land is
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

## Assistant (optional)

Without any setting, questions about a land are answered from the stored data. With a Claude API key
from https://platform.claude.com in `ASSISTANT_API_KEY`, people can choose an AI answer: the question and the stored
statements about that land are then sent to Anthropic. The key stays on the server. `ASSISTANT_MODEL` (default
`claude-opus-5-6`, which needs an account with 30-day data retention) and `ASSISTANT_QUESTIONS_PER_HOUR` (default 20 per
person) can be changed. If the model declines a question, the request falls back to another Claude model. AI text is always marked.

## OpenStreetMap tiles

The tiles come from the OpenStreetMap Foundation's servers, which are free for
light use under their [tile usage policy](https://operations.osmfoundation.org/policies/tiles/)
(no bulk downloading). For heavy or commercial use, use a commercial tile provider.

## Database password

The database password is only in `.env` (ignored by Git, not copied into the image) and is never
sent to the browser or written to the log.
