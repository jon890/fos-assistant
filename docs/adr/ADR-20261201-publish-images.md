## ADR-20261201 / publish-images: main 에 들어온 commit 의 backend, web, 배포 묶음 이미지를 출처 증명과 함께 GHCR 에 게시한다

- **status**: `accepted`
- Date: 2026-12-01

### 맥락

지금까지는 운영 서버가 이 저장소를 받아 backend, web, 플러그인 묶음을 직접 빌드했다.
운영 저장소가 운영 서버에서 애플리케이션 소스를 없애기로 했다. 운영 서버는 CI 가 만든 이미지만 받고, 받기 전에 그 이미지가 이 저장소의 main 에서 만들어졌는지 확인한다.
그러려면 이 저장소가 이미지를 만들어 게시하고, 누가 어디서 만들었는지 증명을 붙여야 한다.

게시하는 모양은 운영 저장소가 상수로 읽는 계약이다. 그 저장소의 설계 문서가 값을 먼저 정했고, 이 ADR 은 이 저장소 쪽의 구현을 정한다.

### 결정

1. **언제 게시하는가.** `.github/workflows/publish-images.yml` 이 main push 에서만 돈다. 바뀐 파일이 모두 문서 경로(`docs/`, `tasks/`, 모듈의 `docs/`, README·AGENTS·CLAUDE, `LICENSE`)이면 workflow 가 돌지 않는다. 게시가 없으면 배포도 시작되지 않는다. PR 에서는 게시하지 않는다.
2. **테스트 뒤에만 증명과 태그를 붙인다.** `publish` job 이 세 이미지를 태그 없이 digest 로 먼저 올리고, 그다음 같은 commit 의 CI workflow(`ci.yml`) push 실행이 끝나기를 기다린다(`scripts/ci/release/wait-ci.ts`). 그 실행이 성공해야 증명과 태그로 넘어간다. 50분 안에 끝나지 않거나 성공하지 못하면 까닭과 실행 주소를 남기고 실패하고, 올린 digest 에는 증명도 태그도 붙지 않는다. 운영 쪽은 태그만 보므로 그 digest 를 받지 않는다(2026-12-04 개정).
   - **묶음(2026-12-24 개정, 사용자 결정).** main push 의 CI 와 게시는 저마다 concurrency 묶음 하나를 쓰고 `cancel-in-progress` 는 끈다. 도는 실행 하나와 가장 새 실행 하나만 남고 그 사이 것은 GitHub 이 취소한다. 그래서 중간 commit 의 이미지는 없을 수 있다. 뒤 commit 의 이미지가 앞 commit 의 변경을 담는다. 태그 모양과 다는 순서는 그대로다.
   - **CI 가 밀려 취소된 commit 의 게시.** 더 새 게시 실행이 있으면 게시 실행이 스스로를 취소해, 실패 알림 없이 `cancelled` 로 끝난다. 성공으로 끝내면 태그가 없는데 게시된 것으로 읽힌다.
   - **문서만 바꾼 commit 에 밀렸을 때.** 그 commit 은 CI 만 돌고 게시하지 않는다. 앞의 코드 commit 이 밀린 채 끝나면 다음 코드 commit 까지 배포되지 않는다. 더 새 게시가 없으면 게시 실행이 자기 commit 의 CI 를 다시 돌리고 그 결과를 기다린다. 이때 문서 commit 의 대기 중인 CI 가 밀려 취소될 수 있다.
   - 다시 돌린 CI 가 그 사이 들어온 새 commit 의 대기 중인 CI 를 밀어낼 수 있다. 새 commit 의 게시도 같은 방법으로 자기 CI 를 다시 돌린다.
   - 다른 실행에 밀리지 않고 취소됐으면 사람이 취소한 것이다. 다시 돌리지 않고 실패로 드러낸다.
   - **건너뛴 commit 의 검사.** main push 의 마이그레이션 버전 검사는 직전 push 가 아니라 CI 가 마지막으로 통과한 main commit 과 비교한다(`scripts/ci/select/push-base.ts`). 직전 push 와 비교하면 CI 가 취소된 중간 commit 의 마이그레이션이 한 번도 검사받지 않는다.
   - 게시는 빌드 전에도 CI 를 한 번 본다. 차례를 기다리는 동안 CI 가 취소되거나 실패했으면 빌드하지 않는다.
3. **이미지와 태그.** `ghcr.io/jon890/fos-assistant-backend`, `-web`, `-bundle` 세 개다. 태그는 40자리 commit SHA 하나뿐이다. `latest` 는 달지 않는다. 플랫폼은 `linux/amd64` 이다.
4. **게시 순서.** 세 이미지를 태그 없이 digest 로만 올린다. 세 digest 에 GitHub 의 빌드 출처 증명(artifact attestation)을 붙인다. 그 뒤 SHA 태그를 backend, web, bundle 순서로 단다. 그래서 bundle 의 SHA 태그가 보이면 같은 SHA 의 backend 와 web 이 있고, 셋 다 증명이 있다. 운영 쪽 배포 계기는 bundle 태그 하나만 받는다.
   - buildx 의 자체 provenance 와 SBOM 은 끈다. 그래야 digest 가 이미지 manifest 하나를 가리키고, 증명을 붙인 digest 와 운영 서버가 받는 digest 가 같다. 태그는 `imagetools create --prefer-index=false` 로 단다. 기본값은 원본 하나도 manifest list 로 감싸 digest 가 바뀐다. 태그를 단 뒤 그 태그의 manifest digest 를 다시 계산해, 증명을 붙인 digest 와 다르면 실패한다.
   - 증명은 GitHub 의 증명 API 에만 저장하고 레지스트리에는 올리지 않는다. 운영 쪽은 그 API 를 익명으로 읽어 확인한다. 레지스트리에 올리면 태그 없는 버전이 하나 더 생기고 패키지 이벤트도 늘어난다.
   - 레지스트리 쓰기와 증명 권한(`packages: write`, `id-token: write`, `attestations: write`)은 `publish` job 에만 준다. 이 workflow 의 job 은 `publish` 하나다. CI 실행을 읽고 다시 돌리거나 자기를 취소하려고 `actions: write` 도 준다(2026-12-24 개정).
5. **배포 묶음 이미지.** `FROM scratch` 이고 실행하지 않는다. 받는 쪽은 `docker create` 와 `docker cp` 로 꺼낸다. `scripts/ci/release/release-bundle.ts` 가 채우고 `scripts/ci/release/release-bundle.Dockerfile` 이 이미지로 만든다.

   | 경로 | 내용 |
   | --- | --- |
   | `/bundle/` | 커넥터 묶음과 그 `manifest.json`. `connectors/Dockerfile` 의 `bundle` 단계를 같은 commit 으로 빌드해 꺼낸다 |
   | `/hermes-bundle/` | `hermes/bundle.sh --keep-placeholder` 의 결과. MCP 주소 자리 표시가 그대로 남아 있다 |
   | `/migrations/sql/` | `backend/core/src/main/resources/db/migration` 의 파일 그대로 |
   | `/migrations/java/` | `backend/core/src/main/java/db/migration` 의 파일 그대로 |
   | `/schema/data-schema.md` | `backend/docs/data-schema.md` |
   | `/release.json` | `commit`(40자리), `backend_digest`, `web_digest`(`sha256:...`), `gateway_inputs`(문자열), `browser_image_inputs`(문자열), `connector_runtime`, `hermes_version`, `provider_plugin_commit`, `hermes_toolsets`(9절) |

6. **gateway 입력 해시.** `gateway_inputs` 는 `release-bundle.ts` 의 `GATEWAY_INPUT_PATHS` 마다 그 commit 의 git tree id 를 `경로=tree id` 로 적고 `;` 로 이어 붙인 문자열이다. 운영 쪽은 지난 배포의 값과 다를 때만 gateway 를 다시 띄운다. 운영 서버가 소스 diff 로 하던 판정을 옮겨 온 것이고, 이 목록이 그 판정의 원본이다. 플러그인 자리는 루트 `connectors/` 다([ADR-20261201 / connectors-root](ADR-20261201-connectors-root.md)). commit 에 없는 경로는 건너뛴다.
7. **브라우저 이미지 입력.** `browser_image_inputs` 는 그 commit 의 `browser-image/` git tree id 를 `browser-image=<tree id>` 로 적은 문자열이다. 항목은 하나이고, 경로가 없으면 게시를 실패로 둔다. 사용자 브라우저 이미지는 우리 환경 값을 빌드 인자로 넣어야 해 이 workflow 가 빌드하지 않는다. 운영 쪽이 지난 배포의 값과 다를 때 그 commit 으로 빌드하고 빌드 인자 `SOURCE_COMMIT` 에 배포 commit 을 넘긴다. 이미지는 그 값을 라벨 `org.opencontainers.image.revision` 과 환경 값 `SOURCE_COMMIT` 에 두고, 브라우저 서비스가 서명된 `ready` 응답의 `commit` 칸으로 알린다. Control Plane 은 `assistant.browser.image-commit` 과 비교해 옛 이미지의 브라우저를 껐다 켜고(기능 문서 [브라우저 서비스 설계](../features/browser/browser-service/design.md) 의 "버전 맞추기"), 운영 배포 검사는 `GET /internal/ops/browser-images` 로 켜진 브라우저의 태그와 commit 을 읽는다. 그래서 `browser-image/` 만 바꾼 commit 도 게시한다. 게시하지 않으면 새 입력이 운영에 닿지 않는다. 계약의 운영 쪽 원본은 운영 저장소의 브라우저 이미지 배포 설계다.
8. **운영 값은 CI 에 넘기지 않는다.** 이 저장소는 공개 저장소다. MCP 주소는 묶음에 자리 표시로만 두고, 운영 쪽 설치 단계가 채운다. 그래서 `hermes/bundle.sh` 에 `--keep-placeholder` 를 두었다.
9. **assistant 조각의 버전.** 운영 배포가 Hermes, 커넥터, toolset 정책을 이 commit 과 같은 기준으로 맞췄는지 비교하도록 키 넷을 더 낸다(2026-12-12 개정, 사용자 결정 "assistant 의 모든 조각을 한 commit 기준으로"). 맨 위의 snake_case 키이고, commit 은 40자리 소문자 hex, 목록과 객체 키는 이름순이다. 키가 없는 묶음은 운영 쪽이 이 개정 전 commit 으로 보고 비교를 건너뛴다.

   | 키 | 모양 | 원본 |
   | --- | --- | --- |
   | `connector_runtime` | `{"<id>": {"command": "bun", "operator_env": [...]}}`. 키는 묶음 `hermes/connectors/<id>/` 의 디렉터리 이름이고 `operator_env` 가 없으면 빈 배열이다 | 같은 실행에서 만든 커넥터 묶음(`/bundle/`)의 `manifest.json` 과 커넥터마다 `assistant.json` 의 `operator_env`, `.mcp.json` 의 서버 `command` |
   | `hermes_version` | `v0.23.5` 모양의 상류 tag | `hermes/tests/hermes_contract.py` 의 `HERMES_VERSION` |
   | `provider_plugin_commit` | 40자리 hex | 같은 파일의 `PROVIDER_PLUGIN_COMMIT`. CI 의 Claude 구독 실측도 이 값으로 provider 플러그인을 받는다 |
   | `hermes_toolsets` | `{"sandboxed": [...], "unattended_blocked": [...]}` | `backend/core/src/main/resources/agent/toolset-groups.json`. Java 의 `AgentToolPolicy` 실행 공간 목록과 `ProactiveCheckReadiness` 의 늘 막는 목록도 `ToolsetGroups` 로 이 파일을 읽는다 |

   두 저장소의 값이 어긋나지 않게 원본을 하나씩만 둔다. 운영 쪽이 이 값으로 하는 비교와 멈춤은 운영 저장소의 설계가 갖는다.

### 계약을 바꾸는 순서

workflow 경로, 이미지 이름, 태그 모양과 순서, `/release.json` 의 키, `/migrations/` 배치는 운영 저장소가 상수로 쓴다.
바꾸려면 운영 저장소의 설계를 먼저 고치고, 그다음 이 저장소를 고친다. `scripts/ci/release/publish-images.test.ts` 와 `scripts/ci/release/release-bundle.test.ts` 가 지금의 모양을 지킨다.

### 결과

- 문서만 바꾼 commit 은 web 이미지의 「개발 문서」 화면에도 바로 반영되지 않는다. 다음에 코드가 바뀐 commit 이 게시될 때 함께 반영된다. 운영 서버가 빌드하던 때와 같은 동작이다.
- [web ADR-20261117 / dev-docs-image](../../web/docs/adr/ADR-20261117-dev-docs-image.md) 의 「CI 는 web 이미지를 만들지 않는다」 는 바뀐다. main 의 게시 job 이 `repo` 문맥을 주고 web 이미지를 만든다. PR CI 는 여전히 web 이미지를 만들지 않아, 복사할 원본은 저장소 테스트가 지킨다.
- 처음에는 `tests` job 이 `ci.yml` 을 `workflow_call` 로 불러 main push 마다 같은 검사가 두 번 돌았다. 운영 배포가 CI workflow 의 push 실행을 읽으므로 그 실행을 하나뿐인 검사로 두고, 게시 workflow 는 그 결과를 기다리게 바꿨다(2026-12-02). 기다리는 동안 runner 하나를 쓴다. 2026-12-24 부터 게시는 한 번에 하나만 돌아, 머지가 몰려도 하나를 넘지 않는다.
- 2026-12-04 까지는 `tests` job 이 CI 를 기다린 뒤 `publish` job 이 빌드를 시작했다. main 머지에서 bundle 태그까지 632\~934초가 걸렸고, 그 가운데 CI 기다림이 357\~538초, 게시 job 의 runner 대기가 최대 154초였다. 지금은 빌드(약 210초)가 CI 와 겹쳐 돈다. 대신 CI 가 실패한 commit 에도 태그 없는 digest 가 레지스트리에 남는다.
- PR CI 는 게시 workflow 를 돌리지 않는다. 깨진 게시는 main 실행에서 처음 드러난다. 모양은 위 두 테스트가, 문법은 actionlint 가 본다.

### 버린 대안

- **commit 마다 묶음을 따로 두기(2026-12-02\~2026-12-24).** 모든 commit 의 이미지가 남지만, 머지가 잦으면 CI 와 게시가 commit 마다 쌓이고 게시 job 이 CI 를 기다리며 자리를 최대 50분 붙잡는다.
- **CI workflow 가 끝난 뒤 `workflow_run` 으로 게시하기.** `workflow_run` 에는 경로 필터가 없어 문서만 바꾼 commit 을 제외할 수 없다. 운영 쪽이 볼 게시 결과도 두 workflow 에 나뉜다.
- **게시 workflow 에 테스트 job 을 따로 두기.** `ci.yml` 의 검사와 따로 관리돼 두 목록이 어긋난다.
- **`ci.yml` 의 push 트리거를 없애고 게시 workflow 안의 검사만 남기기.** 운영 배포가 CI workflow 의 push 실행을 기다리고, 문서만 바뀐 commit 은 CI 가 아예 돌지 않는다.
- **태그를 빌드와 함께 달기.** 증명은 push 뒤에 붙는다. 그래서 태그를 보고 시작한 배포가 아직 증명이 없는 이미지를 만날 수 있다.
