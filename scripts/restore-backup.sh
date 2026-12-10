#!/usr/bin/env bash
# =============================================================================
# manhwa-cloud DR Backup Restore & Integrity Verification Script
#
# Usage:
#   MANHWA_MASTER_KEY="<Base64-32-byte-key>" \
#     ./scripts/restore-backup.sh <encrypted_backup.db.enc> <output_restored.db>
#
# Prerequisites:
#   - Java 21+ and built backend JAR (backend/target/manhwa-cloud-*.jar)
#   - sqlite3 CLI (for post-restore PRAGMA integrity_check)
# =============================================================================
set -euo pipefail

if [[ $# -ne 2 ]]; then
    echo "Usage: MANHWA_MASTER_KEY=<base64-32B> $0 <encrypted_backup.db.enc> <output_restored.db>" >&2
    exit 1
fi

ENCRYPTED_FILE="$1"
OUTPUT_DB="$2"

if [[ -z "${MANHWA_MASTER_KEY:-}" ]]; then
    echo "ERROR: MANHWA_MASTER_KEY environment variable is required." >&2
    exit 1
fi

if [[ ! -f "${ENCRYPTED_FILE}" ]]; then
    echo "ERROR: Encrypted backup file not found: ${ENCRYPTED_FILE}" >&2
    exit 1
fi

if [[ -e "${OUTPUT_DB}" ]]; then
    echo "ERROR: Output DB path already exists (refusing to overwrite): ${OUTPUT_DB}" >&2
    exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
BACKEND_DIR="${PROJECT_ROOT}/backend"

echo "[1/3] Decrypting Tink StreamingAead backup: ${ENCRYPTED_FILE} -> ${OUTPUT_DB}"
(
    cd "${BACKEND_DIR}"
    mvn -q -DskipTests compile exec:java \
        -Dexec.mainClass="com.fnthero.manhwacloud.backup.BackupRestoreCli" \
        -Dexec.args="${ENCRYPTED_FILE} ${OUTPUT_DB}"
)

echo "[2/3] Verifying SQLite integrity via PRAGMA integrity_check..."
if command -v sqlite3 >/dev/null 2>&1; then
    INTEGRITY="$(sqlite3 "${OUTPUT_DB}" "PRAGMA integrity_check;")"
    if [[ "${INTEGRITY}" != "ok" ]]; then
        echo "ERROR: SQLite integrity_check failed: ${INTEGRITY}" >&2
        exit 2
    fi
    TABLES="$(sqlite3 "${OUTPUT_DB}" "SELECT COUNT(*) FROM sqlite_master WHERE type='table';")"
    echo "      integrity_check=ok (tables=${TABLES})"
else
    echo "WARN: sqlite3 CLI not installed; skipping PRAGMA integrity_check."
fi

echo "[3/3] Restore complete: ${OUTPUT_DB}"
echo "      Stop manhwa-cloud container, replace /data/db/manhwa.db (and remove old -wal/-shm), then restart."
