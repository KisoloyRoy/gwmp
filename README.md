# GWMP360 work management

One server runs the whole app: a Spring Boot server with the React web app built into it, and a PostgreSQL 16 database. Both run under Docker Compose.

## Run it on your server

You need Docker with Compose v2 (`docker compose version`).

1. Copy the example settings and fill them in:

   ```sh
   cp .env.example .env
   ```

   Set `DB_PASSWORD` to a long random value. To create the first organisation, also set `ORG_NAME`, `ADMIN_NAME`, `ADMIN_EMAIL` and `ADMIN_PASSWORD`.

2. Start everything:

   ```sh
   docker compose up -d --build
   ```

3. Check it is up: `docker compose ps` shows `healthy` for both services, and `docker compose logs app` shows the organisation being created on the first start.

The app listens on port 8080 of the server. The database has no published port and is reachable only by the app container.

## Required variables

| Variable | Required | Purpose |
| --- | --- | --- |
| `DB_PASSWORD` | yes | Password of the PostgreSQL user. |
| `DB_USER` | no (default `work`) | PostgreSQL user name. |
| `ORG_NAME` | first start only | Name of the organisation to create. |
| `ADMIN_NAME` | first start only | Display name of the first admin. |
| `ADMIN_EMAIL` | first start only | Email of the first admin. Sign-in uses it. |
| `ADMIN_PASSWORD` | first start only | Password of the first admin, at least 12 characters. |

The first-admin variables are read at every start, but they create anything only while the database has no organisation. Once one exists, restarts change nothing and a second organisation is never created. If the four are set but the password is too short, the app stops at start-up with a message that does not show the password. Fix `.env` and run `docker compose up -d`.

After the first start, blank `ADMIN_PASSWORD` in `.env` so the password is not kept on disk.

## First sign-in

Open the app address and sign in with `ADMIN_EMAIL` and `ADMIN_PASSWORD`. The first admin has every permission in the organisation and can add people, teams and grants on the Access page.

On the server itself, `http://localhost:8080` works. From another computer, see the next section first.

## HTTPS is required for other computers

Sign-in keeps the session in a cookie marked `Secure`, so the browser sends it only over HTTPS. Browsers make one exception: `localhost`. Over plain HTTP from another machine (for example `http://192.168.1.20:8080`), sign-in appears to work but the next page logs you out again.

So for use from other computers, put TLS in front of the app: a reverse proxy (Caddy, nginx, Traefik, or your load balancer) that terminates HTTPS and forwards to `app:8080` on the host. Do not expose plain HTTP on the network. If the proxy runs on the same host, you can limit the published port to the local machine by changing `"8080:8080"` in `docker-compose.yml` to `"127.0.0.1:8080:8080"`.

## Back up and restore

The data lives in the Docker volume `dbdata`. Back up the database with `pg_dump` while the app runs:

```sh
docker compose exec -T db pg_dump -U work -d work > backup-$(date +%F).sql
```

Keep the backup file somewhere safe: it contains every person's password hash, email and the activity log.

To restore into an empty database (after `docker compose down -v` and `docker compose up -d db`):

```sh
docker compose exec -T db psql -U work -d work < backup-2026-12-13.sql
```

Then start the app with `docker compose up -d app`. The first-admin variables do nothing, because the restored database already has an organisation.

## Upgrade and restart

```sh
git pull
docker compose up -d --build
```

Database migrations run automatically when the app starts. To restart only the app, use `docker compose restart app`. To stop everything and keep the data, use `docker compose down`. `docker compose down -v` deletes the data volume and is irreversible.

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
