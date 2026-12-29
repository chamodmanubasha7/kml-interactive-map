# Contributing

Thank you for your interest in KML Interactive Map.

The project has no open-source license yet (see [License](README.md#license)). Please open an issue before you start on a larger
change, so that we can agree on it first.

## Report a problem

Open an issue with:

- what you did, what you expected and what happened
- the browser and operating system
- the message on the page and the matching lines of `docker compose logs app`
- a small sample file, if the problem depends on a file

Remove passwords, keys, email addresses and private land data before you post. If you found a security problem, do not describe
it in public: open an issue that only asks for a private contact.

## Set up the project

Follow [Installation and setup](README.md#installation-and-setup). To work without rebuilding the image each time, see
[Development without Docker](docs/running.md#development-without-docker).

## Propose a change

1. Fork the repository and create a branch, for example `fix/csv-import` or `feature/admin-page`.
2. Make one change per pull request.
3. Add or update unit tests for changed behaviour.
4. Run `./mvnw test`, and `docker compose up -d --build` to try the change in the browser.
5. Update the documentation in the same pull request.
6. Describe what changed, why, and how you tested it. Add screenshots for changes on a page.

## Rules of the code

**Data**

- Never change an uploaded original file. Edits are new versions.
- Never invent values. Show the source of a value, and say so when it is missing.
- Do not present a boundary or a measurement as an official survey.
- Schema changes must keep existing data: use `CREATE TABLE IF NOT EXISTS` and additions that are safe to run again.

**Security**

- Check rights on the server for every land and project (`AccessService`).
- Keep secrets in `.env`. Never put them in the code, the browser or the log.
- Keep the CSRF token on all requests that change data.

**Style**

- Java 21, constructor injection, small services, errors through `ApiException`.
- Plain JavaScript modules, without a framework or build step. Libraries go into `static/vendor`, not on a CDN.
- Pages must work with the keyboard, on small screens and with reduced motion.
- Ask before you add a library.
