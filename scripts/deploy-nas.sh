#!/usr/bin/env bash
set -euo pipefail

# =============================================================================
# manhwa-cloud NAS (x86_64) Build & Deploy Script
# =============================================================================
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

# Set these variables in the shell or in a local scripts/.env.local file.
if [[ -f "${SCRIPT_DIR}/.env.local" ]]; then
  source "${SCRIPT_DIR}/.env.local"
fi

: "${NAS_USER:?Set NAS_USER to the NAS SSH account}"
: "${NAS_HOST:?Set NAS_HOST to the NAS hostname or address}"
: "${NAS_BASE_DIR:?Set NAS_BASE_DIR to the deployment directory on the NAS}"
: "${NAS_WATCH_DIR:?Set NAS_WATCH_DIR to the comic directory on the NAS}"
: "${NAS_WEB_DIR:?Set NAS_WEB_DIR to the webtoon directory on the NAS}"
NAS_SSH="${NAS_USER}@${NAS_HOST}"

NAS_PORT="${NAS_PORT:-1213}"
IMAGE_NAME="${IMAGE_NAME:-manhwa-cloud:latest}"
MANHWA_UID="${MANHWA_UID:-1000}"
MANHWA_GID="${MANHWA_GID:-1000}"

echo "=================================================="
echo "  manhwa-cloud NAS Deploy"
echo "=================================================="
echo "Target NAS   : ${NAS_SSH}"
echo "NAS Base Dir : ${NAS_BASE_DIR}"
echo "Watch Folder : ${NAS_WATCH_DIR} -> /data/test"
echo "Webtoon      : ${NAS_WEB_DIR} -> /data/web"
echo "Port         : ${NAS_PORT}:8080"
echo "Container ID : ${MANHWA_UID}:${MANHWA_GID} (non-root manhwa)"
echo "Image        : ${IMAGE_NAME} (linux/amd64)"
echo "=================================================="

echo ">>> [1/5] Building linux/amd64 Docker image locally..."
cd "${PROJECT_ROOT}"
docker buildx build \
  --platform linux/amd64 \
  --build-arg "MANHWA_UID=${MANHWA_UID}" \
  --build-arg "MANHWA_GID=${MANHWA_GID}" \
  -t "${IMAGE_NAME}" \
  --load .

echo ">>> [2/5] Preparing NAS directory, volume ownership (${MANHWA_UID}:${MANHWA_GID}), & compose.yaml / .env..."
ssh -o BatchMode=yes -o ConnectTimeout=5 "${NAS_SSH}" "
  set -e
  mkdir -p '${NAS_BASE_DIR}/data/db' \
           '${NAS_BASE_DIR}/data/cache/.tmp' \
           '${NAS_BASE_DIR}/data/thumbnails' \
           '${NAS_BASE_DIR}/data/backups' \
           '${NAS_BASE_DIR}/data/local-storage' \
           '${NAS_BASE_DIR}/data/watch'
  mkdir -p '${NAS_WATCH_DIR}'
  mkdir -p '${NAS_WEB_DIR}'

  # Pre-check writable data paths for legacy root:root ownership mismatch before non-root container startup
  MISMATCH=\$(find '${NAS_BASE_DIR}/data' -maxdepth 2 \\( ! -user '${MANHWA_UID}' -o ! -group '${MANHWA_GID}' \\) 2>/dev/null | head -n 5 || true)
  if [ -n \"\${MISMATCH}\" ]; then
    echo 'Detected ownership mismatch under ${NAS_BASE_DIR}/data (expected ${MANHWA_UID}:${MANHWA_GID}):'
    echo \"\${MISMATCH}\"
    if chown -R '${MANHWA_UID}:${MANHWA_GID}' '${NAS_BASE_DIR}/data' 2>/dev/null; then
      echo 'Adjusted ownership of ${NAS_BASE_DIR}/data to ${MANHWA_UID}:${MANHWA_GID}.'
    else
      echo 'ERROR: Unable to chown ${NAS_BASE_DIR}/data automatically (likely owned by root:root).' >&2
      echo 'Run on NAS before deploying:' >&2
      echo '  cd ${NAS_BASE_DIR} && docker compose down && sudo chown -R ${MANHWA_UID}:${MANHWA_GID} ${NAS_BASE_DIR}/data' >&2
      exit 1
    fi
  fi

  if [ ! -f '${NAS_BASE_DIR}/.env' ]; then
    MASTER_KEY=\$(openssl rand -base64 32)
    JWT_SECRET=\$(openssl rand -base64 48 | tr -d '\n')
    cat > '${NAS_BASE_DIR}/.env' <<EOF
MANHWA_PORT=${NAS_PORT}
TZ=Asia/Seoul
MANHWA_DATA_DIR=/data
MANHWA_UID=${MANHWA_UID}
MANHWA_GID=${MANHWA_GID}
JAVA_OPTS=-Xms256m -Xmx1g -XX:+UseG1GC

MANHWA_CACHE_MAX_GB=30
MANHWA_CACHE_TTL_DAYS=7
MANHWA_CACHE_MIN_FREE_GB=5

MANHWA_MASTER_KEY=\${MASTER_KEY}
MANHWA_JWT_SECRET=\${JWT_SECRET}

GOOGLE_CLIENT_ID=
GOOGLE_CLIENT_SECRET=
GOOGLE_REDIRECT_URI=http://${NAS_HOST}:${NAS_PORT}/api/admin/gdrive/callback
EOF
    chmod 600 '${NAS_BASE_DIR}/.env'
    echo 'Created new .env with generated MASTER_KEY and JWT_SECRET.'
  else
    echo 'Existing .env preserved.'
    EXISTING_JWT=\$(grep -E '^MANHWA_JWT_SECRET=' '${NAS_BASE_DIR}/.env' | head -n 1 | cut -d'=' -f2- | tr -d '\r')
    if [ \${#EXISTING_JWT} -lt 32 ]; then
      echo 'ERROR: MANHWA_JWT_SECRET in ${NAS_BASE_DIR}/.env must be at least 32 bytes.' >&2
      echo 'Generate one with: openssl rand -hex 32' >&2
      exit 1
    fi
  fi

  cat > '${NAS_BASE_DIR}/compose.yaml' <<'EOF'
services:
  manhwa-cloud:
    image: manhwa-cloud:latest
    container_name: manhwa-cloud
    user: \"\${MANHWA_UID:-${MANHWA_UID}}:\${MANHWA_GID:-${MANHWA_GID}}\"
    restart: unless-stopped
    ports:
      - \"\${MANHWA_PORT:-1213}:8080\"
    env_file:
      - .env
    environment:
      TZ: \${TZ:-Asia/Seoul}
      MANHWA_DATA_DIR: /data
      MANHWA_CACHE_MAX_GB: \${MANHWA_CACHE_MAX_GB:-30}
      MANHWA_CACHE_TTL_DAYS: \${MANHWA_CACHE_TTL_DAYS:-7}
      MANHWA_CACHE_MIN_FREE_GB: \${MANHWA_CACHE_MIN_FREE_GB:-5}
      MANHWA_JWT_SECRET: \${MANHWA_JWT_SECRET:?MANHWA_JWT_SECRET must be configured with at least 32 bytes}
      MANHWA_MASTER_KEY: \${MANHWA_MASTER_KEY}
      GOOGLE_CLIENT_ID: \${GOOGLE_CLIENT_ID:-}
      GOOGLE_CLIENT_SECRET: \${GOOGLE_CLIENT_SECRET:-}
      GOOGLE_REDIRECT_URI: \${GOOGLE_REDIRECT_URI:-http://${NAS_HOST}:${NAS_PORT}/api/admin/gdrive/callback}
      JAVA_OPTS: \${JAVA_OPTS:--Xms256m -Xmx1g -XX:+UseG1GC}
    volumes:
      - ./data:/data
      - \"${NAS_WATCH_DIR}:/data/test\"
      - \"${NAS_WEB_DIR}:/data/web\"
    healthcheck:
      test: [\"CMD\", \"curl\", \"-fsS\", \"http://localhost:8080/api/health\"]
      interval: 30s
      timeout: 5s
      retries: 3
      start_period: 30s
EOF
"

echo ">>> [3/5] Streaming Docker image to NAS..."
docker save "${IMAGE_NAME}" \
  | gzip -c \
  | ssh "${NAS_SSH}" "export PATH=\$PATH:/usr/local/bin; gunzip -c | docker load"

echo ">>> [4/5] Starting container via docker compose..."
ssh "${NAS_SSH}" "
  export PATH=\$PATH:/usr/local/bin
  cd '${NAS_BASE_DIR}'
  docker compose up -d --force-recreate
"

echo ">>> [5/5] Waiting for healthcheck..."
for i in $(seq 1 30); do
  if curl -fsS "http://${NAS_HOST}:${NAS_PORT}/api/health" >/dev/null 2>&1; then
    echo ">>> Healthcheck OK: http://${NAS_HOST}:${NAS_PORT}/api/health"
    curl -fsS "http://${NAS_HOST}:${NAS_PORT}/api/health"
    echo ""
    exit 0
  fi
  sleep 2
done

echo "WARNING: Healthcheck did not pass within 60s. Recent container logs:"
ssh "${NAS_SSH}" "export PATH=\$PATH:/usr/local/bin; docker logs --tail 60 manhwa-cloud"
exit 1
