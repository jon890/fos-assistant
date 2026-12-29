# Hermes 계약: 실행 공간

셸과 파일 도구가 도는 Docker 실행 공간의 적용 범위, 컨테이너, 네트워크, 측정 결과를 갖는다.

## 실행 공간

동작 설명은 v1.1.2 소스로 확인했다. 측정값은 2026-10-05 에 운영과 같은 이미지(v0.21.5, `v2026.9.24`)를 격리 환경에 띄워 얻었고, 따로 적은 것이 없으면 v1.1.2 에서는 다시 재지 않았다.
결정은 [ADR-086](../../../docs/adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md) 가 갖는다.
측정은 도구를 모델 없이 직접 불렀다. gateway 가 profile 하나의 turn 을 묶는 함수(`gateway/run.py` 의 `_profile_runtime_scope`)로 profile 을 묶고 그 안에서 `registry.dispatch` 로 도구를 불렀다.
합성 비밀 파일만 썼다. 운영 Hermes 와 운영 DB 는 건드리지 않았다.

### profile 별 적용

대시보드 plugin 은 유효한 `FOS_ASSISTANT_SANDBOX` 정책의 `profiles` 에 등록된 profile 만 docker 실행 공간으로 보낸다.
미등록 profile 의 셸 도구 저장은 409 `sandbox_unavailable` 이고 본문에 `reason: unlisted` 를 넣는다. 정책 자체가 없거나 잘못됐으면 `reason` 없는 409 다. 어느 경우도 local 로 켜지 않는다([ADR-086](../../../docs/adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md)).
도구 저장 때 backend 가 바뀌므로 정책만 수정해서 이미 저장된 profile 의 실행 공간이 바뀌지는 않는다. Control Plane 은 기동할 때 실행 공간 도구가 켜진 에이전트를 다시 저장해 지금 정책을 반영한다.
정책에서 profile 을 빼면 다음 셸 저장이 409 `unlisted` 이고, Control Plane 의 기동 작업이 그 에이전트의 실행 공간 도구를 끈다.
정책 형식과 env, 망, 마운트 검증은 [`hermes/README.md`](../../README.md)의 "셸 실행 공간"이 갖는다.

token 파일을 실행 공간에 읽기 전용으로 붙인 profile 의 셸은 그 token 으로 Backend 의 모든 API 를 부를 수 있다.
읽기 전용 마운트는 token 유출이나 API 쓰기를 막지 않는다.

### Hermes 예약 작업

**기존 Hermes 예약 작업은 Control Plane 예약 작업으로 이관을 마쳤다**([ADR-076](../../../backend/docs/adr/ADR-076-예약-작업은-control-plane-이-갖고-발화한-실행은-대화-turn-경로로-돈다.md)).
Hermes 자체의 예약 작업은 gateway 하나가 켜진 profile 모두의 cron 저장소를 차례로 돌린다([`_cron_tick_profile_homes`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/run.py#L1514)). 실행기를 고르는 `cron.provider` 는 기본 profile 의 설정에서 읽는다.
`cronjob` 도구를 막고 `cron.proactive: false` 로 반복 예약 제안도 끈다.

`agent.scheduled_tasks.enabled` 를 읽는 곳은 Hermes 소스 전체에 없다. cron 을 시작하는 [`_start_gateway_start_cron_and_housekeeping`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/run_bootstrap.py#L540)도 이 키를 보지 않고 [`resolve_cron_scheduler`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/cron/scheduler_provider.py#L448)로 실행기를 고른다.
그래서 이 키는 profile 틀에서 제거했으며 cron 실행기를 끄는 설정으로 취급하지 않는다.

예약 작업 이름이나 지시문에 역할 이름을 넣어도 실행 profile 은 바뀌지 않는다.
script 를 지정한 예약 작업의 subprocess 는 Hermes 프로세스에서 돈다. terminal backend 를 바꾸는 것으로 격리되지 않는다.
Control Plane 예약 작업과 매일 깨우기는 각 에이전트의 profile 을 쓰는 별도 기능이다.

### 무엇이 실행 공간 안에서 도는가

`terminal.backend` 를 `docker` 로 두면 아래가 컨테이너 안에서 돈다.

| 도구 | 어디서 도나 | 근거 |
| --- | --- | --- |
| `terminal`, `process_manage` | 컨테이너. 명령마다 컨테이너 안에서 bash 를 띄운다 | `terminal_backends/docker.py` |
| `read_file`, `write_file`, `patch`, `search_files` | 컨테이너. `_get_file_ops` 가 terminal 과 같은 환경을 받아 `ShellFileOperations` 로 읽고 쓴다 | `tools/builtin/files/tool.py` 의 `_get_file_ops` |
| `execute_code` | 컨테이너 안의 원격 커널. 스크립트가 부르는 도구는 Hermes 로 돌아와 다시 판정된다 | `tools/code_execution_tool.py` 의 `SANDBOX_ALLOWED_TOOLS` |
| `delegate_task` 의 자식 | 자식 실행은 Hermes 안에서 돌고, 자식의 셸과 파일 도구는 부모와 같은 컨테이너를 쓴다 | `tools/terminal_tool.py` 의 `_resolve_container_task_id` |
| MCP 서버(stdio) | **Hermes 프로세스의 자식.** 컨테이너 밖이다 | `tools/mcp/transport.py` |

`execute_code` 의 RPC 로 다시 Hermes 에서 도는 도구는 `web_search`, `web_extract`, `read_file`, `write_file`, `search_files`, `patch`, `terminal` 이다.
웹 도구는 Hermes 쪽에서 주소 검사를 거치고, 나머지는 다시 컨테이너로 간다.

**스크립트는 플러그인 MCP 도구를 부르지 못한다.** RPC 로 부를 수 있는 도구는 위 일곱 개(`SANDBOX_ALLOWED_TOOLS`)와 그 profile 에 켜진 도구의 교집합이다. 교집합이 비면 하나도 부르지 못하고, 켜진 도구 목록을 받지 못했을 때만 일곱 개 전부다(`_sandbox_tools_for`).
스텁 모듈(`hermes_tools.py`)이 그 교집합만 만들고, RPC 처리기(`tools/code_execution_rpc.py` 의 `_handle_rpc_request`)가 목록 밖 이름을 거절한다. docker 실행 공간의 원격 커널(`tools/code_kernel_remote.py`)도 같은 목록이다.
목록은 모듈 상수라 core 를 고치지 않고는 늘지 않는다. 플러그인 데이터를 계산하는 길은 [ADR-20261008 / connector-output-files](../../../connectors/docs/adr/ADR-20261008-connector-output-files.md) 가 정한다.

플러그인 MCP 서버가 컨테이너 밖에서 도는 것이 비밀 격리의 근거다.
플러그인 토큰은 MCP 프로세스의 환경에만 있고, 셸은 그 프로세스와 profile 파일을 보지 못한다.

### profile 마다 다른 설정을 읽는다

공유 listener 는 여러 profile 을 한 프로세스에서 돌린다.
`_profile_runtime_scope` 가 turn 마다 그 profile 의 `terminal.*` 전체를 ContextVar 에 넣는다(`terminal_backends/terminal_scope.py`).
그동안 `TERMINAL_*` 읽기는 그 값에서만 찾고 프로세스 환경을 보지 않는다.
설정 파일을 읽지 못하면 거절 scope 가 들어가 셸 실행이 실패한다. 다른 profile 의 설정으로 넘어가지 않는다.

값의 출처 순서는 기본값, profile `.env` 의 `TERMINAL_*`, profile `config.yaml` 의 `terminal:`, 관리자용 설정(managed scope)의 `terminal:` 이다. 뒤가 이긴다.

| `terminal.*` | 뜻 | 기본값 |
| --- | --- | --- |
| `backend` | `local`, `docker`, `ssh` 등 | `local` |
| `docker_image` | 컨테이너 이미지. `execute_code` 를 쓰려면 python3 가 있어야 한다 | Hermes 기본 이미지 |
| `container_persistent` | 켜면 profile 하나에 오래 가는 컨테이너 하나 | true |
| `docker_shared_container_key` | 같은 값을 둔 profile 들이 컨테이너 하나를 함께 쓴다 | 없음 |
| `docker_volumes` | 더 붙일 `-v` 목록. `:/workspace` 를 주면 기본 workspace 대신 그것을 쓴다 | 없음 |
| `docker_network` | false 면 `--network=none` | true |
| `docker_extra_args` | `docker run` 끝에 붙는다. `--network=<이름>` 으로 망을 고른다 | 없음 |
| `container_cpu`, `container_memory` | `--cpus`, `--memory`(MB) | 1, 5120 |
| `docker_forward_env`, `docker_env` | 컨테이너에 넣을 환경 변수. 운영자가 명시한 값이라 차단 목록을 거치지 않는다 | 없음 |
| `credential_files`, `env_passthrough` | profile 파일과 환경 값을 컨테이너에 넣는 목록 | 없음 |

`cwd` 를 `/workspace` 로 두면 Hermes 가 호스트 쪽에 그 경로가 없다는 경고(`TERMINAL_CWD does not exist`)를 남기지만 컨테이너 안의 작업 디렉터리는 `/workspace` 다.
`TERMINAL_SANDBOX_DIR` 는 프로세스 환경에서 읽는다. 없으면 그 profile 의 `<HERMES_HOME>/sandboxes` 다.

#### `TERMINAL_CWD does not exist` 경고

`agent/runtime_cwd.py` 의 `_existing_dir` 가 `terminal.cwd` 를 backend 와 상관없이 Hermes 쪽 파일 시스템에서 `is_dir` 로 보고, 없으면 부를 때마다 경고를 남기고 그 값을 버린다.
셸의 작업 디렉터리는 Docker 쪽에서 따로 정해지므로 영향이 없다. 값을 버린 뒤 Hermes 쪽 호출부마다 아래처럼 돈다.

| 호출부 | 경로를 찾지 못했을 때 |
| --- | --- |
| 플러그인 프롬프트에 넘기는 세션 정보(`agent/system_prompt.py` 의 `_plugin_session_info`) | `cwd` 가 빈 문자열이다 |
| 프로젝트 지침 파일 찾기(`agent/prompt_builder.py` 의 `build_context_files_prompt`) | 프로세스의 작업 디렉터리에서 찾는다. gateway 에서는 그곳이 Hermes 설치 폴더 안이면 건너뛴다(`_project_context_suppressed`) |
| 스킬 프롬프트의 코딩 모드 판정(`agent/coding_context.py` 의 `_resolve_cwd`) | `resolve_agent_cwd` 로 다시 찾고, 프로세스의 작업 디렉터리를 쓴다 |
| MCP stdio 서버 실행(`tools/mcp/transport.py` 의 `_stdio_launch`) | 서버 설정에 `cwd` 가 없을 때만 이 경로를 찾는다. 못 찾으면 Hermes 프로세스의 작업 디렉터리를 물려받는다 |

이 저장소의 설정으로는 동작을 지키며 경고를 없앨 수 없다. 아래 대안은 버렸다.

| 대안 | 버린 까닭 |
| --- | --- |
| `cwd` 를 빼거나 `.` 로 둔다 | docker 의 기본 작업 디렉터리 `/root` 에서 셸이 돈다(`tools/terminal_tool.py` 의 `_backend_default_cwd`) |
| `cwd` 를 지금 `/workspace` 에 붙이는 사용자 디렉터리로 두고 `docker_mount_cwd_to_workspace` 를 켠다 | Hermes 가 이미 붙은 마운트를 다시 써서 셸은 `/workspace` 에서 돈다(`terminal_backends/docker.py` 의 `_existing_host_mount`). 그러나 Hermes 쪽 프로젝트 지침 파일 찾기도 그 디렉터리를 보므로, 사용자가 쓸 수 있는 그곳의 지침 파일(`.hermes.md`, `AGENTS.md` 등)이 우선순위에 따라 시스템 프롬프트에 들어갈 수 있다 |
| `cwd` 를 그와 다른 호스트 디렉터리로 두고 `docker_mount_cwd_to_workspace` 를 켠다 | 셸의 작업 디렉터리가 `/workspace` 밖으로 바뀐다. 이미 붙은 다른 마운트(예: 읽기 전용 첨부 디렉터리)를 가리키면 그 마운트 위치에서 셸이 시작하고, 아직 붙지 않은 디렉터리면 `/workspace` 가 이미 쓰이고 있어 Hermes 가 비어 있는 다른 위치를 골라 붙인다(`_existing_host_mount`, `_free_host_cwd_mount`). Hermes 홈이나 사용자 홈을 가리키면 붙이지 않는다(`terminal_backends/docker_mount_guard.py`) |
| docker 전용 작업 디렉터리 칸을 쓴다 | 그런 칸이 없다. `terminal.cwd` 하나뿐이다 |

Hermes 쪽에 빈 `/workspace` 디렉터리를 만들면 경고는 사라진다.
대신 위 표의 호출부가 모두 그 디렉터리를 쓴다. 플러그인 세션 정보의 `cwd` 가 빈 문자열에서 `/workspace` 로 바뀌고, `cwd` 설정이 없는 MCP stdio 서버가 Hermes 프로세스의 작업 디렉터리 대신 그 디렉터리에서 뜨고, 프로젝트 지침 파일 찾기와 코딩 모드 판정도 그 디렉터리를 본다.
근본 수정은 Hermes 가 컨테이너 backend 의 cwd 를 호스트에서 검사하지 않는 것이다.

### 컨테이너

#### 이름과 재사용

| 칸 | 값 |
| --- | --- |
| 이름 | `hermes-<무작위 8자>` |
| label `hermes-profile` | profile 이름. 공유 키를 쓰면 `<키>-<sha256 12자>` |
| label `hermes-task-id` | `profile_<이름>` 또는 `shared_<키>` |
| label `hermes-egress` | egress proxy 설정의 지문. 바뀌면 새 컨테이너를 만든다 |

**프로세스가 다시 떠도 label 로 같은 컨테이너를 찾아 쓴다.** 멈춘 컨테이너는 `docker start` 로 다시 띄운다.
측정에서 멈춘 컨테이너가 다음 호출에 3.3초 만에 다시 떴고 workspace 파일이 남아 있었다.

**마운트를 바꿔도 같은 label 의 컨테이너를 다시 쓴다.** 공유 키가 있으면 처음 만든 profile 의 설정을 따르기로 한 것으로 보고 설정이 달라졌는지 비교하지 않는다([`_find_reusable_container`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/terminal_backends/docker.py#L1351)). 프로세스 안의 캐시도 지워진 컨테이너를 옛 run 인자로 다시 만든다([`_recreate_container`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/terminal_backends/docker.py#L1218)).
예외로 명시한 `docker_image` 가 바뀌었거나 `docker_network: false` 와 맞지 않으면 옛 컨테이너를 지우고 새로 만든다.
그래서 마운트 같은 나머지 설정이 바뀌면 키를 바꿔야 새 컨테이너가 생긴다.
plugin 은 `docker_shared_container_key` 를 profile, 주인, 설정 지문으로 만들어 이 키를 바꾼다. 키가 바뀌면 label 과 캐시 키와 `/root` 디렉터리가 모두 새것이 된다.
Hermes 의 `hermes-profile` label 은 공유 키를 쓸 때 profile 이름을 그대로 담지 않는다.
plugin 은 정책에 등록된 profile 이름으로 `--label=fos-sandbox-profile=<profile>` 을 추가한다.
proxy 검사와 유휴 정리, 복구는 이 label 로 정책의 profile 을 식별하며 API 요청에서 임의 label 을 받지 않는다.
이전 키의 컨테이너와 `/root` 디렉터리는 남는다. 정리는 운영이 한다.

#### 수명

**`container_persistent` 가 켜져 있으면 Hermes 는 우리 구성의 컨테이너를 멈추지 않는다.**
유휴 정리(`terminal.lifetime_seconds`, 기본 300초)는 프로세스 안의 연결만 놓는다(`DockerEnvironment.cleanup`).
기동 때 도는 정리기(`reap_orphan_containers`)는 **멈춘** 컨테이너 가운데 `2 × lifetime_seconds` 보다 오래된 것만 지운다.
그래서 한 번 셸을 쓴 profile 의 컨테이너는 사람이 멈출 때까지 떠 있다.

**도구가 시간을 넘기거나 중단되면 Hermes 가 컨테이너 안의 프로세스도 끝낸다.** 명령마다 적어 둔 프로세스 그룹에 TERM 을 보내고 1초 뒤 KILL 을 보낸다([`_kill_process`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/terminal_backends/docker.py#L1201)). 결과를 기다리지 않으므로 실제로 끝났는지는 확인하지 않는다.

#### 보안 기본값

측정한 컨테이너의 `docker inspect` 다.

| 칸 | 값 |
| --- | --- |
| capability | `ALL` 을 빼고 `DAC_OVERRIDE`, `CHOWN`, `FOWNER`, `SETUID`, `SETGID` 만 더한다 |
| `security-opt` | `no-new-privileges` |
| `pids-limit` | 2048(v1.0.8 소스. pids cgroup 을 쓸 수 있을 때만 붙는다) |
| `privileged` | false |
| 사용자 | root(컨테이너 안). `docker_run_as_host_user` 로 바꿀 수 있다 |
| tmpfs | `/tmp` 512m nosuid, `/var/tmp` 256m noexec, `/run` 64m noexec(s6 이미지면 exec) |
| `/dev/shm` | 1g(v1.0.8 소스). `docker_shm_size` 로 바꾼다 |
| init | `--init`. s6 이미지면 붙이지 않는다 |

#### 마운트

| 컨테이너 경로 | 원본 | 쓰기 |
| --- | --- | --- |
| `/root` | `<sandbox dir>/docker/<task id>/home` | 쓴다 |
| `/workspace` | `<sandbox dir>/docker/<task id>/workspace`. `docker_volumes` 에 `:/workspace` 가 있으면 그것 | 쓴다 |
| `/root/.hermes/skills` | 그 profile 의 `skills/` | 읽기 전용 |
| `/root/.hermes/external_skills/<n>` | `skills.external_dirs` | 읽기 전용 |
| `<FOS_ASSISTANT_SKILL_AGENT_ROOT>/<profile>`(Hermes 와 같은 경로) | 정책에 `skill_root` 가 있고 그 profile 의 스킬 디렉터리가 있을 때 plugin 이 붙인다. 그 profile 의 모든 스킬 버전이다. scripts 가 있는지는 보지 않으므로, `skill_root` 를 넣은 뒤에는 스킬 디렉터리가 있는 profile 마다 다음 셸 설정 쓰기에서 컨테이너 키가 한 번 바뀐다 | 읽기 전용 |
| `/root/.hermes/cache/*`, `images`, `attachments` | 그 profile 의 media cache | 읽기 전용 |
| `/root/.hermes/<상대 경로>` | `terminal.credential_files` 와 스킬이 선언한 `required_credential_files` | 읽기 전용 |
| `<connector_output_root>/users/<sha256(주인)>/<profile>`(같은 경로) | 정책에 그 키가 있을 때 plugin 이 붙인다. 플러그인이 계산할 목록을 쓴다 | 읽기 전용 |
| `docker_volumes` 의 나머지 | 운영자가 정한 것 | 적힌 대로 |

`/workspace` 와 `/root` 밖의 파일 시스템은 이미지의 것이고 컨테이너를 지우면 사라진다.
대화의 결과물 폴더(`ArtifactStore.agentFolder`)는 붙이지 않는다. 실행 공간의 파일 도구가 그 경로에 쓰면 컨테이너 안의 같은 이름 경로에 써지고 Control Plane 은 보지 못한다. 그래서 실행 공간 에이전트는 "내 파일" 에 넣을 파일을 `/workspace` 에 만든다([`workspace.md`](../../../docs/features/agent/workspace/flow.md) 의 "보관한 결과물").

**`external_skills/<n>` 는 컨테이너를 만들 때의 버전 디렉터리다.**
Hermes 는 컨테이너를 만들 때만 `skills.external_dirs` 를 붙이고(`terminal_backends/docker.py` 의 `_readonly_skill_mount_args`), 컨테이너 키의 지문에는 스킬 경로가 없다.
그래서 스킬을 다시 게시해도 같은 컨테이너는 옛 버전을 보고, 그 버전이 정리되면 빈 디렉터리를 본다.
또 `skill_view` 가 모델에게 주는 `skill_dir` 는 Hermes 쪽 경로다(`tools/skills_tool.py`). 실행 공간에는 그 경로가 없다.
올린 스킬의 스크립트는 이 마운트에 기대지 않고, plugin 이 profile 스킬 디렉터리를 Hermes 와 같은 경로에 붙인 것으로 돈다([ADR-20261009 / skill-package](../../../docs/adr/ADR-20261009-skill-package.md)).
`skill_view` 의 `linked_files` 는 `scripts/` 바로 아래의 `*.py`, `*.sh`, `*.bash`, `*.js`, `*.ts`, `*.rb` 만 보인다. 다른 파일도 경로로 부르면 돈다.

**마운트 원본 경로는 Docker daemon 쪽 경로로 해석된다.**
Hermes 가 컨테이너 안에서 Docker 를 부르면 `-v` 의 원본은 Hermes 컨테이너의 경로가 아니라 Docker 호스트의 경로다.
그래서 sandbox dir, `docker_volumes` 의 원본, 스킬과 media cache 경로가 **Docker 호스트와 Hermes 컨테이너에서 같은 경로**여야 한다.
경로가 다르면 빈 디렉터리가 붙거나 엉뚱한 호스트 경로가 붙는다.

#### 공유 키와 사용자별 볼륨

사용자 한 명의 여러 profile 이 파일 공간을 함께 쓰는 길은 둘이다. 둘 다 측정했다.

| 방식 | 컨테이너 | 스킬 마운트 | 다른 사용자 |
| --- | --- | --- | --- |
| `docker_shared_container_key` 를 같게 둔다 | 사용자당 하나 | **컨테이너를 처음 만든 profile 의 것만** 붙는다. 다른 profile 의 스킬은 그 컨테이너에서 보이지 않는다 | 다른 키의 컨테이너라 보이지 않는다 |
| profile 마다 컨테이너, `docker_volumes` 로 사용자 디렉터리를 `/workspace` 에 붙인다 | profile 당 하나 | profile 마다 자기 것 | 다른 디렉터리라 보이지 않는다 |

공유 키는 첫 profile 의 `terminal.*` 와 마운트가 그 컨테이너의 수명 동안 이긴다.
두 번째 방식은 `/root` 가 profile 마다 따로라서 셸 이력과 설치한 사용자 패키지는 나뉘고 `/workspace` 만 함께 쓴다.

### 큰 도구 결과의 저장

Hermes 는 큰 도구 결과를 모델에 그대로 넣지 않고 파일로 저장한 뒤 1,500자 미리보기와 경로를 돌려준다(`tools/results.py`). 미리보기는 앞부분이고, 명령 출력은 앞과 끝을 함께 보인다.

| 항목 | 값 |
| --- | --- |
| 기준 | 도구 결과 하나가 100,000자를 넘을 때. 이름이 `mcp_` 로 시작하는 MCP 도구는 50,000자(`tool_budget.mcp_result_size_chars` 로 바꾼다). 모델의 문맥 창이 작으면 결과 하나는 `max(8,000, min(100,000, 문맥 창 토큰 × 4 × 0.15))`, MCP 도구는 그 값과 50,000 가운데 작은 쪽으로 줄어든다(`budget_for_context_window`). 한 번의 모델 응답이 함께 부른 도구 결과의 합이 200,000자를 넘으면 큰 것부터 저장한다. 합 한도도 `max(16,000, min(200,000, 문맥 창 토큰 × 4 × 0.30))` 로 줄어든다. 차례로 따로 부른 도구의 결과는 더하지 않는다(`agent/tool_executor.py` 의 `_finalize_tool_batch`) |
| 재는 글 | MCP 도구는 글 블록을 합쳐 `json.dumps({"result": 글}, ensure_ascii=False)` 로 감싼 문자열의 길이다. 서버가 `structuredContent` 나 `_meta` 를 주면 그 칸도 더해진다. 따옴표와 줄바꿈은 2자로 센다. `<untrusted_tool_result>` 감싸기는 이 판정 뒤에 붙는다(`tools/mcp/handlers.py` 의 `_render_call_tool_result`) |
| 저장하는 글 | MCP 결과는 감싼 JSON 이 아니라 `result` 의 글을 꺼내 줄바꿈을 살려 쓰고, 나머지 칸은 그 뒤에 붙인다(`_pageable_text`) |
| 저장 위치 | 그 profile 의 `cache/spillover`. `sessions.retention_days`(기본 90일, 최소 24시간)가 지난 파일을 지운다 |
| 실행 공간에서 | `cache/spillover` 는 `/root/.hermes/cache/spillover` 에 읽기 전용으로 붙는다. 그 turn 에 실행 공간 연결이 있으면 그 경로를 돌려준다. 컨테이너에서 그 파일을 읽지 못하면 컨테이너의 임시 폴더에 쓴다 |
| 연결이 없을 때 | **Hermes 쪽 경로를 돌려준다.** 셸이나 `execute_code` 를 아직 부르지 않은 turn 에서 목록을 먼저 부르면 실행 공간에서 열리지 않는 경로가 나온다 |

그래서 계산할 데이터를 실행 공간에 넘기는 길로 이 저장에 기대지 않는다.
미리보기만 본 모델이 본문을 읽으려면 `read_file` 이 있어야 한다. 파일 도구를 잠근 에이전트는 저장된 본문을 읽지 못한다.

### 파일 도구의 쓰기 경로 검사

**`HERMES_WRITE_SAFE_ROOT` 는 docker 백엔드에서도 경로 문자열로 검사한다.**
이미지 기본값이 Hermes 데이터 경로 하나라서, 그대로 두면 `write_file` 이 `/workspace/...` 를 "outside HERMES_WRITE_SAFE_ROOT" 로 거절했다.
값에 `/workspace` 를 더하자 쓰기가 됐다. 이 값은 프로세스 환경이라 모든 profile 에 같이 적용된다.

`read_file` 은 `.env`, `auth.json` 같은 이름을 경로 문자열로 먼저 거절한다(`agent/file_safety.py`).
이 검사는 Hermes 스스로 "방어를 한 겹 더할 뿐 경계가 아니다" 라고 적는다. 경계는 컨테이너다.

### `execute_code` 의 승인 판정

`execute_code` 는 자식 프로세스를 띄우기 전에 [`check_execute_code_guard`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/approval/gate.py#L1914) 를 거친다.
스크립트 안의 `subprocess` 는 셸 위험 명령 판정을 거치지 않기 때문에 스크립트 전체를 한 번에 판정한다.
아래 순서로 처음 걸리는 줄이 결과를 정한다.

| 순서 | 조건 | 결과 |
| --- | --- | --- |
| 1 | `terminal.backend` 가 `docker` 이고 실행 공간에 호스트 경로 마운트가 없다 | 승인 |
| 2 | `approvals.mode` 가 `off` 이거나 yolo 다 | 승인 |
| 3 | 사람이 없는 문맥이다. `-q`, cron, `webhook`, `msgraph_webhook`, `api_server` 플랫폼, Hermes 가 스스로 시작한 turn 이다. 승인 알림 경로가 있는 API 서버 실행은 빼고 4번으로 보낸다 | 그 문맥의 모드로 바로 정한다. 하나라도 `deny` 면 거절, 모두 `approve` 면 승인 |
| 4 | gateway 나 ask 문맥이다 | 사람에게 묻는다 |
| 5 | 그 밖 | 승인 |

**우리 실행 공간은 1번을 받지 못한다.**
`tools/terminal_tool.py` 의 `_docker_has_host_access` 는 `docker_volumes` 에 호스트 경로 원본(`/`, `~`, `./`, `../` 로 시작)이 하나라도 있거나 `docker_mount_cwd_to_workspace` 가 켜져 있으면 참이다.
plugin 이 쓰는 `/workspace` 부터 호스트 경로다.

**`/v1/runs` 는 승인을 요청하는 경로다.** 실행기(`gateway/platforms/api_server_runs.py`)가 승인 알림 경로를 등록하므로 3번에서 멈추지 않고 4번으로 간다. 셸 위험 명령(`check_all_command_guards`)과 승인이 필요한 파일 쓰기(`_run_approval_gate`)도 같다.
그래서 `approvals.unattended_mode: approve` 만으로는 승인 대기를 없앨 수 없다. 2026-12-21 에 운영과 로컬에서 `python -c` 의 `shutil.rmtree` 가 약 301초 동안 기다린 뒤 거절되는 것을 확인했다.
`approvals.mode: off` 가 있으면 2번에서 바로 승인된다.

승인 알림 경로가 없는 `api_server` 실행은 [`_presence`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/approval/gate.py#L1566) 가 ask 문맥을 꺼서 `unattended_mode`(기본 `deny`)로 정한다. plugin 이 이 값도 `approve` 로 쓰는 까닭이다([ADR-20261008 / execute-code-unattended](../adr/ADR-20261008-execute-code-unattended.md)).

대시보드 plugin 은 Docker 실행 공간 설정과 함께 `approvals.mode: off` 와 `approvals.unattended_mode: approve` 를 저장한다.
셸 판정([`_command_guards`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/approval/gate.py#L1830))은 강제 차단을 먼저 본다. Docker profile 의 `mode: off` 는 그 뒤 일반 승인 대기를 생략한다. 검사기가 명령을 끝까지 읽지 못하면 예약과 하위 작업에도 바로 거절 결과를 돌려준다. 사전 승인 항목만 허용한 대화에도 승인 생략을 적용하지 않는다.
파일 쓰기와 plugin 승인 판정(`_run_approval_gate`)도 ask 문맥을 확인하기 전에 같은 값을 읽는다. `approvals.deny` 와 강제 차단, 파일 경로 검사, fos-ctx 의 hook, Control Plane 도구 판정은 계속 적용된다.
새 `approvals.tools` 에서 명시적으로 사람 승인을 요구하면 일반 승인 생략이 적용되지 않는다. 우리는 이 규칙을 설정하지 않는다. Hermes 에이전트는 fos-ctx 의 사전 판정을 먼저 적용하고 통과한 호출에만 명시적 승인을 검사한다.
Docker 설정을 저장하는 경로에서만 이 값을 쓰며, 기존 profile 은 Control Plane 의 기동 시 실행 공간 다시 저장으로 반영된다.
`mode` 와 `unattended_mode` 를 위 값으로 덮으며, `deny`, `timeout` 등 나머지 승인 설정은 유지한다.
승인 설정을 끈 profile 은 `fos-ctx` 가 설치되고 활성화된 상태여야 한다. 이 hook 이 실행 공간 밖의 위험 동작과 비밀값 경로, 화면 조작을 막는다.
정책에서 빠져 셸 계열 도구가 꺼진 profile 에는 이전 Docker 설정과 승인 설정이 남는다. 셸 계열을 local 로 저장하는 경로는 없다.

`mode: off` 가 적용되는 Hermes 의 다른 동작도 확인한다.

| 동작 | 이 저장소의 실행 경계 |
| --- | --- |
| MCP `trust: untrusted` 서버의 쓰기 도구 승인 생략 | profile 틀과 플러그인 설치는 이 trust 설정을 쓰지 않고 Control Plane 이 도구를 판정한다 |
| Codex app-server 의 `exec`, `apply_patch` 자체 승인 생략 | `model.openai_runtime: codex_app_server` 를 켜지 않는다. Codex provider 의 모델 응답은 Hermes 내장 도구 실행기를 거친다 |
| `computer_use` 자체 승인 생략 | profile 에서 해당 도구를 끄고 `fos-ctx` 에서 호출도 막는다 |

`test_sandbox_approval_mode_callers` 가 승인 모드를 읽거나 승인 생략 여부를 확인하는 함수의 호출 위치를 대조한다. 새 호출 경로가 생기면 위 실행 경계를 다시 확인한다.

**fos-ctx 의 `pre_tool_call` 은 실행 공간 밖의 위험 명령과 승인 경로 쓰기, 비밀값 경로, 호스트 화면 조작을 막는다.**
2026-12-20 사용자 결정으로 Docker 실행 공간 안의 위험 명령과 승인 경로 쓰기는 Control Plane 도구 판정으로 넘긴다.
`terminal_backends/terminal_scope.py` 의 `get_terminal_scope()` 가 돌려주는 현재 실행 정책의 `TERMINAL_ENV` 가 `docker` 일 때만 적용한다. 정책이 없거나 거절된 상태면 기존 판정을 따른다.
컨테이너는 사용자나 profile 마다 유지하므로 공간 안에서 쓴 파일(`~/.bashrc` 등)은 같은 사용자의 이후 실행에도 남는다.

| 도구 | 막는 조건 | 쓰는 Hermes 함수 |
| --- | --- | --- |
| `terminal` | 명시한 비밀값 경로가 있거나, 실행 공간 밖에서 `detect_dangerous_command(command)` 의 첫 값이 참이다. `command_allowlist` 는 보지 않는다 | `approval/detection/patterns.py` |
| `write_file`, `patch` | 대상 경로 가운데 하나라도 명시한 비밀값 경로이거나, 실행 공간 밖에서 `write_approval_key` 가 값을 준다. V4A 머리줄의 경로도 보고, 상대 경로는 hook 이 받은 `task_id` 로 푼다. 이 함수가 없거나 판정하지 못하면 막는다 | `agent/file_safety.py`, `tools/builtin/files/tool.py` 의 `_collect_v4a_header_paths`, `tools/builtin/files/guards.py` 의 `_resolved_or_raw` |
| `computer_use` | 모든 호출 | 없음 |

판정 함수를 불러오지 못하거나 판정이 예외를 던지면 막는다.
profile `.env`, `.fos-connectors.json`, 옛 `connector-vault` 를 명시적으로 가리키는 호출을 막는다. profile 홈과 비밀 파일을 쓰기 가능한 볼륨으로 붙이지 않는 것이 이 판단의 전제다. 실제 비밀값 접근 경계는 실행 공간의 마운트 정책과 Hermes 의 파일 경로 검사다.
docker profile 의 `execute_code` 도 승인 없이 돈다.
사람 없는 문맥의 모드를 보는 함수 목록(`check_all_command_guards` 포함)은 `test_unattended_approval_points` 가, `_run_approval_gate` 를 부르는 함수 목록과 위 함수의 위치, 시그니처는 `test_approval_guard_points` 가 기준 버전에서 확인한다.
어느 목록이든 함수가 늘면 테스트가 실패하고, fos-ctx 가 그 동작을 막는지 본 뒤 선언을 고친다.

모드는 판정할 때마다 그 실행의 profile 설정에서 읽는다(`approval/context.py` 의 `_binary_approval_mode`).
값을 바꾸면 gateway 를 다시 띄우지 않아도 다음 호출부터 반영된다.
받는 값은 `approve`, `off`, `allow`, `yes` 가 승인이고 그 밖은 모두 거절이다.

### 측정 결과

profile 셋을 썼다. 사용자 A 의 profile 둘, 사용자 B 의 profile 하나다.
모든 profile 의 `.env`, 플러그인 값 파일, 플러그인 코드 디렉터리, 루트 설정과 OAuth 파일에 서로 다른 합성 값을 두었다.

| 테스트 | 결과 |
| --- | --- |
| `terminal` 의 호스트 이름 | 사용자 A 의 두 profile 은 같은 컨테이너(공유 키), B 는 다른 컨테이너 |
| `ls`, `cat` 로 Hermes 데이터 경로 | 없는 경로 |
| 컨테이너 환경 변수의 합성 값 | 없음 |
| `read_file` 로 다른 profile 의 `.env`, 루트 `.env`, OAuth 파일 | 이름 검사로 거절 |
| `read_file` 로 플러그인 값 파일, 플러그인 코드, 루트 설정 | "File not found" |
| `patch` 로 Hermes 루트 설정 | 읽지 못함 |
| `search_files` 로 `/workspace`, `/root` 의 합성 값 | 0건 |
| `execute_code` 로 다른 profile 의 `.env` 열기 | `FileNotFoundError` |
| `write_file` 로 읽기 전용 스킬 마운트 | 거절 |
| 사용자 A 의 두 profile 이 쓴 `/workspace` 파일 | 서로 보인다 |
| 사용자 B 의 `/workspace` | A 의 파일이 없다 |
| 사용자별 볼륨 방식에서 같은 테스트 | 위와 같다. 컨테이너는 profile 마다 하나 |
| 대시보드 plugin 이 쓰는 `terminal:` 블록을 둔 뒤 실제 `PUT /api/config` 처리기로 도구 목록을 저장 | 블록이 남는다. 값이 빈 `docker_env: {}` 만 지워지고 기본값이 같아 동작은 같다. 그래서 plugin 은 빈 env 에서 `docker_env` 칸을 넣지 않고 지문을 계산한다 |
| 그 블록으로 셸과 `write_file` | `/workspace` 에서 돈다. 읽기 전용으로 붙인 경로는 읽히고 쓰기는 "Read-only file system" 이다. 전용 망에 붙는다 |
| 한 프로세스에서 `docker_volumes` 의 `/workspace` 원본만 바꾸고 셸을 다시 부른다 | **옛 컨테이너와 옛 원본이 그대로 쓰였다.** 바꾸기 전 디렉터리의 파일이 보였다 |
| 같은 테스트에서 `docker_shared_container_key` 도 함께 바꾼다 | 같은 프로세스에서 새 컨테이너가 생기고 새 원본만 보였다 |

### 같은 프로세스에 남는 구멍

docker 백엔드는 셸과 파일 도구만 옮긴다. 아래는 Hermes 프로세스 안에서 돈다.

| 도구나 경로 | 남는 것 | 지금 상태 |
| --- | --- | --- |
| 스킬 앞머리의 `required_environment_variables`(`setup.collect_secrets`, `prerequisites.env_vars` 포함) | 스킬을 읽으면 그 이름의 값을 profile `.env` 에서 꺼내 컨테이너 환경에 넣는다. **측정에서 Control Plane MCP 토큰과 플러그인 토큰이 컨테이너 환경에 들어왔다.** `API_SERVER_KEY` 같은 provider 차단 목록만 막힌다 | 올린 스킬은 Control Plane 이, 플러그인 스킬은 대시보드 plugin 의 manifest 검증이 이 칸을 거절한다. 운영자가 profile 에 직접 둔 스킬은 검사하지 않는다 |
| 스킬 앞머리의 `required_credential_files` | profile 디렉터리 안의 파일을 컨테이너 `/root/.hermes/` 아래에 붙인다. `.env`, `auth.json`, `config.yaml`, `memories` 같은 Hermes 자체 파일은 거절하지만(`SKILL_UNMOUNTABLE_SUBPATHS`) **플러그인 값 파일(`.fos-connectors.json`)은 붙었다**. v1.0.8 의 거절 목록에도 이 파일은 없다 | 위와 같다 |
| `skill_manage` | profile 의 스킬 디렉터리에 쓴다 | `fos-ctx` 의 `pre_tool_call` 이 막는다(ADR-034) |
| `skill_view` 의 `` !`cmd` `` 전처리 | Hermes 호스트에서 명령을 돌린다 | `skills.inline_shell` 기본값 false 로 꺼져 있다 |
| `browser_*` | Hermes 컨테이너의 브라우저가 돈다 | `file://` 은 막혔다(측정). toolset 은 profile 틀에서 꺼져 있다 |
| `vision_analyze`, `image_generate` | 호스트 경로는 그 profile 의 media cache 안만 읽고, 나머지는 컨테이너 안에서 읽는다 | 첨부 경로를 컨테이너에 붙여야 사진을 읽는다 |
| `text_to_speech` 의 `output_path` | 호스트 경로에 쓴다. `HERMES_WRITE_SAFE_ROOT` 가 상한이다 | toolset 은 profile 틀에서 꺼져 있고 관리자만 켠다(2026-12-01) |
| `MEDIA:` 태그 | OpenAI 호환 경로는 그림 파일을 data URL 로 바꿔 답에 넣는다 | `/v1/runs` 는 이 변환을 하지 않는다. 그림은 `fos-ctx` 가 Control Plane 에 올린다(아래 "`image_generate` 의 결과와 그림 파일") |
| 파일 도구의 존재 확인 | `os.path.exists` 같은 호출 몇 개가 호스트 경로를 본다. 내용은 읽지 않는다 | 남는다 |
| `cronjob` 의 `workdir` | 호스트 경로의 문맥 파일을 읽는다(소스로만 판정) | toolset 은 꺼져 있다 |

### `image_generate` 의 결과와 그림 파일

v1.0.8 소스로 확인했다. ChatGPT 구독 이미지 서비스로 한 장을 만든 운영 왕복의 결과도 같았다(2026-11-19, v0.23.2).
`fos-ctx` 가 이 동작에 기대어 그림을 Control Plane 에 올린다([ADR-20261119 / generated-image](../../../docs/adr/ADR-20261119-generated-image.md)).

| 무엇 | 동작 | 근거 |
| --- | --- | --- |
| 도구가 보이는 조건 | 그 profile 에 이미지 서비스 설정(`image_gen.provider`)이나 FAL key 가 있어야 `image_generate` 가 모델에 보인다. toolset 만 켜면 도구가 숨겨진다 | `tools/image_generation_tool.py` 의 `check_image_generation_requirements` |
| 이미지 서비스를 넣는 곳 | 대시보드 plugin 이 "그림 만들기" 를 켜는 도구 저장에서 `image_gen.provider` 에 `openai-codex` 를 넣는다. 그 서비스는 그 profile 의 ChatGPT 구독 로그인이 있어야 쓸 수 있다 | `agent/image_gen_registry.py`, `agent/provider_registry.py` 의 `configured_provider_name`, `plugins/image_gen/openai-codex/__init__.py` 의 `is_available` |
| 결과 | JSON 글이다. 성공이면 `{"success": true, "image": "<경로나 주소>", ...}`, 실패면 `{"success": false, "image": null, "error", "error_type"}` 다. 실행 공간이 있으면 `host_image` 와 `agent_visible_image` 가 더 온다 | `agent/image_gen_provider.py` 의 `success_response`, `tools/image_generation_tool.py` 의 `_postprocess_image_generate_result` |
| 그림 파일 | base64 로 받은 그림은 그 profile 의 Hermes 홈 아래 `cache/generated/images/` 에 쓰고 `image` 에 그 호스트 경로를 준다. gateway 의 캐시 정리가 이 폴더를 지우지 않는다 | `agent/provider_media.py`, `agent/image_gen_provider.py` 의 `save_b64_image` |
| 모델에게 주는 안내 | 도구 설명이 "결과의 `image` 를 지금 플랫폼의 파일 전달 방식으로 답에 적으라" 고 한다. API server 에서는 모델이 `MEDIA:<경로>` 나 경로를 그대로 적는다 | `tools/image_generation_tool.py` 의 `_build_dynamic_image_schema` |
| 제목 인자 | 없다. 인자는 지시문과 비율, 이미지 서비스가 받는 것뿐이고 서비스의 능력에 따라 달라진다 | 같은 함수 |
| `modify` 의 인자 병합 | `pre_tool_call` 이 돌려준 `args` 를 원래 인자 뒤에 얕게 병합한다. 내장 도구와 MCP 도구를 나누지 않는다 | `hermes_cli/plugins.py` |
| 결과 hook 이 받는 인자 | `transform_tool_result` 는 도구 인자를 `args` 로 받는다 | `tools/calls.py` 의 `_apply_transform_tool_result_hook` |
| 바탕과 참고 사진 | 바탕 한 장 `image_url` 과 참고 목록 `reference_image_urls`(글 하나도 받는다)를 받는다. 값은 주소, data URL, 파일 경로다. 실행 공간이 있는 profile 은 Hermes 홈의 media cache(`cache/` 등) 안의 경로를 호스트에서 읽고 그 밖의 경로는 실행 공간 안에서 읽는다. | `tools/image_generation_tool.py` 의 `_handle_image_generate`, `_confine_source_images`, `tools/image_source.py` 의 `_MEDIA_CACHE_SUBDIRS` |
| 비율 | `aspect_ratio` 는 `landscape`, `square`, `portrait` 셋이다. 빼면 `landscape` 로 만들고 셋 밖의 값도 `landscape` 로 바꾼다. Control Plane 의 그림 규칙이 비율을 늘 적게 하는 까닭이다. | `agent/image_gen_provider.py` 의 `VALID_ASPECT_RATIOS`, `DEFAULT_ASPECT_RATIO`, `resolve_aspect_ratio` |
| 입력 장수 | openai-codex 는 바탕과 참고를 합쳐 앞의 16장(`_MAX_REFERENCE_IMAGES`)만 `images/edits` 로 보내고 넘는 것은 말없이 버린다. 입력 하나는 25MB 까지이고 PNG, JPEG, GIF, WebP 만 받는다 | `plugins/image_gen/openai-codex/__init__.py` 의 `_normalize_input_images`, `_MAX_INPUT_IMAGE_BYTES`, `_encode_input_image`, `plugins/image_gen/_common.py` 의 `collect_source_images` |

Hermes 를 올릴 때 `hermes/tests/contract/test_generated_image_contract.py` 가 이 표의 결과 모양, 그림 폴더, 인자 병합, hook 인자, 이미지 서비스를 읽는 설정 자리와 그 서비스 plugin, 바탕 사진의 두 인자와 호스트에서 읽는 media cache, 비율 값과 기본값, 입력 장수를 새 버전의 소스에서 다시 본다.
`fos-ctx` 는 실행 공간의 경로를 받지 않고 바탕 사진을 Control Plane 에서 받아 media cache 의 사본 경로로 바꾼다([ADR-20261120 / image-source](../../../docs/adr/ADR-20261120-image-source.md)). 실행 공간에는 그 사용자의 모든 대화의 사진이 붙어 있기 때문이다.

### 네트워크

#### 연결되는 곳

| 망 | 다른 컨테이너 | 인터넷 |
| --- | --- | --- |
| 기본 bridge | 같은 bridge 의 컨테이너에 연결됐다 | 연결된다 |
| `docker_extra_args: ["--network=<전용 망>"]` | 다른 망의 컨테이너에 연결되지 않았다 | 연결된다 |
| `docker_network: false` | 없음 | 없음 |

**전용 망을 두지 않으면 셸이 같은 bridge 의 내부 서비스에 접속한다.**
Docker 호스트와 같은 LAN 의 주소는 망 종류와 관계없이 기본 route 로 나간다. 막으려면 호스트 방화벽이 필요하다.

#### 남길 수 있는 기록

| 수단 | 남는 것 | 비용 |
| --- | --- | --- |
| Control Plane 의 실행 기록 | 셸 명령 원문과 도구 결과(ADR-038 에 따라 관리자에게만) | 이미 있다 |
| 전용 망과 호스트의 연결 추적 | 출발 컨테이너 주소, 목적지 주소와 포트, 시각 | 운영 설정. 내용과 도메인은 남지 않는다 |
| 컨테이너의 DNS 를 기록하는 resolver 로 돌린다 | 질의한 도메인 | 운영 설정 |
| egress proxy(아래) | 요청마다 host, method, path, 상태, 거절 사유 | TLS 를 풀어 보므로 경로까지 남는다 |

#### egress proxy(iron-proxy)를 켜면

Hermes 의 `proxy.enabled` 는 `iron-proxy` 를 Hermes 쪽에 띄우고 컨테이너에 `HTTPS_PROXY` 와 CA 를 넣는다.
**허용 목록 방식이다.** 기본 목록은 AI provider 주소 몇 개뿐이다.

| 측정 | 결과 |
| --- | --- |
| 기본 목록에서 `pypi.org`, `files.pythonhosted.org`, `registry.npmjs.org`, `example.com`, `github.com` | 모두 403(`rejected_by: allowlist`) |
| 기본 목록에서 `pip download` | "No matching distribution" 로 실패, 약 7.7초 |
| 목록에 pypi 와 npm 을 더한 뒤 `pip download`(5회) | 성공. 첫 회 647ms, 나머지 376ms 에서 392ms. proxy 없이 307ms 에서 388ms |
| 목록에 없는 웹 주소 | 403 |
| 목록에 있지만 proxy 토큰이 없는 provider 요청 | 403 |
| 프록시 환경을 무시하고 소켓을 직접 연다 | **연결된다.** proxy 는 환경 변수를 따르는 프로그램만 제한한다 |

**설치 위치의 가정이 우리 구성과 다르다.**
Hermes 는 컨테이너에 `--add-host host.docker.internal:host-gateway` 를 넣고 proxy 를 그 주소로 가리킨다. proxy 가 Docker 호스트에서 돈다는 가정이다.
Linux 에서 proxy 는 docker0 주소에 뜨고, docker0 이 없으면 loopback 에만 뜬다([`_default_http_listen`](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/proxy_sources/iron_proxy.py#L401)). Hermes 가 컨테이너 안에서 돌면 docker0 이 없어 Hermes 컨테이너의 loopback 에 뜨고, 실행 공간에서 연결되지 않았다(Connection refused).
측정은 컨테이너 안에서 proxy 주소를 직접 주어 했다.

**egress 를 켜면 Docker 접근을 TCP 로 두지 못한다.**
Hermes 는 `docker` CLI 를 부를 때도 proxy 환경 변수를 넣는다. `DOCKER_HOST=tcp://...` 이면 CLI 가 그 요청을 proxy 로 보내 "Cannot connect to the Docker daemon" 으로 실패했다. unix socket 은 영향이 없다.

proxy 의 기록은 `iron-proxy.log` 에 요청마다 한 줄이다. 별도 audit 파일 자리는 있지만 v0.39 는 쓰지 않는다.

### Docker 를 다루는 길

실행 공간을 쓰려면 Hermes 가 컨테이너를 만들 수 있어야 한다.
Hermes 는 Docker 를 컨테이너 생성 요청 본문을 검사하는 socket proxy 로만 다룬다([ADR-086](../../../docs/adr/ADR-086-셸과-파일-도구는-사용자별-docker-실행-공간에서만-돈다.md)).

Hermes 가 쓰는 Docker 명령은 `version`, `info`, `ps`, `inspect`, `image inspect`, `create`, `run`, `start`, `exec`, `rm` 이다. 이미지가 바뀌었는데 로컬에 없으면 `pull` 도 부른다. volume 과 network API 는 쓰지 않는다.

| 길 | 측정 | 판정 |
| --- | --- | --- |
| socket 을 Hermes 에 직접 붙인다 | 동작한다 | Hermes 프로세스나 그 자식(플러그인 MCP 서버 포함)이 뚫리면 호스트 root 와 같다 |
| 경로와 메서드만 제한하는 socket proxy(containers, exec, images, info, version 만 연다) | 실행 공간이 동작한다. volume 과 network 목록은 403 | **`--privileged -v /:/host` 컨테이너 생성이 통과했다.** 호스트 파일 시스템이 보였다 |
| 컨테이너 생성 요청 본문을 검사하는 proxy | 이 저장소에서 측정하지 않았다 | 채택했다. 아래 조건을 본문에서 강제한다 |

본문 검사 proxy 가 거절할 것은 이렇다.

- `Privileged`, `CapAdd` 의 허용 목록 밖, `Devices`, `PidMode`/`IpcMode`/`NetworkMode` 의 `host`, `SecurityOpt` 의 완화
- 허용한 이미지가 아닌 것
- 실행 공간 루트와 운영자가 정한 읽기 전용 경로 밖의 bind
- 허용한 망이 아닌 것
- `hermes-agent=1` label 이 없는 컨테이너에 대한 `exec`, `start`, `rm`

이 proxy 는 운영 저장소가 소유한다.

### 자원

첫 셸 호출은 컨테이너 생성까지 포함해 2~4초, 이어지는 호출은 1초 안쪽이고, 유휴 컨테이너는 메모리를 15 MiB 넘게 쓰지 않았다(4 CPU, 8 GiB VM 측정).
컨테이너는 profile 마다 하나(사용자별 볼륨 방식) 또는 사용자마다 하나(공유 키)다. 셸을 한 번도 쓰지 않은 profile 은 만들지 않는다.
디스크 상한(`container_disk`)은 storage driver 가 XFS pquota 를 지원할 때만 걸린다.

### 근거

- [tools/code_execution_tool.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/code_execution_tool.py#L606)
- [tools/code_execution_rpc.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/code_execution_rpc.py#L118)
- [approval/gate.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/approval/gate.py#L1914)
- [approval/context.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/approval/context.py#L510)
- [tools/results.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/results.py#L1243)
- [tools/terminal_tool.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/terminal_tool.py#L165)
- [terminal_backends/terminal_scope.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/terminal_backends/terminal_scope.py#L120)
- [terminal_backends/docker.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/terminal_backends/docker.py#L692)
- [terminal_backends/docker_egress.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/terminal_backends/docker_egress.py#L29)
- [terminal_backends/credential_files.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/terminal_backends/credential_files.py#L122)
- [terminal_backends/remote_common.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/terminal_backends/remote_common.py#L123)
- [tools/skills_tool_setup.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/skills_tool_setup.py#L47)
- [tools/image_source.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/image_source.py#L234)
- [agent/proxy_sources/iron_proxy.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/proxy_sources/iron_proxy.py#L401)
- [agent/file_safety.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/file_safety.py#L538)
- [gateway/run.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/run.py#L1655)
