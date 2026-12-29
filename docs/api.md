# REST API

[Back to the README](../README.md)

Base address `http://localhost:8090`. Interactive documentation: **/swagger-ui.html**
(OpenAPI JSON: `/v3/api-docs`). Postman: import [the collection](../postman/KML-Interactive-Map.postman_collection.json).

Everything except health, the account recovery requests and `GET /api/auth/session` needs a
signed-in account (401 `NOT_AUTHENTICATED` otherwise). Files, search and
statistics only cover the account's own data; lands also include those shared through a project or a private link.

Requests that change data (POST, PUT, PATCH, DELETE) must send the CSRF token (the value of the
`XSRF-TOKEN` cookie in the `X-XSRF-TOKEN` header; 403 `CSRF_TOKEN_INVALID` otherwise) and
`X-Requested-With: XMLHttpRequest` (403 `MISSING_REQUEST_HEADER`). The Postman collection does both.

## Accounts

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

## Files and land

Files belong to the signed-in account. Lands can also be shared with it.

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

## Editing a land

Needs the right to edit. A save on top of a newer version is refused.

| Method | Path | Answer |
|---|---|---|
| PUT | `/api/lands/{id}` | saves name and details as a new version |
| GET / PUT | `/api/lands/{id}/geometry` | the current boundary as GeoJSON / saves a changed one as a new version |
| POST | `/api/lands/{id}/validate-geometry` | checks a boundary and measures it, saves nothing |
| GET | `/api/lands/{id}/history`, `/history/{version}` | all versions / one version |
| POST | `/api/lands/{id}/restore/{version}` | makes an earlier version current again, as a new version |
| GET | `/api/lands/{id}/download/original`, `/updated-kml`, `/geojson` | the original KML, the edited land as KML, the land as GeoJSON |

## Platform

Rights are checked for every land and project; bodies and answers are in Swagger UI and in the Postman collection.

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

## Errors

Every error is JSON: `{"status": 400, "error": "INVALID_XML", "message": "...", "path": "...", "timestamp": "...", "details": {...}}`.

## Example

PowerShell with `curl.exe` (not the PowerShell alias `curl`): a cookie file keeps the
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
