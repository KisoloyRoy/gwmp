# GWMP360 work management

One server runs the whole app: a Spring Boot server with the React web app built into it, and a PostgreSQL 16 database. Both run under Docker Compose.

## Run it on your server

You need Docker with Compose v2 (`docker compose version`).

1. Copy the example settings and fill them in:

   ```sh
   cp .env.example .env
   ```

   Set `DB_PASSWORD` (required) and generate it with `openssl rand -base64 24`. To create the first organisation, also set `ORG_NAME`, `ADMIN_NAME`, `ADMIN_EMAIL` and `ADMIN_PASSWORD` (at least 12 characters, generated the same way).

2. Start everything:

   ```sh
   docker compose up -d --build
   ```

3. Check it is up: `docker compose ps` shows `healthy` for both services, and `docker compose logs app` shows the organisation being created on the first start. If the app keeps restarting, run `docker compose logs app`: the error is printed there, for example a missing or too-short first-admin password.

The app listens on port 8080 of the server. The database has no published port and is reachable only by the app container.

## Required variables

| Variable | Required | Purpose |
| --- | --- | --- |
| `DB_PASSWORD` | yes | Password of the PostgreSQL user. Must not be empty. |
| `DB_USER` | no (default `work`) | PostgreSQL user name. The database itself is named `work`. |
| `ORG_NAME` | first start only | Name of the organisation to create. |
| `ADMIN_NAME` | first start only | Display name of the first admin. |
| `ADMIN_EMAIL` | first start only | Email of the first admin. Sign-in uses it. |
| `ADMIN_PASSWORD` | first start only | Password of the first admin, at least 12 characters. |
| `COOKIE_SECURE` | no (default `true`) | Set to `false` only for a trusted network without TLS. See below. |

### Changing DB_PASSWORD later

PostgreSQL applies `DB_PASSWORD` only when the data volume is first created. If you change it in `.env` afterwards, the app can no longer log in to the database. Put the old value back, or reset the database with `docker compose down -v`, which deletes all data. Do not change it on a running install unless you have a backup and accept a reset.

### First-admin variables

They are read at every start, but create anything only while the database has no organisation. Once one exists, restarts change nothing and a second organisation is never created. If some of the four are set and others are missing, the app still starts and logs a warning that names the missing variables. If the password is too short, the app stops at start-up with a message that does not show the password. Fix `.env` and run `docker compose up -d`.

`ADMIN_PASSWORD` is visible to anyone who can run `docker inspect` on the server until you blank it. After the first start, blank it in `.env` and run `docker compose up -d app`.

## First sign-in

Open the app address and sign in with `ADMIN_EMAIL` and `ADMIN_PASSWORD`. The first admin has every permission in the organisation and can add people, teams and grants on the Access page. After sign-in you land on a Home page that lists people and teams; use the Access entry in the navigation for grants.

On the server itself, `http://localhost:8080` works (see the next section for other computers).

## HTTPS and COOKIE_SECURE

Sign-in keeps the session in cookies marked `Secure`, and so does the CSRF cookie. Browsers send `Secure` cookies only over HTTPS, with one exception: `localhost`. So with the default `COOKIE_SECURE=true`, sign-in works only over HTTPS or on `localhost`. From another computer over plain HTTP (for example `http://192.168.1.20:8080`), sign-in appears to work and the next page logs you out again.

`COOKIE_SECURE` changes only these session and CSRF cookies. It does not change anything else in the app.

- **Recommended for any real deployment:** put TLS in front of the app, with a reverse proxy (Caddy, nginx, Traefik, or your load balancer) that terminates HTTPS and forwards to the app on port 8080. Keep `COOKIE_SECURE=true`.
- **Trusted network without TLS, or short-term testing only:** set `COOKIE_SECURE=false` in `.env` and run `docker compose up -d app`. People can then sign in over plain HTTP. Passwords and session cookies then travel unencrypted, so do not use this on a network you do not trust, and do not leave it that way for real use.

Plain HTTP on port 8080 also sends the first-admin password on the wire when that admin signs in. If you use a proxy on the same host, you can make the app reachable only from that host by changing `"8080:8080"` in `docker-compose.yml` to `"127.0.0.1:8080:8080"`.

## Back up and restore

The data lives in the Docker volume `dbdata`. Back up the database with `pg_dump` while the app runs. The commands read the user name from the database container, so they match `DB_USER`:

```sh
docker compose exec -T db sh -c 'pg_dump -U "$POSTGRES_USER" -d work' > backup-$(date +%F).sql
```

Keep the backup file somewhere safe: it contains every person's password hash, email and the activity log.

To restore into an empty database (after `docker compose down -v` and `docker compose up -d db`):

```sh
docker compose exec -T db sh -c 'psql -U "$POSTGRES_USER" -d work' < backup-2026-12-13.sql
```

Then start the app with `docker compose up -d app`. The first-admin variables do nothing, because the restored database already has an organisation.

## Upgrade and restart

```sh
git pull
docker compose up -d --build
```

Database migrations run automatically when the app starts. To restart only the app, use `docker compose restart app`. To stop everything and keep the data, use `docker compose down`. `docker compose down -v` deletes the data volume and is irreversible.

## Images and releases

The Dockerfile and compose file pin exact patch-level tags: `node:22.24.0-alpine3.24`, `eclipse-temurin:25.0.5.1_2-jdk-noble` and `-jre-noble`, and `postgres:16.16`. For a release, also pin the image digests (`image@sha256:...`) so a rebuild cannot change the base images.

## Single-page app routes

Plan 1 does not include an SPA fallback. Only `/`, `/index.html`, `/assets/**` and `/favicon.ico` are served as static files. Other non-API paths, including deep links such as `/access`, are denied by the security configuration. Open the app at `/` and navigate from there.

## Development

Run the database on your machine for the IDE or `./mvnw spring-boot:run`:

```sh
docker compose -f docker-compose.yml -f compose.dev.yml up -d db
```

This publishes PostgreSQL on `127.0.0.1:5432`. The server reads `DB_URL`, `DB_USER` and `DB_PASSWORD` from its environment and defaults to `work`/`work`; if your `.env` uses another `DB_PASSWORD`, export the same value in the shell that starts the server.

Server tests use Testcontainers and need a running Docker engine, but not the compose file:

```sh
cd server && ./mvnw test
```

The web app is in `web/`: `npm ci`, then `npm run dev` (proxies `/api` to `localhost:8080`).
