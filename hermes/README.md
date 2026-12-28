# Hermes 쪽 코드

Hermes 에 설치하는 plugin 과 profile 틀, 범용 플러그인이다. 이 파일은 설치 묶음과 운영 값, 검사를 갖는다.
모듈의 규칙과 문서는 [`hermes/AGENTS.md`](AGENTS.md) 가 가리킨다.

## 설치 묶음

```bash
# cwd: 저장소 root
hermes/bundle.sh --out <디렉터리> --mcp-url <Control Plane MCP 주소>
# 공개 CI 가 배포 묶음 이미지에 넣을 때. 주소 자리를 채우지 않는다
hermes/bundle.sh --out <디렉터리> --keep-placeholder
```

`--out` 은 없거나 비어 있는 디렉터리여야 하고, `--mcp-url` 은 `http://` 나 `https://` 로 시작해야 한다.
묶음은 Hermes 의 `plugins/dashboard-profile-api/` 자리에 그대로 들어갈 모양이다.
plugin 디렉터리의 모든 `*.py` 와 하위 패키지, `plugin.yaml`, 주소를 채운 `default-config.yaml.template`, 틀의 `plugins.enabled` 가 켜는 profile plugin 을 담은 `profile-plugins/<이름>/` 를 담는다. plugin 의 `tests/` 는 넣지 않는다.
틀의 MCP 주소 자리는 `__FOS_ASSISTANT_MCP_URL__` 이다. 주소를 주지 않거나 자리가 남으면 묶음을 만들지 않고 실패한다.
`--keep-placeholder` 는 그 자리를 그대로 남긴 묶음을 만든다. 운영 값을 공개 CI 에 넘기지 않으려는 것이고, 설치하는 쪽이 주소를 채운 뒤 설치한다. `--mcp-url` 과 함께 쓰면 실패한다.
묶음을 Hermes 에 넣고 대시보드를 다시 띄우는 것은 운영 저장소가 한다.
디렉터리 배치와 배포 순서는 [`hermes/docs/code-architecture.md`](docs/code-architecture.md) 의 「디렉터리 배치와 배포 순서」 가 갖는다.

## 운영 값

운영 값은 코드에 두지 않고 설치할 때 받는다.

| 값 | 받는 곳 | 모양과 없을 때의 동작 |
| --- | --- | --- |
| Control Plane MCP 주소 | `bundle.sh --mcp-url` | 묶음을 만들 때 틀에 채운다. `--keep-placeholder` 로 만든 묶음은 설치하는 쪽이 채운다 |
| 플러그인 목록 | 대시보드 프로세스의 환경 변수 `FOS_ASSISTANT_CONNECTOR_ROOTS` | 값의 모양은 [`hermes/plugins/dashboard-profile-api/README.md`](plugins/dashboard-profile-api/README.md) 의 「플러그인」 에 있다. 다른 저장소의 플러그인과 운영자 값이 필요한 플러그인만 적는다. 없거나 비면 아래 묶음 루트의 플러그인만 쓴다. 읽지 못하면 플러그인이 하나도 없는 것으로 본다 |
| 플러그인 묶음 루트 | 대시보드 프로세스의 환경 변수 `FOS_ASSISTANT_CONNECTOR_AGENT_ROOT` | Hermes 에서 본 플러그인 묶음의 절대 경로다. 바로 아래의 플러그인 디렉터리가 저절로 목록에 든다. 없으면 위 목록만 쓴다. Docker 호스트의 `connector_root` 와 같은 설치본을 가리킨다 |
| 플러그인 실행 파일 기본값 | 대시보드 프로세스의 환경 변수 `FOS_ASSISTANT_CONNECTOR_COMMAND` | 절대 경로다. 묶음 루트의 플러그인과 `command` 가 없는 목록 항목에 쓴다 |
| 대시보드 서비스 토큰 | 환경 변수 `HERMES_DASHBOARD_PROFILE_API_SECRET` | |
| 새 profile 에 함께 넣을 key | 대시보드 프로세스의 환경 변수 `FOS_ASSISTANT_PROFILE_SHARED_ENV` | 대시보드 profile 의 `.env` 에서 옮길 이름을 쉼표로 나눠 적는다. 없으면 아무 key 도 옮기지 않는다. 원본에 값이 없는 이름은 건너뛰고 그 이름을 경고 로그로 남긴다. 모양이 틀린 이름, `API_SERVER_` 나 `HERMES_DASHBOARD_` 로 시작하는 이름, Control Plane 이 profile 마다 넣는 key, 제공자 선언의 토큰 이름(`credential.env`), 플러그인 선언의 칸 이름을 적으면 새 profile 만들기가 실패한다. 플러그인 목록, 묶음의 플러그인 manifest, 플러그인 선언(`assistant.json`), 제공자 선언(`provider.json`) 가운데 하나라도 읽지 못하면 막을 이름을 모두 알 수 없어, 이름을 하나라도 적은 동안에는 만들기가 실패한다. 경우마다의 조건은 [`hermes/plugins/dashboard-profile-api/README.md`](plugins/dashboard-profile-api/README.md) 의 `POST /api/profiles` 설명에 있다. 옮길 값에 줄바꿈이나 `${이름}` 참조가 있어도 실패한다. 실패한 까닭은 값 없이 오류 로그에 남긴다 |
| 스킬 루트 | 대시보드 프로세스의 환경 변수 `FOS_ASSISTANT_SKILL_AGENT_ROOT` | |
| provider 플러그인 원본 | 대시보드 프로세스의 환경 변수 `FOS_ASSISTANT_PROVIDER_PLUGIN_ROOT` | 절대 경로다. 그 아래에 provider 선언의 `plugin` 이름으로 된 폴더가 있으면 `GET /api/model-providers` 가 그 선언을 `installable` 로 답한다. 없거나 절대 경로가 아니면 플러그인을 선언 폴더에 담지 않은 선언은 모두 설치할 수 없음이다. 우리가 만든 플러그인은 `model-providers/<선언 id>/plugin/` 에 있어 이 값이 필요 없다 |
| 셸 실행 공간 | 대시보드 프로세스의 환경 변수 `FOS_ASSISTANT_SANDBOX` | 값의 모양은 아래 「셸 실행 공간」 에 있다. 없거나 읽지 못하면 `terminal`, `file`, `code_execution`, `vision`, `image_gen`, `video_gen` 을 켜는 도구 저장을 409 로 거절한다 |
| 플러그인 정책을 물을 주소 | gateway 프로세스의 환경 변수 `FOS_CTX_POLICY_URL` | Control Plane 의 `/internal/hermes/connector-policy` 다. 없으면 `fos-ctx` 가 플러그인을 설치한 profile 의 플러그인 도구를 모두 막는다. 도구 판정 주소(`/internal/hermes/tool-guard`)도 이 값의 마지막 조각을 바꿔 만든다. 없으면 안전 목록 밖의 도구가 모든 profile 에서 막힌다 |
| 자식 session 을 등록할 주소 | gateway 프로세스의 환경 변수 `FOS_CTX_SUBAGENT_URL` | 없으면 등록하지 않는다. 등록이 없는 자식의 호출은 Control Plane 이 거절한다 |
| 사진 원본을 조회할 주소 | gateway 프로세스의 환경 변수 `FOS_ATTACHMENT_INSPECT_URL` | Control Plane의 `/internal/hermes/attachment-inspect`다. 없으면 원본 도구가 명시한 실패를 반환한다. profile의 `fos-attachments` toolset을 함께 켠다 |

### 셸 실행 공간

`FOS_ASSISTANT_SANDBOX` 는 JSON object 다. 결정은 [ADR-086](../docs/adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md), Hermes 의 동작은 [실행 공간](docs/contract/sandbox.md) 이 갖는다.

아래의 `<sandbox_owner>` 는 Control Plane 이 도구 저장마다 보내는 실행 공간 주인 키다. 주인이 있는 에이전트는 `u<사용자 번호>` 로 그 사용자의 에이전트끼리 한 공간을 쓴다. 주인 없는 옛 에이전트는 `a<에이전트 번호>` 로 그 에이전트만의 공간을 쓴다([에이전트 도구 기본 열기의 정한 규칙](../docs/features/agent/open-agent-tools/README.md#정한-규칙)). plugin 은 키의 모양만 검사하고 두 꼴을 구분하지 않는다. profile 을 등록하거나 에이전트를 켤 때 Control Plane 이 같은 도구 목록을 지금 주인 키로 다시 저장하고, 키가 달라졌으면 plugin 이 `terminal:` 을 새 키로 다시 써서 새 컨테이너를 쓴다.

| 키 | 필수 | 모양 |
| --- | --- | --- |
| `image` | 예 | 실행 공간 이미지. `execute_code` 를 쓰려면 python3 가 있어야 한다 |
| `workspace_root` | 예 | 사용자 디렉터리를 둘 절대 경로. **Docker 호스트와 Hermes 컨테이너에서 같은 경로**여야 한다. 사용자 디렉터리 `<workspace_root>/<sandbox_owner>` 가 `/workspace` 에 붙는다 |
| `attachment_root` | 예 | Docker 호스트에서 첨부를 사용자별로 둔 절대 경로. Hermes에서도 그 경로를 검증할 수 있어야 한다. `<attachment_root>/users/<sha256(sandbox_owner UTF-8)>` 만 읽기 전용으로 붙는다 |
| `attachment_agent_root` | 예 | Hermes와 실행 컨테이너가 함께 보는 첨부 절대 경로. `<attachment_agent_root>/users/<sha256(sandbox_owner UTF-8)>` 가 위 원본의 실행 공간 경로다. Docker 호스트와 Hermes의 경로는 달라도 된다 |
| `connector_output_root` | 아니오 | 플러그인이 계산할 목록을 파일로 쓰는 절대 경로. **Docker 호스트와 Hermes 컨테이너에서 같은 경로**여야 한다. `<connector_output_root>/users/<sha256(sandbox_owner UTF-8)>/<profile>` 이 같은 경로에 읽기 전용으로 붙는다. 없으면 붙이지 않고 플러그인의 `owner_output_env` 는 빈 값이다([ADR-20261008 / connector-output-files](../connectors/docs/adr/ADR-20261008-connector-output-files.md)) |
| `skill_root` | 아니오 | Docker 호스트에서 올린 스킬 루트의 절대 경로. Hermes 쪽 경로 `FOS_ASSISTANT_SKILL_AGENT_ROOT` 와 같은 디렉터리여야 한다. 있으면 `<skill_root>/<profile>` 을 `<FOS_ASSISTANT_SKILL_AGENT_ROOT>/<profile>` 에 읽기 전용으로 붙인다. 없으면 붙이지 않고 `scripts/` 가 든 스킬의 게시를 409 로 거절한다([ADR-20261009 / skill-package](../docs/adr/ADR-20261009-skill-package.md)) |
| `connector_root` | 아니오 | Docker 호스트에서 본 플러그인 묶음의 절대 경로다. 대시보드는 에이전트에 붙은 플러그인 중 `CLAUDE_PLUGIN_ROOT` 를 요구하는 설치본 하나를 Hermes 와 같은 경로에 읽기 전용으로 붙인다 |
| `network` | 아니오 | 실행 공간을 붙일 Docker 망 이름. 없으면 Docker 기본 망이다 |
| `cpu` | 아니오 | 0 보다 크고 8 이하. 기본 1 |
| `memory_mb` | 아니오 | 256 이상 16384 이하의 정수. 기본 1024 |
| `read_only_mounts` | 아니오 | 모든 실행 공간에 붙일 `<원본 절대 경로>:<컨테이너 절대 경로>` 목록. 읽기 전용으로만 붙는다 |
| `profiles` | 예 | 별도 설정을 줄 named profile 이름을 키로 둔 객체. 빈 객체도 받는다. `default` 는 등록할 수 없다 |
| `isolate_unlisted` | 아니오 | JSON 참 거짓 값. 기본은 `false` 다. `true` 면 목록 밖 named profile 이 공통 설정으로 격리된다. profile 전용 마운트와 env 는 비어 있다. [ADR-086](../docs/adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md) |

`profiles[profile]` 은 다음 세 칸만 받는다.

| 키 | 필수 | 모양 |
| --- | --- | --- |
| `read_only_mounts` | 아니오 | 이 profile 에만 붙일 읽기 전용 마운트 목록. 공통 마운트와 같은 형식이다 |
| `env` | 아니오 | 아래 허용 목록의 비밀이 아닌 경로와 URL 만 받는 객체. 기본은 빈 객체다 |
| `network` | 아니오 | 이 profile 에만 적용할 Docker 망 이름. 생략하면 공통 `network` 를 쓴다. `null` 이면 Docker 기본 망이다 |

`env` 에서 `CAREER_BACKEND_URL` 은 HTTP(S) URL 이며 사용자 이름, 비밀번호, query 와 fragment 를 받지 않는다.
`CAREER_BACKEND_TOKEN_FILE`, `CLAUDE_PLUGIN_ROOT`, `CAREER_EVIDENCE_DIR`, `CAREER_WORKSPACE_ROOT`, `CAREER_DART_API_KEY_FILE` 은 절대 경로만 받는다.
token 과 API key 값 자체는 받지 않는다. 파일을 읽게 할 경우 같은 profile 의 읽기 전용 마운트를 운영 정책에 지정한다.
일반 API 요청은 env, 망, 마운트와 profile 정책을 쓰지 못한다.

경로에 `.`, `..`, 빈 조각, 제어 문자, `:` 둘 이상, `/workspace` 나 `/root` 아래의 마운트 대상이 있으면 정책 전체를 읽지 못한 것으로 본다.
`attachment_root` 는 `workspace_root` 와 같거나 그 아래이거나 그 상위일 수 없다.
`attachment_agent_root` 는 `/workspace` 나 `/root` 와 겹칠 수 없다.
`connector_output_root` 는 `workspace_root`, `attachment_root`, `attachment_agent_root`, `/workspace`, `/root` 와 겹칠 수 없다.
공통 또는 profile 별 마운트 원본이 `workspace_root` 또는 `attachment_root` 와 같거나 그 아래이거나 그 상위이면 정책 전체를 읽지 못한 것으로 본다.
마운트 대상이 `attachment_agent_root` 와 같거나 그 아래이거나 그 상위여도 정책 전체를 읽지 못한 것으로 본다.
마운트 원본이나 대상이 `connector_output_root` 와 겹쳐도 같다. 다른 profile 의 출력이 보이기 때문이다.
`skill_root` 는 `workspace_root`, `attachment_root`, `connector_output_root` 와 겹칠 수 없다. `skill_root` 가 있으면 Hermes 쪽 스킬 루트 `FOS_ASSISTANT_SKILL_AGENT_ROOT` 도 있어야 하고 다른 경로 칸과 같은 형식 검사를 통과해야 한다. 그 경로가 `/workspace`, `/root`, `attachment_agent_root`, `connector_output_root` 와 겹치면 정책 전체를 읽지 못한 것으로 본다. 스킬 마운트의 대상이 그 경로다. 공통 또는 profile 별 마운트의 원본이 `skill_root` 와 겹치거나 대상이 Hermes 스킬 루트와 겹쳐도 정책 전체를 읽지 못한 것으로 본다. 다른 profile 의 스킬이 보이기 때문이다.
스킬 마운트는 Hermes 쪽 `<FOS_ASSISTANT_SKILL_AGENT_ROOT>/<profile>` 이 링크 없는 디렉터리일 때만 붙인다. 없는 원본을 붙이면 Docker 가 빈 디렉터리를 만들거나 socket proxy 가 컨테이너 생성을 거절하기 때문이다. Control Plane 은 스킬을 처음 저장할 때 그 디렉터리를 만들고 에이전트를 지울 때까지 남긴다.
`connector_root` 와 Hermes 쪽 묶음 루트는 workspace, 첨부, 출력, 스킬 루트와 `/workspace`, `/root` 를 피한다. 공통 또는 profile 별 읽기 전용 마운트는 전환 중에도 함께 둘 수 있다. 설치본과 대상이 같으면 새 마운트가 그 자리를 쓴다.
바인딩을 붙이거나 떼면 기존 docker 셸 설정을 갱신한다. `CLAUDE_PLUGIN_ROOT` 는 묶음 바로 아래의 링크 없는 플러그인 디렉터리를 가리킨다. 옛 보관 파일 디렉터리가 그 안에 있거나, 해당 경로를 검증하지 못하거나, 둘 이상의 플러그인이 같은 env 를 요구하면 새 마운트와 정책의 같은 env 를 적용하지 않는다. 새 키를 두지 않은 정책은 충돌이 없을 때 기존 env 를 계속 쓴다.
대시보드 배포를 확인한 뒤 운영 정책에 `connector_root` 를 넣는다. 이 변경을 되돌릴 때는 키를 먼저 뺀다([ADR-20261201 / plugin-sandbox-mount](../connectors/docs/adr/ADR-20261201-plugin-sandbox-mount.md)).
`connector_output_root` 를 넣거나 빼면 정책이 적용되는 profile 의 `terminal:` 이 바뀌어 다음 셸 저장에서 컨테이너 키가 바뀐다. 그 저장 전까지는 출력 디렉터리가 붙지 않는다.
셸 저장과 사진 도구 옛 설치는 그 profile 의 출력 디렉터리를 링크 없이 만들지 못하면 409 로 거절한다. 바인딩 설치는 같은 실패를 빈 값으로 넘긴다.
이 검사는 경로 조각 기준으로 한다. 다른 사용자의 workspace나 첨부를 공통 마운트로 보이게 하면 안 되기 때문이다.
표에 없는 최상위 키나 profile 설정 키, 허용 목록에 없는 env 가 있어도 정책 전체를 거절한다.
기존 `profile_mounts` 는 `profiles[profile].read_only_mounts` 로 옮겨야 한다.

첨부 source와 target의 경로는 Hermes에서 모두 검증할 수 있어야 한다. source 루트가 없거나 접근할 수 없으면 409다.
**사용자 디렉터리는 Control Plane 이 이 요청 전에 만든다. plugin 은 만들지 않는다.** Hermes 는 첨부 루트를 읽기 전용으로 볼 수 있다.
양쪽 루트에 `users/<sha256(sandbox_owner UTF-8)>` 가 없으면 409다. 두 루트는 Control Plane 의 `assistant.attachment.root` 와 같은 디렉터리여야 한다.
중간 경로를 포함한 링크를 따라가지 않고 디렉터리를 열며, 실제 경로가 허용 루트 아래의 그 사용자 디렉터리인지 확인한다.
처음 확인한 뒤 mount 문자열 생성 직전, 설정 저장 직전에 경로와 디렉터리 식별자를 다시 대조한다.
검증이 실패하거나 검사 뒤 디렉터리가 바뀌면 409로 중단하고 기존 terminal 설정을 보존한다. 사진 플러그인 설치에도 같은 검사를 적용한다.
API 완료 뒤 Docker 생성까지의 변경은 첨부 루트를 Hermes 에 읽기 전용으로 붙여 막는다. 실제 생성 시점의 검증은 Docker socket proxy가 맡는다.

유효한 정책이 profile 에 적용되면 plugin 은 아래 `terminal:` 전체를 쓴다.
정책이 적용되지 않는 named profile 의 셸 저장은 409 `sandbox_unavailable` 이고 본문에 `reason: unlisted` 를 넣는다. `terminal:` 은 바꾸지 않는다. local 로 켜지 않는다([ADR-086](../docs/adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md)).
이미 docker 를 쓰던 profile 에 정책이 더 이상 적용되지 않을 때도 같다. Control Plane 은 기동 점검 표시가 남은 에이전트에서만 이 `reason` 을 보고 실행 공간 도구를 끈다.
정책 자체가 없거나 잘못됐으면 등록 여부와 관계없이 셸 저장을 `reason` 없는 409 로 거절한다.
요청 본문의 `require_sandbox` 는 옛 Control Plane 호환으로 받고 도구 저장의 판정은 바꾸지 않는다.

```yaml
terminal:
  backend: docker
  cwd: /workspace
  docker_image: <image>
  container_persistent: true
  docker_persist_across_processes: true
  docker_orphan_reaper: true
  docker_mount_cwd_to_workspace: false
  docker_run_as_host_user: false
  docker_network: true
  # network 가 없으면 망 인자만 뺀다. label 은 실행할 profile 이름으로 만든다.
  docker_extra_args: ["--network=<profile 의 network>", "--label=fos-sandbox-profile=<profile>"]
  docker_volumes:
    - <workspace_root>/<sandbox_owner>:/workspace
    - <attachment_root>/users/<sha256(sandbox_owner UTF-8)>:<attachment_agent_root>/users/<sha256(sandbox_owner UTF-8)>:ro
    # connector_output_root 가 있을 때만. plugin 이 저장 전에 그 디렉터리를 링크 없이 만든다
    - <connector_output_root>/users/<sha256(sandbox_owner UTF-8)>/<profile>:<같은 경로>:ro
    # skill_root 가 있고 Hermes 쪽 profile 스킬 디렉터리가 있을 때만
    - <skill_root>/<profile>:<FOS_ASSISTANT_SKILL_AGENT_ROOT>/<profile>:ro
    # 설치본을 요구하는 바인딩 하나가 경로 검사를 통과한 경우
    - <connector_root>/<플러그인 ID>:<FOS_ASSISTANT_CONNECTOR_AGENT_ROOT>/<플러그인 ID>:ro
    - <read_only_mounts 의 각 항목>:ro
    - <profiles[profile].read_only_mounts 의 각 항목>:ro
  docker_forward_env: []
  docker_env: <profiles[profile].env>   # env 가 비면 이 칸을 두지 않는다
  env_passthrough: []
  credential_files: []
  container_cpu: <cpu>
  container_memory: <memory_mb>
  docker_shared_container_key: <profile>-<sandbox_owner>-<지문>
```

`docker_shared_container_key` 의 지문은 이 칸을 뺀 나머지 `terminal:` 을 키 정렬 JSON 으로 만든 sha256 앞 12자다. 주인이나 실행 공간 설정이 바뀌면 키가 바뀌어 Hermes 가 새 컨테이너를 만든다. 한 키는 profile 하나만 쓴다.
`profiles[profile].env` 가 비면 `docker_env` 칸을 넣지 않고 지문을 계산한다. Hermes 의 config 저장이 빈 dict 를 기본값과 같다며 지우므로, 칸을 넣고 계산하면 저장된 `terminal:` 로 다시 계산한 지문이 키와 어긋난다.
`fos-sandbox-profile` label 은 proxy 검사와 유휴 정리, 복구에서 정책의 profile 을 식별한다. API 요청으로 label 을 지정하지 못한다.

docker `terminal:` 을 쓰는 같은 설정 쓰기에서 `approvals.mode: off` 와 `approvals.unattended_mode: approve` 를 쓴다. `deny`, `timeout` 등 나머지 승인 설정은 유지한다.
도구 저장은 `backend: local` 을 쓰지 않는다. 정책에서 빠진 profile 은 셸 계열이 꺼진 뒤에도 이전 docker `terminal:` 과 승인 설정이 남는다.
Docker 실행 공간의 셸 위험 명령, 승인 경로 쓰기, `execute_code` 는 사람을 기다리지 않고 실행한다. fos-ctx 는 실행 공간 밖의 위험 동작과 비밀값 경로, `computer_use` 를 막는다. 플러그인 승인은 Control Plane 의 승인 경로를 쓴다.
판정 경로는 [실행 공간](docs/contract/sandbox.md#execute_code-의-승인-판정) 의 "`execute_code` 의 승인 판정", 결정은 [ADR-20261008 / execute-code-unattended](docs/adr/ADR-20261008-execute-code-unattended.md) 가 갖는다.

예약 작업은 Control Plane 이 갖는다. 기본 비서의 profile 로 돌고, 매일 깨우기는 그 에이전트의 profile 을 쓴다.
Hermes 의 `cronjob` 도구는 막는다. Hermes 자체 예약 작업의 동작은 [Hermes 예약 작업](docs/contract/sandbox.md#hermes-예약-작업)이 갖는다.
적용과 확인, profile 별 실제 값은 `fos-home-infra` 가 갖는다.

## 검사

```bash
# cwd: 저장소 root
# 테스트 모듈마다 프로세스를 나눠 동시에 돈다. CI 도 이 명령을 쓴다
node scripts/checks/hermes/run-hermes-python-tests.ts
# 모듈 하나만, 또는 plugin 하나의 테스트를 프로세스 하나로 차례로 돌릴 때
node scripts/checks/hermes/run-hermes-python-tests.ts test_fos_ctx.py
python3 -m unittest discover -s hermes/plugins/fos-ctx/tests
```

테스트의 자리는 [`hermes/docs/code-architecture.md`](docs/code-architecture.md) 의 「디렉터리 배치와 배포 순서」 가 갖는다.
Hermes 모듈은 가짜로 끼우므로 Hermes 를 설치하지 않아도 돈다. 실제 Hermes 와 맞는지는 운영 저장소의 live 검사가 본다.

저장소 root [`.tool-versions`](../.tool-versions) 의 Python 과 Bun, 그리고 PyYAML 과 `mcp` SDK 가 있어야 한다. Python 은 Hermes 이미지와 같은 버전이다.
검사는 `mcp==2.3.0` 으로 돌고 plugin 의 지원 범위는 `mcp>=2.0,<3` 이다. SDK 계약은 [플러그인 설치](../docs/features/connectors/connector/flow.md) 의 "MCP SDK 계약" 이 갖는다.
플러그인 도구 호출 검사는 `hermes/plugins/dashboard-profile-api/tests/fixtures/demo-connector/` 의 테스트 플러그인을 자식 프로세스로 띄운다.
`hermes/tests/connectors/test_connectors_contract.py` 는 저장소 루트 `connectors/` 아래 플러그인을 모두 찾아 계약을 본다. 플러그인 전용 테스트는 각 플러그인의 `tests/` 에 있다.
타입 검사와 전용 테스트, 묶음 파일 비교는 저장소 루트의 `node scripts/checks/plugins/check-connectors.ts` 로 돌린다.

`dashboard-profile-api` 가 기대는 Hermes 내부 지점은 `tests/hermes_contract.py` 가 한곳에 선언한다([ADR-088](docs/adr/ADR-088-대시보드-plugin-은-감싸는-경로의-바꿔-끼우기를-두고-기대는-hermes-내부-지점을-계약-테스트로-확인한다.md)).
이 절 첫 명령의 테스트는 plugin 이 쓰는 Hermes 이름이 모두 선언에 있는지만 본다.
선언한 지점이 실제 Hermes 소스에 그대로인지는 아래 명령이 본다. CI 의 hermes job 이 계약의 기준 버전으로 돌린다.
상류 저장소에서 tag 하나를 받으므로 네트워크가 필요하다. 기준 버전이면 tag 가 `HERMES_COMMIT` 을 가리키는지도 본다.

```bash
# cwd: 저장소 root
# 인자가 없으면 hermes_contract.py 의 HERMES_VERSION tag 를 상류에서 받는다
node scripts/checks/hermes/check-hermes-contract.ts
# 올릴 버전의 tag 나, 이미 받아 둔 Hermes 소스 디렉터리를 준다
node scripts/checks/hermes/check-hermes-contract.ts <tag 또는 디렉터리>
```

소스는 import 하지 않고 구문만 읽으므로 Hermes 의 의존성이 필요 없다. 실패한 항목이 Hermes 를 올리면 깨질 곳이다.
`HERMES_SOURCE` 를 주면 옛 소스나 없는 경로를 건너뛰지 않고 실패로 알린다.
