# Mungge

[한국어](README.md) · **English**

<img src="frontend/public/favicon.svg" alt="" width="64" height="64">

Mungge is a self-hosted library and web reader for manga, comics, and webtoons. Connect folders on your computer or NAS to organize your collection into series and chapters. Sign in with the same account on desktop and mobile to pick up where you left off.

- **Import from folders** — Scan `CBZ`, `ZIP`, `CBR`, `RAR`, `CB7`, and `7Z` archives.
- **Read in your preferred layout** — Choose left-to-right or right-to-left page turns, single-page or two-page spreads, or vertical scrolling for webtoons.
- **Organize your collection** — Use reading lists, tags, and saved filters. Connect compatible reader apps via OPDS 1.2.
- **Choose where to store your books** — Use local storage or enable encrypted Google Drive storage for individual libraries.

## Install with Docker

Install Git, OpenSSL, Docker, and Docker Compose 2.24.0 or later on the host. Docker builds the frontend and backend together. [Docker Compose installation](https://docs.docker.com/compose/install/) · [Compose version requirement](https://docs.docker.com/compose/how-tos/environment-variables/set-environment-variables/#additional-information-1)

### 1. Download Mungge and configure it

```sh
git clone https://github.com/fatherpanda/Mungge.git
cd Mungge
cp .env.example .env
mkdir -p data/watch

openssl rand -base64 32
openssl rand -hex 32
```

Open `.env` and set `MANHWA_MASTER_KEY` to the output of `openssl rand -base64 32` and `MANHWA_JWT_SECRET` to the output of `openssl rand -hex 32`. `MANHWA_JWT_SECRET` must be at least 32 bytes; startup fails fast if it is missing or shorter than 32 bytes. Keep a separate copy of `MANHWA_MASTER_KEY` somewhere safe. It is required to restore encrypted files and backups. Leave the Google Drive settings empty for a local-only installation.

### 2. Start the server

```sh
docker compose up -d --build
docker compose ps
```

Once Compose reports the container as `healthy`, open [localhost:8080](http://localhost:8080) on the host and create the first administrator account. On another device, use the address of the computer or NAS running Mungge in place of `localhost`. If port `8080` is already in use, set `MANHWA_PORT` in `.env` to a free port and use that port in your browser.

### 3. Import your first comic

1. Copy a comic archive into `data/watch/` in the installation directory.
2. In Mungge, open **Settings (설정) → Libraries (라이브러리) → Add Library (+ 라이브러리 추가)**. Give the library a name, select its type, and enter `/data/watch` in the **Watch folder** field (`폴더 (Watch 경로)`). Save the library.
3. Click **Scan Library (라이브러리 스캔)** on the new library. When the scan finishes, open the comic from **Library (서재)**.

To use an existing folder on your NAS, add a mount such as `- /path/to/comics:/comics:ro` under `services.manhwa-cloud.volumes`. Replace `/path/to/comics` with the actual path on the Docker host. Run `docker compose up -d` and set the library's watch folder to `/comics`. [Compose configuration](compose.yaml)

## Manage your installation

- **Health and logs** — Use `/api/health` to check the server. If it fails to start, run `docker compose logs manhwa-cloud`.
- **Reverse proxy** — Set `MANHWA_TRUSTED_PROXY_PATTERN` in `.env` to a regular expression that matches only the proxy IP addresses seen by Mungge, such as `192[.]0[.]2[.]10`. Configure the edge proxy to strip incoming forwarded headers and set `X-Forwarded-For`, `X-Forwarded-Proto`, `X-Forwarded-Host`, and `X-Forwarded-Port` from the connection it received. Direct connections use the default configuration, which ignores forwarded headers.
- **Stop and back up** — Run `docker compose down` to stop the server. Back up `data/`, which holds the database and app data, along with `.env` and any comic folders you mounted separately.
- **Non-root container & existing volume ownership (NAS upgrades)** — The container runs as non-root user `manhwa` (default `UID:GID = 1000:1000`, configurable via `MANHWA_UID` and `MANHWA_GID` in `.env`). When upgrading from a legacy `root:root` image, inspect writable paths (`data/db`, `data/cache`, `data/thumbnails`, `data/backups`, `data/local-storage`) and adjust ownership before starting:
  ```sh
  ls -ldn data data/db data/cache data/thumbnails data/backups data/local-storage
  docker compose down
  sudo chown -R 1000:1000 data
  docker compose up -d
  ```
  If you encounter `Permission denied` or `SQLITE_READONLY` errors on startup, stop the container, run the `chown` command above to align ownership with `MANHWA_UID:MANHWA_GID`, and start it again.
- **Google Drive** — Open **Settings (설정) → Google Drive & Cache (Google Drive · 캐시)**. Register the displayed redirect URI in your Google Cloud OAuth configuration. Save the client ID and client secret in Mungge, connect your Google account, and enable encrypted Google Drive storage in the library you want to sync.
- **External readers** — Open **Settings (설정) → Account & OPDS (계정 · OPDS)** to copy the catalog URL and generate an API key.
