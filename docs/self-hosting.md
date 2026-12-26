# 직접 띄울 때 필요한 것

이 저장소를 받아 자기 환경에 띄우는 사람이 읽는다.
기술 스택과 주요 환경 변수를 이 문서가 갖는다.
단계별 설치 안내는 아직 없다.
Hermes 에 설치하는 묶음과 그때 받는 값은 [`hermes/README.md`](../hermes/README.md) 가 갖는다.

## 기술 스택

버전은 이 문서에 적지 않는다. 런타임은 루트 `.tool-versions`, backend 라이브러리는 `backend/gradle/libs.versions.toml`, web 라이브러리는 `web/package.json`, MySQL 은 `scripts/checks/migrations/check-mysql-migration.ts` 의 이미지가 갖는다.

| 대상 | 선택 |
| --- | --- |
| Backend | Spring Boot, Java, Gradle Kotlin DSL |
| DB | MySQL (운영), H2 (테스트) |
| Migration | Flyway |
| Web | Next.js, React, TypeScript, Tailwind |
| 로그인 | NextAuth Google OAuth |

## 개별 실행

전체 검사는 [`AGENTS.md`](../AGENTS.md) 의 「확인」 절이 갖는다.
한 쪽만 돌릴 때는 아래와 같다. 각 줄은 저장소 root 에서 따로 돈다.

```bash
# cwd: 저장소 root
(cd backend && ./gradlew test)
(cd web && pnpm install && pnpm typecheck)
```

`pnpm build` 는 자리표시자 환경 변수가 있어야 통과한다. 그 값은 `web/Dockerfile` 의 build 단계가 갖는다.

## 환경 변수

아래 표는 주요 변수만 적는다.
전체 목록은 Backend 의 `backend/core/src/main/resources/application.yml` 과 Web 의 `web/.env.example` 이 갖는다.

| 이름 | 쓰는 곳 | 설명 |
| --- | --- | --- |
| `ASSISTANT_JWT_SECRET` | 양쪽 | 웹이 발급하고 Control Plane 이 검증하는 토큰의 HMAC 비밀값 |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | Backend | 데이터베이스 접속 값 |
| `EVAL_DB_URL`, `EVAL_DB_USERNAME`, `EVAL_DB_PASSWORD` | Backend | 관리자 품질 평가의 결과를 옮길 데이터베이스의 접속 값. 위 데이터베이스와 이름과 계정을 나눈다. 지금은 표만 만들고 결과는 위 데이터베이스에 쓰므로, 비우거나 닿지 못해도 비서와 평가가 모두 돈다 |
| `AUTH_GOOGLE_ID`, `AUTH_GOOGLE_SECRET`, `AUTH_SECRET` | Web | Google OAuth 클라이언트와 NextAuth 세션 암호화 key |
| `CONTROL_PLANE_BASE_URL` | Web | Control Plane 주소 |
| `APP_NAME` | Web | 화면 제목이 없을 때의 휴대폰 위 막대, 로그인 화면, 브라우저 제목에 보일 앱 이름. 웹 서버가 실행할 때 읽으므로 이미지를 다시 빌드하지 않고 바꾼다. 비우면 `fos-assistant` |
| `ASSISTANT_FIRST_ADMIN_EMAIL`, `ASSISTANT_FIRST_ADMIN_DISPLAY_NAME`, `ASSISTANT_FIRST_ADMIN_HERMES_PROFILE` | Backend | 첫 관리자의 메일 주소, 표시 이름, 기본 profile 이름. 허용 목록이 비었을 때만 기동하며 한 번 넣는다. 셋이 모두 있어야 넣고, 목록에 누가 있으면 보지 않는다. 동작은 [`docs/features/platform/users/flow.md`](features/platform/users/flow.md) 의 "아무도 없을 때" 절이 갖는다 |
| `ASSISTANT_DATA_ENCRYPTION_KEK_FILE` | Backend | 대화 본문과 기억의 제목·본문을 암호화하는 데이터 key 를 감싸는 KEK 목록 파일. 한 줄에 `<id>:<base64 32바이트>`. 데이터베이스 백업과 다른 자리에 두고 소유자만 읽게 한다. 잃으면 암호화한 대화와 기억을 되찾지 못한다. 비우면 새 대화와 기억을 평문으로 저장한다 |
| `ASSISTANT_DATA_ENCRYPTION_ACTIVE_KEK_ID` | Backend | 새 데이터 key 를 감쌀 KEK 의 id. KEK 를 바꿀 때 파일에 새 key 를 더하고 이 값을 바꿔 기동한다 |
| `ASSISTANT_DATA_ENCRYPTION_REQUIRED` | Backend | `true` 면 KEK 가 없을 때 기동하지 않는다. 기본 `false` |
| `ASSISTANT_DATA_ENCRYPTION_BACKFILL` | Backend | KEK 를 넣기 전에 저장한 옛 줄(메시지 본문, 대화 제목, 위임 답, 예약 작업)을 고치는 배치의 방향. `SEAL`(기본)은 평문을 암호화하고, `UNSEAL` 은 암호문을 평문으로 되돌리고, `OFF` 는 돌지 않는다. `UNSEAL` 은 암호화한 본문을 모르는 옛 버전으로 내리기 직전에만 켠다. 그동안에도 새 메시지는 계속 암호화되므로 내리기 전에 새 쓰기를 멈춘다. 기억의 제목, 본문, 요약은 이 배치의 대상이 아니고, 기동할 때 암호화하는 작업도 없다. KEK 를 넣기 전에 저장한 기억은 평문으로 남아 그대로 읽히며, KEK 를 넣은 뒤 그 기억을 고칠 때 암호화된다. 고치지 않은 기억과 이미 평문으로 저장된 지난 버전은 계속 평문이다 |
| `ASSISTANT_DATA_ENCRYPTION_BACKFILL_BATCH` | Backend | 위 배치가 한 번에 칸마다 고치는 줄 수. 기본 `200`. 주기는 `ASSISTANT_DATA_ENCRYPTION_BACKFILL_CRON`(기본 매분)이다 |
| `HERMES_PROFILE_KEY_DIR` | Backend | profile 이름으로 된 key 파일이 들어 있는 디렉터리 |
| `HERMES_DASHBOARD_BASE_URL` | Backend | profile 을 만드는 Hermes 대시보드 주소 |
| `HERMES_DASHBOARD_TOKEN` | Backend | 그 대시보드가 기계에게 여는 경로에 보낼 토큰 |
| `CONNECTOR_OPS_TOKEN` | Backend | 운영 정기 작업이 공유 gateway 재시작 조회(`GET /internal/ops/connector-restart`)에 보낼 토큰. 비우면 조회를 늘 거절한다 |
| `DEPLOY_OPS_TOKEN` | Backend | 운영 배포가 받지 않기 켜기, 조회, 풀기(`/internal/ops/deploy-intake/**`)와 브라우저 이미지 조회(`/internal/ops/browser-images`)에 보낼 토큰. 비우면 늘 거절한다. 뜻은 [무중단 배포 설계](features/platform/zero-downtime-deploy/design.md) 가 갖는다 |
| `ASSISTANT_BROWSER_IMAGE_COMMIT` | Backend | 사용자 브라우저 이미지를 빌드한 commit(40자리). 값이 있는데 40자리 소문자 16진수가 아니면 기동이 실패한다. 비우면 켜진 브라우저의 이미지 태그와 commit 을 비교하지 않는다. 뜻은 [브라우저 서비스 설계](features/browser/browser-service/design.md) 의 "버전 맞추기" 가 갖는다 |
| `HERMES_SHARED_LISTENER_BASE_URL` | Backend | profile 접두를 붙여 부르는 공유 listener 주소 |
| `ASSISTANT_PRICING_CATALOG` | Backend | models.dev 가격표 파일. Control Plane 이 하루 한 번 받아 바꾸므로 그 디렉터리를 쓸 수 있게 붙인다. 비우면 받지 않고 비용을 비워 둔다 |
| `ASSISTANT_PRICING_SYNC_CRON` | Backend | 가격표를 받을 때가 됐는지 보는 주기. 기본은 한 시간마다다. `-` 면 기동할 때의 받기까지 끈다 |
| `ASSISTANT_ATTACHMENT_ROOT` | Backend | 대화에 올린 사진을 두는 디렉터리. Control Plane 이 쓴다. 비면 기동이 실패한다. 디렉터리가 미리 있어야 하며, 없으면 도구 저장, 플러그인 설치, 스킬 게시가 409 다 |
| `ASSISTANT_ATTACHMENT_AGENT_ROOT` | Backend | 같은 디렉터리를 Hermes 컨테이너에서 보는 경로. 실행 입력에 적는다. 비면 기동이 실패한다 |
| `ASSISTANT_ARTIFACT_ROOT` | Backend | 에이전트가 만든 결과물 파일을 두는 디렉터리. Control Plane 이 읽고 오래된 것을 지운다. 비면 기동이 실패한다 |
| `ASSISTANT_ARTIFACT_AGENT_ROOT` | Backend | 같은 디렉터리를 Hermes 컨테이너에서 보는 경로. 실행 입력에 적는다. 비면 기동이 실패한다 |
| `ASSISTANT_SANDBOX_WORKSPACE_ROOT` | Backend | 셸 실행 공간 정책의 `workspace_root` 를 Control Plane 에서 본 경로. 읽기 전용으로 붙인다. 비면 "파일 공간" 을 쓸 수 없다고 보이고 기동은 한다([`docs/features/agent/workspace/flow.md`](../docs/features/agent/workspace/flow.md) 의 "실행 공간 파일") |
| `ASSISTANT_SANDBOX_WORKSPACE_DELETE_SOCKET` | Backend | 실행 공간 파일을 지우는 권한 도우미의 unix socket 경로. 비면 지우기를 열지 않는다 |
| `ASSISTANT_SKILL_ROOT` | Backend | 에이전트에 올린 스킬을 profile 별 버전 디렉터리로 두는 디렉터리. Control Plane 이 쓴다. 비면 기동이 실패한다 |
| `ASSISTANT_SKILL_AGENT_ROOT` | Backend | 같은 디렉터리를 Hermes 컨테이너에서 읽기 전용으로 보는 경로. `skills.external_dirs` 에 적는다. 비면 기동이 실패한다 |
| `ASSISTANT_SKILL_MAX_PER_AGENT` | Backend | 에이전트 하나에 올릴 수 있는 스킬 수. 기본 30. 새 스킬을 만들 때만 본다 |

AI credential 은 이 저장소와 데이터베이스 어디에도 두지 않고 Hermes 쪽에 둔다.
provider API key 는 profile `.env` 에 둔다. OAuth 로그인은 profile 에 자기 `auth.json` 이 없으면 Hermes 루트의 로그인을 여러 profile 이 함께 쓴다.
그래서 profile 을 나눠도 대화와 Memory 는 갈리지만 AI 계정과 과금은 함께 쓸 수 있다.
무엇이 갈리고 무엇을 함께 쓰는지는 [Hermes 의 OAuth credential](../hermes/docs/contract/extension-points.md#oauth-credential-은-여기서-빠진다) 의 OAuth credential 절이 갖는다.
