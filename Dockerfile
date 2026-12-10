# =============================================================================
# Stage 1: Frontend Build (Vue 3 + Vite)
# =============================================================================
FROM node:22-slim AS frontend-builder
WORKDIR /workspace/frontend

COPY frontend/package*.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

# =============================================================================
# Stage 2: Backend Build (Java 21 + Spring Boot 3.4)
# =============================================================================
FROM maven:3.9-eclipse-temurin-21 AS backend-builder
WORKDIR /workspace/backend

COPY backend/pom.xml ./
RUN mvn -B -q dependency:go-offline

COPY backend/src ./src
COPY --from=frontend-builder /workspace/frontend/dist ./src/main/resources/static
RUN mvn -B package -DskipTests

# =============================================================================
# Stage 3: Multi-Arch Runtime (amd64 / arm64, Alpine)
# - Official 7-Zip (7zz, supports 7z/RAR5), libwebp-tools (cwebp), sqlite3
# =============================================================================
FROM eclipse-temurin:21-jre-alpine AS runtime

ENV TZ=Asia/Seoul \
    MANHWA_DATA_DIR=/data \
    JAVA_OPTS="-XX:+UseG1GC -XX:MaxRAMPercentage=70.0"

RUN set -eux; \
    apk add --no-cache \
        7zip \
        ca-certificates \
        curl \
        libavif-apps \
        libc6-compat \
        libwebp-tools \
        sqlite \
        tzdata; \
    if [ ! -x /usr/bin/7zz ] && [ -x /usr/bin/7z ]; then ln -s /usr/bin/7z /usr/local/bin/7zz; fi; \
    7zz i >/dev/null; \
    avifdec --version >/dev/null; \
    cwebp -version >/dev/null; \
    sqlite3 --version >/dev/null

WORKDIR /app
COPY --from=backend-builder /workspace/backend/target/manhwa-cloud-*.jar /app/app.jar

ARG MANHWA_UID=1000
ARG MANHWA_GID=1000

RUN addgroup -g "${MANHWA_GID}" -S manhwa \
    && adduser -u "${MANHWA_UID}" -S -G manhwa manhwa \
    && mkdir -p /data/db /data/thumbnails /data/cache/.tmp /data/watch /data/backups /data/local-storage \
    && chown -R "${MANHWA_UID}:${MANHWA_GID}" /app /data

USER manhwa

VOLUME ["/data"]
EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
    CMD curl -fsS http://localhost:8080/api/health || exit 1

ENTRYPOINT ["sh", "-c", "exec java ${JAVA_OPTS} -jar /app/app.jar"]
