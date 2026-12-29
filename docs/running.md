# Running and maintaining

[Back to the README](../README.md)

## Everyday commands

```powershell
cd KML-Interactive-Map   # the folder of the project

docker compose up -d --build     # build (after code changes) and start
docker compose ps                # status: app and db should be "healthy"
docker compose logs -f app       # follow the application log (Ctrl+C to stop following)
docker compose logs db           # MySQL log
docker compose restart           # restart all containers (data is kept)
docker compose stop              # stop (data is kept)
docker compose start             # start again
docker compose down              # remove the containers (data is kept in the volumes)
Start-Process http://localhost:8090
```

**Never** run `docker compose down -v` unless you want to delete the database and all uploaded files.

## Backup

Back up the database and the files:

```powershell
docker compose exec db sh -c 'mysqldump -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" --no-tablespaces "$MYSQL_DATABASE" > /tmp/kml_map-backup.sql'
docker compose cp db:/tmp/kml_map-backup.sql ./kml_map-backup.sql
docker compose cp app:/app/data/uploads ./uploads-backup
docker compose cp app:/app/data/profile-pictures ./profile-pictures-backup
docker compose cp app:/app/data/documents ./documents-backup
```

## Development without Docker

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

## Troubleshooting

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
