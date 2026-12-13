# Mungge

**한국어** · [English](README.en.md)

<img src="frontend/public/favicon.svg" alt="" width="64" height="64">

Mungge는 내 PC나 NAS에 있는 만화·웹툰 파일을 정리하고 브라우저에서 읽는 개인 서재 서버입니다. 파일이 들어 있는 폴더를 연결하면 작품과 회차를 등록하고, PC와 모바일에서 같은 계정으로 읽던 위치를 이어갈 수 있습니다.

- **폴더에서 가져오기** — `CBZ`, `ZIP`, `CBR`, `RAR`, `CB7`, `7Z` 파일을 스캔합니다.
- **만화와 웹툰 읽기** — 왼쪽부터 또는 오른쪽부터 페이지를 넘기고, 한 쪽·두 쪽 보기와 세로 스크롤을 선택할 수 있습니다.
- **서재 정리** — 읽기 목록, 태그, 스마트 필터로 작품을 모아보고 OPDS 1.2로 외부 리더에 연결할 수 있습니다.
- **저장 위치 선택** — 로컬 디스크를 기본으로 사용하며, 라이브러리별로 Google Drive 암호화 저장을 선택할 수 있습니다.

## Docker로 설치하기

서버에 Git, OpenSSL, Docker, Docker Compose 2.24.0 이상이 필요합니다. Docker가 프런트엔드와 백엔드를 함께 빌드하므로 서버에 Java나 Node.js를 따로 설치할 필요는 없습니다. [Docker Compose 설치 안내](https://docs.docker.com/compose/install/) · [Compose 버전 요구사항](https://docs.docker.com/compose/how-tos/environment-variables/set-environment-variables/#additional-information-1)

### 1. 내려받고 환경 변수 설정하기

```sh
git clone https://github.com/fatherpanda/Mungge.git
cd Mungge
cp .env.example .env
mkdir -p data/watch

openssl rand -base64 32
openssl rand -hex 32
```

`.env`를 열고 첫 번째 출력값을 `MANHWA_MASTER_KEY`에, 두 번째 출력값을 `MANHWA_JWT_SECRET`에 붙여 넣습니다. `MANHWA_JWT_SECRET`은 32바이트 이상이어야 하며, 비어 있거나 32바이트 미만이면 서버 기동이 즉시 중단됩니다. `MANHWA_MASTER_KEY`는 암호화된 파일과 백업을 복원하는 데 필요하므로 따로 안전하게 보관하세요. 첫 설치는 Google Drive 항목을 비워 두고 진행할 수 있습니다.

### 2. 서버 시작하기

```sh
docker compose up -d --build
docker compose ps
```

컨테이너 상태가 `healthy`가 되면 서버에서 [http://localhost:8080](http://localhost:8080)을 열고 최초 관리자 계정을 만듭니다. 다른 기기에서는 `localhost` 대신 설치한 PC나 NAS의 주소를 사용합니다. `8080` 포트가 이미 사용 중이면 `.env`의 `MANHWA_PORT`를 바꾼 뒤 해당 포트로 접속합니다.

### 3. 첫 작품 등록하기

1. 설치 폴더의 `data/watch/`에 만화 압축 파일을 넣습니다.
2. Mungge의 **설정 → 라이브러리 → + 라이브러리 추가**에서 이름과 유형을 선택합니다. **폴더 (Watch 경로)**에는 컨테이너 안에서 보이는 `/data/watch`를 입력하고 저장합니다.
3. 추가한 항목의 **라이브러리 스캔** 버튼을 누릅니다. 스캔이 끝나면 **서재**에서 작품을 열 수 있습니다.

이미 NAS에 만화 폴더가 있다면 [compose.yaml](compose.yaml)의 `volumes`에 `- /path/to/comics:/comics:ro`처럼 별도 마운트를 추가할 수 있습니다. 앞부분을 실제 호스트 경로로 바꾸고 `docker compose up -d`를 실행한 뒤 라이브러리의 감시 경로에 `/comics`를 입력합니다.

## 설치 후 관리

- **상태와 로그** — `/api/health`에서 서버 상태를 확인하고, 시작에 실패하면 `docker compose logs manhwa-cloud`로 원인을 확인합니다.
- **리버스 프록시** — 프록시를 쓰는 경우 `.env`의 `MANHWA_TRUSTED_PROXY_PATTERN`에 앱에서 보이는 프록시 IP만 매칭하는 정규식(예: `192[.]0[.]2[.]10`)을 설정합니다. 외부에서 받은 전달 헤더를 프록시에서 제거하고, 프록시가 확인한 클라이언트 주소와 접속 정보로 `X-Forwarded-For`, `X-Forwarded-Proto`, `X-Forwarded-Host`, `X-Forwarded-Port`를 넣도록 구성합니다. 기본값은 직접 접속용이며 전달 헤더를 사용하지 않습니다.
- **중지와 백업** — `docker compose down`으로 서버를 중지합니다. 데이터베이스와 앱 데이터는 설치 폴더의 `data/`에 보관됩니다. 백업할 때는 이 폴더와 `.env`, 별도로 마운트한 만화 폴더도 챙기세요.
- **비루트 컨테이너와 기존 볼륨 호환성 (NAS 업그레이드)** — 컨테이너는 비루트 `manhwa` 계정(기본 `UID:GID = 1000:1000`, `.env`의 `MANHWA_UID`/`MANHWA_GID`로 변경 가능)으로 실행됩니다. 이전 `root:root` 이미지에서 업그레이드할 때는 쓰기 경로(`data/db`, `data/cache`, `data/thumbnails`, `data/backups`, `data/local-storage`)의 소유권을 먼저 확인하고 필요 시 조정한 뒤 기동하세요:
  ```sh
  ls -ldn data data/db data/cache data/thumbnails data/backups data/local-storage
  docker compose down
  sudo chown -R 1000:1000 data
  docker compose up -d
  ```
  권한 오류(`Permission denied` / `SQLITE_READONLY`)가 발생하면 위 `chown` 명령으로 소유권을 맞춘 뒤 컨테이너를 다시 시작합니다.
- **Google Drive** — **설정 → Google Drive · 캐시**에서 표시된 리디렉션 URI를 Google Cloud OAuth 설정에 등록합니다. 발급한 Client ID와 Client Secret을 Mungge에 저장하고 계정을 연결한 뒤, 원하는 라이브러리에서 **클라우드(Google Drive) 암호화 연동**을 켭니다.
- **외부 리더** — **설정 → 계정 · OPDS**에서 카탈로그 주소를 복사하고 API 키를 발급합니다.
