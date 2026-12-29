# Hermes 계약: 도구와 스킬의 설정 API

도구와 스킬, 승인 설정을 대시보드 HTTP 로 읽고 쓰는 길과 적용 시점, toolset 과 웹 도구의 동작을 갖는다.
동작은 v1.1.2 소스로 확인했다. 옛 버전을 적은 실측은 v1.1.2 에서는 다시 재지 않았다.

## 도구와 스킬의 설정 API

### 도구와 스킬과 승인 설정을 HTTP 로 쓰는 길

#### 대시보드 설정 API

대시보드 웹서버는 `_profile_scope(profile)` 안에서 profile 의 설정을 읽고 쓴다.
아래 경로는 API server 의 `/v1/runs` 와 다른 서버가 처리한다.

| 경로 | 동작 | 근거 |
| --- | --- | --- |
| `GET /api/config/raw` | `config.yaml` 원문을 읽는다 | [get_config_raw](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/web_routers/analytics.py#L36) |
| `PUT /api/config/raw` | 받은 YAML 로 설정 파일 전체를 바꾼다 | [update_config_raw](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/web_routers/analytics.py#L61) |
| `GET /api/config` | 환경 변수 참조를 펼친 설정을 읽는다. `include_defaults=false` 면 기본값을 더하지 않은 원문 값을 준다 | [get_config](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/web_routers/config_env.py#L87) |
| `PUT /api/config` | 받은 값을 디스크 원문에 병합한다 | [update_config](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/web_routers/config_env.py#L201) |
| `GET /api/tools/toolsets` | toolset 의 이름, 설명, 도구 목록을 읽는다 | [get_toolsets](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/web_routers/tools.py#L239) |
| `PUT /api/tools/toolsets/{name}` | 보통 `platform_toolsets.cli` 를 바꾼다. `stt` 는 `stt.enabled` 를 바꾼다 | [toggle_toolset](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/web_routers/tools.py#L289) |
| `GET /api/skills` | 스킬 목록, 켜짐 여부와 출처를 읽는다 | [get_skills](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/web_routers/skills.py#L391) |
| `PUT /api/skills/toggle` | `skills.disabled` 에 이름을 넣거나 뺀다 | [toggle_skill](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/web_routers/skills.py#L580) |
| `POST /api/skills`, `PUT /api/skills/content` | profile 로컬 스킬을 만들거나 본문을 바꾼다 | [create_skill](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/web_routers/skills.py#L632) |
| `/api/mcp/servers` 계열 | `mcp_servers` 를 조회, 추가, 교체, 삭제하고 `enabled` 를 바꾼다 | [mcp.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/web_routers/mcp.py#L82) |

`PUT /api/config` 는 객체를 재귀로 병합하고 목록은 받은 값으로 통째로 바꾼다. 키를 지우려면 본문의 `unset` 에 경로를 준다.
따라서 `platform_toolsets.api_server`, `agent.disabled_toolsets`, `skills.external_dirs` 를 각각 원하는 목록으로 쓸 수 있다.
병합의 바탕은 디스크 원문이라 `${VAR}` 참조는 그대로 남는다.
반면 `GET /api/config` 의 응답에는 펼친 비밀값이 들어간다.
기계용 설정 조회에는 `GET /api/config/raw` 를 쓰되 원문도 민감한 설정으로 취급한다.

**대시보드 toolset 토글은 API 실행의 도구를 바꾸지 않는다.**
API 실행은 `platform_toolsets.api_server` 를 읽는다.
스킬 토글의 `skills.disabled` 는 그 profile 의 모든 platform 에 적용된다.
platform 별 `skills.platform_disabled.<platform>` 은 이 토글 경로로 쓰지 않는다.
필수 스킬 `hermes-agent` 는 [ESSENTIAL_SKILLS](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/skill_utils.py#L336) 로 보호되어 끌 수 없다.

기계용 인증은 ["profile 을 HTTP 로 만드는 길"](profile-provisioning.md#profile-을-http-로-만드는-길) 의 token provider 를 쓴다.

#### 변경이 적용되는 시점

| 바꾸는 것 | 적용 시점 | 근거 |
| --- | --- | --- |
| `platform_toolsets.api_server`, `agent.disabled_toolsets` | 다음 실행. 재시작이 필요 없다 | [_create_agent](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server.py#L2118) 가 실행마다 새 agent 를 만들고 profile 설정을 읽는다 |
| 도구 정의 | 다음 실행 | [get_tool_definitions](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/schemas.py#L103) 의 캐시 키에 toolset 목록과 설정 파일 지문이 들어 있다 |
| `skills.external_dirs`, `skills.disabled` | 다음 실행 | 스킬 색인 캐시 키에 경로와 비활성화 목록이 들어 있다 |
| 로컬이나 연결된 디렉터리 안의 스킬 추가, 삭제, 수정 | 다음 실행. 어느 프로세스가 바꿨는지와 상관없다 | [_build_skills_system_prompt_inner](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/prompt_builder.py#L1392) 의 캐시 키에 `SKILL.md` 의 파일 서명이 들어 있다 |
| `SKILL.md` 본문 | 다음 `skill_view`. 재시작이 필요 없다 | `skill_view` 가 파일을 직접 읽는다 |
| `mcp_servers` 추가, 삭제, 정의 변경 | gateway 의 MCP 설정 맞추기 작업의 다음 주기. 재시작이 필요 없다 | 아래 "profile 생성과 Control Plane MCP" |
| 이미 연결된 MCP 서버의 허용 목록 | 다음 실행 | `_get_platform_tools` 가 실행마다 교집합을 만든다 |
| `approvals.mode`, `deny`, `timeout`, `cron_mode`, `unattended_mode`, `single_query_mode` | 다음 명령 판정 | [approval/context.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/approval/context.py#L448) 의 읽기 함수가 판정 때 설정을 읽는다 |
| `command_allowlist` | 다음 명령 판정 | [_sync_permanent_from_disk](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/approval/gate.py#L499) 가 판정 때마다 디스크와 달라진 것을 맞춘다 |
| `delegation.subagent_auto_approve` | 다음 위임 | [_get_subagent_approval_callback](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/subagents/config.py#L56) |

진행 중인 실행은 이미 만든 agent 의 도구 목록을 계속 쓴다.
`approvals.deny` 는 mode 와 yolo 판정보다 먼저 검사한다.
`approvals.mode` 를 바꾸며 보내는 `session.info` 는 대시보드 자기 profile 의 대화에만 간다.
API 경로에서 새 승인 설정을 읽는 것과는 별개다.

공유 listener 의 요청 문맥은 [_profile_runtime_scope](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/run.py#L1655) 가 만들고, contextvar 를 통해 작업 스레드로 전달된다.
도구, 스킬, 승인 설정과 `command_allowlist`, MCP 연결은 모두 요청 profile 의 것을 쓴다.
gateway 재시작만 그 listener 가 제공하는 모든 profile 의 실행에 영향을 준다.

#### 대화 뒤의 되돌아보기

Hermes 는 답을 끝낸 뒤 기억이나 스킬을 돌아볼 때가 됐으면 같은 대화를 모델에 한 번 더 보낸다(background review).
**profile 설정의 `auxiliary.background_review.enabled` 가 `false` 면 스스로 시작하지 않는다.** 사용자가 시킨 답이 아니라 모든 profile 에서 끈다(사용자 결정 2026-12-24).

| 무엇 | 동작 | 근거 |
| --- | --- | --- |
| 기본값 | 켜짐 | [config_defaults.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/config_defaults.py#L770) |
| 값을 읽는 함수 | 값이 없거나, 객체가 아니거나, 설정을 읽지 못하면 켜진 것으로 본다. 그래서 값을 꼭 적는다 | [load_background_review_settings](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/background_review.py#L308) |
| 값을 보는 자리 | 호출을 시작하기 직전에 요청 profile 의 설정을 읽는다. 다음 답부터 적용되고 gateway 재시작이 필요 없다 | [_spawn_background_review](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/run_agent.py#L820) |
| 미뤄 둔 호출 | 로컬 모델이라 쉴 때까지 미룬 호출도 시작할 때 값을 다시 본다 | [_still_enabled](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/review_idle_queue.py#L204) |
| 끄지 못하는 것 | 사람이 직접 부르는 `/refine` 은 이 값을 보지 않는다 | 위 `_spawn_background_review` 의 `explicit` |

`memory.nudge_interval` 과 `skills.creation_nudge_interval` 은 되돌아볼 때를 세는 간격이다. 끄는 데는 쓰지 않는다.
스킬을 정리하는 curator 는 따로 돌지만 기본값(`curator.consolidate: false`)에서는 모델을 부르지 않아 고치지 않는다([config_defaults.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/config_defaults.py#L1413)).

새 profile 은 두 profile 틀이 끄고, 이미 있는 profile 은 대시보드 plugin 의 `background_review.py` 가 기동 때 끈다. 우리 `PUT /api/config` 는 이 칸을 받지 않아 저장으로 다시 켜지지 않는다.
managed scope 가 이 칸을 `true` 로 두면 profile 의 값보다 우선하므로 거기에는 적지 않는다.
소스 대조는 `hermes/tests/contract/test_background_review_contract.py`, 기동 때 끄기는 `test_background_review.py` 가 본다.

#### toolset 의 목록과 접근 범위

[TOOLSETS](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/toolsets.py#L91) 와 [CONFIGURABLE_TOOLSETS](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/toolsets.py#L723) 를 대조한 결과다.
**profile 분리는 셸이나 파일 도구의 파일 접근을 격리하지 않는다.**
terminal backend 가 `local` 이면 이 도구는 같은 컨테이너 안의 다른 profile 파일도 읽고 쓴다.
`terminal`, `file`, `code_execution` 을 docker 실행 공간으로 옮기는 계약과 남는 구멍은 [실행 공간](sandbox.md) 이 갖는다.

| toolset | 대표 도구 | 접근 범위 | 설정 목록 |
| --- | --- | --- | --- |
| `terminal` | `terminal`, `process_manage` | 셸이 접근하는 파일, 네트워크와 프로세스 | 있다 |
| `file` | `read_file`, `write_file`, `patch`, `search_files` | 컨테이너 파일 시스템 읽기, 쓰기 | 있다 |
| `code_execution` | `execute_code` | Python 에서 열린 다른 도구를 호출한다 | 있다 |
| `browser` | `browser_exec`, `browser_cdp`, `browser_dialog`, `browser_vault` | 브라우저 조작, 페이지 스크립트와 외부 웹. `browser_exec` 는 `terminal` 도구가 있어야 나온다 | 있다 |
| `computer_use` | `computer_use` | 데스크톱 화면과 입력 | 있다 |
| `web`, `x_search` | `web_search`, `web_extract`, `x_search` | 외부 검색, 추출 API. `x_search` 는 기본 꺼짐 | 있다 |
| `memory`, `session_search` | 같은 이름의 도구 | profile 기억 읽기, 쓰기와 지난 대화 검색 | 있다 |
| `skills` | `skills_list`, `skill_view`, `skill_manage` | 스킬 읽기, 쓰기. 외부 스킬도 쓰기 가능하면 수정할 수 있다 | 있다 |
| `cronjob`, `delegation` | `cronjob_manage`, `delegate_task` | 무인 예약 실행과 자식 agent 생성 | 있다 |
| `image_gen`, `video_gen` | `image_generate`, `video_generate`, `xai_video_edit`, `xai_video_extend` | 외부 유료 생성 API. `video_gen` 은 기본 꺼짐 | 있다 |
| `tts`, `stt` | `text_to_speech`. `stt` 는 도구가 없다 | 음성 합성, 인식 API. 인식은 `stt.enabled` 로 켠다 | 있다 |
| `vision`, `video` | `vision_analyze`, `video_analyze` | 이미지, 영상 분석. `video` 는 기본 꺼짐 | 있다 |
| `todo`, `clarify` | `todo_list`, `clarify` | 실행 안의 할 일과 사용자 질문 | 있다 |
| `context_engine` | 엔진이 정한다 | 기본 엔진이 아닐 때 도구가 생긴다 | 있다 |
| `connections` | `manage_connections` | 원격 연결 도구 찾기와 실행, 계정 승인 | 있다 |
| `discord`, `discord_admin` | 같은 이름의 도구 | Discord 읽기, 참여, 관리. 기본 꺼짐, Discord 전용 | 있다 |
| `kanban` | `kanban_*` | 디스패처가 띄운 작업자의 작업판. 기본 꺼짐 | 있다 |
| `a2a`, `homeassistant`, `spotify`, `yuanbao` | plugin 이 정한다 | 그 plugin 을 켰을 때만 생기는 plugin toolset. `a2a` 와 `spotify` 는 기본 꺼짐 | 없다 |
| `project`, `desktop_ui`, `bot_room`, `onboarding`, `catalog` | GUI 또는 해당 platform 전용 | API 경로와 관계없다 | 없다 |

[_get_platform_tools](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/toolsets.py#L1009) 는 활성화 규칙을 적용한 뒤 `agent.disabled_toolsets` 를 뺀다.
이름만 빼지 않고 도구 단위로 뺀다. `debugging` 같은 묶음 이름을 막으면 그 묶음의 도구만 든 toolset 도 빠진다.
없는 비활성화 이름은 오류 없이 무시된다.
허용 목록의 잘못된 이름은 목록 전체가 무효일 때만 마지막 검사에서 알린다.

`platform_toolsets.api_server` 에 이름을 명시해도 그 목록만 켜지는 것은 아니다.

- `known_plugin_toolsets` 에 없는 plugin toolset 은 기본 꺼짐 목록을 제외하고 켜진다. 아래 "plugin toolset 이름" 을 본다.
- 등록된 MCP 서버 이름을 하나도 적지 않으면 켜진 MCP 서버가 모두 통과한다. 꺼 둔 서버의 이름을 적은 것도 고른 것으로 본다.
  전부 막으려면 `no_mcp` 를 둔다. 빈 목록 `[]` 은 MCP 까지 포함해 도구를 하나도 켜지 않는다.
- 기본이 아닌 context engine 을 고르면 `context_engine` 은 차단 목록에 있어도 켜진다.
- 새로 나온 내장 toolset 을 저장된 목록에 더하는 규칙이 있다. v1.0.8 의 추가 목록은 비어 있다.

허용 목록 키를 없애면 `hermes-api-server` 복합 toolset 을 쓴다.
기본 꺼짐 목록을 뺀 결과는 다음과 같다.

```text
browser, code_execution, connections, cronjob, delegation, file, image_gen, memory,
session_search, skills, terminal, todo, vision, web
```

2026-12-16 개정. 내장 위임 묶음 `delegation` 은 새 에이전트의 profile 틀과 Control Plane 기본 목록에서 빠진다.
기존 에이전트의 API 도구 목록에서도 Control Plane 기동 점검이나 다음 도구 저장 때 빠진다.
저장에 성공하면 다음 API 실행부터 모델 요청에 `delegate_task` 정의가 들어가지 않는다.
다른 에이전트에게 일을 맡길 때는 `fos-assistant` MCP 의 `agent_delegate` 를 쓴다.
내장 위임의 결과와 사용량을 받는 경로는 [위임 계약](delegation.md) 에 있다.

managed scope 의 [apply_managed_overlay](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/managed_scope.py#L183) 는 설정 leaf 마다 사용자 값보다 우선한다.
목록은 통째로 바뀌고 managed scope 는 프로세스에 하나다.
여기에 `agent.disabled_toolsets` 를 두면 모든 profile 에 같은 목록이 적용되어 profile 별 목록을 대신한다.

#### 웹 검색 서비스

소스로만 확인했고 운영 왕복으로는 확인하지 않았다.
`web` toolset 의 `web_search` 와 `web_extract` 가 어느 서비스로 도는지는 profile 설정의 `web` 절이 정한다. 이 저장소가 어떻게 쓰는지는 [`docs/features/chat/answer-quality/flow.md`](../../../docs/features/chat/answer-quality/flow.md) 의 "검색 서비스" 가 갖는다.

| 무엇 | 동작 | 근거 |
| --- | --- | --- |
| 서비스 고르기 | `web` 절의 `search_backend` 가 검색을, `extract_backend` 가 본문 읽기를 정한다. 둘 다 없으면 같은 절의 `backend`, 그것도 없으면 key 가 있는 서비스, key 없이 되는 서비스 순으로 스스로 고른다 | [_get_search_backend](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/web_tools.py#L177), `_get_extract_backend` |
| OpenAI 내장 검색 | `search_backend` 가 `openai-native` 이고 요청이 ChatGPT 구독 경로(Codex backend)로 갈 때, 모델에 주는 `web_search` 함수를 OpenAI 서버가 실행하는 내장 검색 도구로 바꿔 보낸다. 검색만 맡고 본문 읽기는 다른 서비스가 맡는다 | [_openai_prefers_native_web_search](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/transports/codex.py#L213) |
| 내장 검색의 사건 | 서버에서 돈 검색은 응답의 `web_search_call` 항목으로 오고 Hermes 는 이것을 도구 호출로 다루지 않는다. `tool.started` 와 `tool.completed` 가 오지 않아 Control Plane 의 실행 사건에 검색이 남지 않는다. 답의 출처 주석도 읽지 않아 출처는 모델이 답 글에 쓴 링크로만 남는다 | [_SERVER_SIDE_TOOL_CALL_TYPES](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/codex_responses_adapter.py#L231) |
| 내장 검색과 다른 경로 | 내장 검색을 고른 채 ChatGPT 구독 경로가 아닌 모델로 돌면 `web_search` 가 오류를 돌려준다. 다른 서비스로 넘어가지 않는다 | [provider.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/plugins/web/openai_native/provider.py#L68) |
| key 가 있는 서비스의 순서 | 고른 값이 없으면 `TAVILY_API_KEY`, `PERPLEXITY_API_KEY`, `EXA_API_KEY`, `PARALLEL_API_KEY`, `KEENABLE_API_KEY`, `FIRECRAWL_API_KEY` 순으로 key 가 있는 첫 서비스를 쓴다. 그 뒤는 Nous 관리형 gateway, SearXNG, Brave, DDGS 패키지, plugin 서비스 순이고, 모두 없으면 key 없는 무료 서비스를 쓴다. 공식 이미지에는 DDGS 패키지가 들어 있어 값을 비워 두면 무료 서비스까지 가지 않는다. DDGS 는 본문을 읽지 못한다. 그래서 profile 틀이 두 값을 `exa` 로 정한다 | [_autodetect_backend](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/web_tools.py#L118), `_keyless_backend` |
| 무료 서비스가 한도에 걸렸을 때 | key 없이 도는 호출은 `web` 절에 이름을 정한 서비스에서 시작해, 한도에 걸리면 `exa`, `parallel`, `firecrawl`, `keenable` 순(끝 다음은 처음)의 다음 무료 서비스로 넘어간다. 이름을 정해도 넘어가며, 다음 호출은 다시 정한 서비스에서 시작한다. 검색은 한도 오류나 서비스의 HTTP 401, 402, 403, 5xx 거절에서 넘어가고 다른 오류면 멈춘다. 본문 읽기는 담긴 주소가 모두 한도 오류일 때만 넘어가고, 페이지가 스스로 낸 429 는 세지 않는다. 한도 오류는 오류 글의 `rate limit`, `429`, `quota exceeded` 같은 표시로 알아본다 | [_ring_order](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/plugins/web/keyless_mcp.py#L386), [search_with_failover](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/plugins/web/keyless_mcp.py#L419), [extract_with_failover](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/plugins/web/keyless_mcp.py#L437) |
| key 를 읽는 곳 | profile 마다 실행 범위가 따로라 Hermes 프로세스의 환경 변수는 보이지 않는다. 그 profile 의 `.env` 나, 모든 profile 에 덮어 적용되는 관리용(managed scope) `.env` 에 있어야 한다 | [get_secret](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/secret_scope.py#L245), `build_profile_secret_scope` |
| key 가 있는 호출이 실패했을 때 | `web.keyless_rescue`(기본 켜짐)이면 그 호출 하나만 key 없는 무료 서비스로 다시 해 본다. 다음 호출은 다시 key 가 있는 서비스로 간다. 본문 읽기는 담긴 주소가 모두 실패했을 때만 다시 해 보고, 그 페이지가 스스로 낸 HTTP 4xx, 5xx 가 섞여 있으면 하지 않는다. 실패한 검색 응답은 캐시하지 않는다 | [_fetch_with_rescue](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/web_tools_extract.py#L155), [_memoized_search](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/web_tools.py#L363) |
| 본문 읽기 제한 시간 | `web.extract_timeout` 초(기본 120, 0 이하면 제한 없음)가 지나면 그 호출에 담긴 주소 모두를 시간 초과 실패로 돌려준다. 한 호출 안의 주소는 같은 제한 시간을 나눠 쓴다. 제한은 첫 서비스에만 걸린다. key 가 있는 서비스가 시간 초과되면 무료 등급으로 다시 해 보는 쪽에는 제한이 없다. key 가 없으면 첫 서비스가 무료 등급이고 다시 해 보지 않아 호출 전체가 제한 안에 든다 | [_extract_timeout_seconds](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/web_tools_extract.py#L136) |
| 날짜 | 시스템 프롬프트에 대화를 시작한 날짜가 든다. 문맥을 마지막으로 다시 만든 날이 그와 다르면 그 날짜도 든다. turn 마다 갱신되지 않는다. 그래서 Control Plane 이 실행마다 한국 날짜 줄을 따로 넣는다 | [system_prompt.py](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/system_prompt.py#L609) |

#### 웹 도구의 결과

`fos-ctx` 가 이 결과에서 주소를 뽑아 Control Plane 에 알린다([`fos-ctx` README](../../plugins/fos-ctx/README.md) 의 "찾은 주소를 알린다").

| 무엇 | 동작 | 근거 |
| --- | --- | --- |
| `web_search` 의 결과 | JSON 글 `{"success": true, "data": {"web": [{"title", "url", "description", "position"}]}}` 이다. 실패는 `{"success": false, "error": "..."}` 이고 `error` 에 예외 글이 든다 | [web_search_tool](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/web_tools.py#L310) |
| `web_extract` 의 결과 | JSON 글 `{"results": [{"url", "title", "content", "error"}]}` 이다. `url` 은 요청한 주소, `content` 는 마크다운 본문이다. 본문을 LLM 으로 요약하지 않는다. 상한(기본 15,000자)을 넘는 본문은 앞과 뒤만 남긴다. 본문 안의 base64 사진은 `[IMAGE: alt]` 로 바꾸고 사진의 실제 주소는 링크로 남긴다 | [web_extract_tool](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/web_tools.py#L405), [_trim_results](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/web_tools_truncate.py#L191) |
| 결과 hook 이 받는 글 | `transform_tool_result` 는 자르지 않은 결과 글 전체와 `tool_call_id` 를 받는다. Control Plane 이 받는 `tool.completed` 의 `preview` 는 빈 문자열이라 주소를 뽑는 데 쓸 수 없다([Runs 사건](runs-api.md)) | [_apply_transform_tool_result_hook](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/calls.py#L491) |
| OpenAI 내장 검색 | 검색이 Hermes 의 도구로 돌지 않아 결과 hook 이 불리지 않는다. 위 "웹 검색 서비스" 를 본다 | 위와 같다 |

상품 사진을 위한 `product_page_read`는 fos-ctx가 `PluginContext.register_tool`로 자기 toolset `fos-product-page`에 등록하는 비동기 도구다. 이 toolset은 웹 검색(`web`)을 허락한 profile에서만 켠다. 아래 "plugin toolset 이름"을 본다. 기본 `web_extract`의 등록부는 마크다운으로 읽고, `_trim_results`가 제공자 메타데이터를 빼므로 상품 사진용 원본 HTML은 별도로 받는다.

플러그인은 Hermes의 무료 Firecrawl 클라이언트와 같은 API에 `rawHtml`을 요청하고, 다음 무료 공급자로 Jina Reader를 쓴다. 두 공급자가 보고한 최종 주소와 요청 주소에 모두 `_validate_extract_urls`, `async_is_safe_url`, `check_website_access`를 적용한다. 사용하는 내부 함수와 등록부는 `hermes/tests/contract/test_found_links_contract.py`가 대조한다. 사용한 공급자와 넘김 횟수는 호출 기록에 남기고, 원본 HTML은 상품 사진 후보를 뽑은 뒤 버린다. 설정과 조회는 [비서가 찾은 사진](../../../docs/features/chat/agent-found-image/flow.md#상품-페이지-읽기)에 있다.

#### plugin toolset 이름

**plugin 도구는 Hermes 기본 toolset 이름(`web` 등)으로 등록하지 않는다.**
plugin 이 `register_tool(toolset=...)` 에 준 이름은 plugin toolset 이 된다(`_get_plugin_toolset_keys`).
[_enabled_plugin_toolsets](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/toolsets.py#L965) 는 그 platform 의 `known_plugin_toolsets` 에 없는 plugin toolset 을 허용 목록과 상관없이 켠다. 기본 꺼짐 목록에 있거나 plugin 이 `default_platforms` 로 그 platform 을 뺀 것은 켜지 않는다.
그래서 내장 이름으로 등록하면 그 내장 toolset 전체가 허용 목록 밖에서 열린다.
2026-11-21 에 상품 페이지 도구를 `web` 으로 등록해, 웹 검색을 허락하지 않은 손님 profile 에 웹 검색이 열린 일이 있었다.

`known_plugin_toolsets` 는 Hermes 의 도구 화면 저장([_save_platform_tools](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/tools_config.py#L389))만 쓴다. 대시보드 `PUT /api/config` 처리기는 쓰지 않는다.
그래서 우리 쪽이 이렇게 맞춘다.

| 무엇 | 어디 |
| --- | --- |
| 새 profile 의 `known_plugin_toolsets.api_server` 에 `fos-product-page` 를 적는다 | profile 틀 |
| API 허용 목록을 쓸 때 같은 기록을 적고, 목록의 `fos-product-page` 를 `web` 에 맞춘다. 새 이름을 모르는 이전 Control Plane 이 `web` 만 보내도 함께 켠다 | `dashboard-profile-api` 의 `product_page_toolset.py` |
| 기동 때 이미 있는 profile 의 기록을 채우고 허용 목록의 `fos-product-page` 를 Hermes 가 최종 계산한 웹 검색 권한에 맞춘다. 문자열로 저장된 옛 목록과 `agent.disabled_toolsets` 도 Hermes 처럼 해석한다 | 같은 파일의 기동 이관 |
| Hermes 에 쓰는 목록에 `web` 이 있을 때만 `fos-product-page` 를 둔다 | Control Plane `HttpHermesToolsetClient` |

`fos-attachments` 는 기록에 적지 않아 모든 profile 에서 켜진다. 현재 실행의 대화 사진만 읽어 그대로 둔다.
규칙의 소스 대조는 `hermes/tests/contract/test_found_links_contract.py`, 저장과 이관은 `test_product_page.py` 가 본다.

#### 설정 API와 profile 경계

`PUT /api/config` 는 `model`, `approvals`, `mcp_servers`, `terminal`, `memory` 같은 다른 키도 막지 않는다. 키를 골라 허용하는 기능은 Hermes 에 없다.
본문에 `profile`이 있으면 query의 `profile`보다 먼저 선택한다.
[_profile_scope](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/web_server_profiles.py#L213)는 선택한 profile의 설정과 스킬 경로를 가리키지만 요청자가 그 profile의 주인인지는 판단하지 않는다.
[token_auth_middleware](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/hermes_cli/dashboard_auth/token_auth.py#L73)도 등록된 경로의 토큰만 인증하고 메서드와 본문을 제한하지 않는다.
그래서 이 경로를 토큰에 열면 모든 profile 의 모든 키가 열린다.

plugin 미들웨어가 `await request.json()`으로 본문을 먼저 읽어도 처리기는 같은 본문을 다시 읽어 저장한다(v0.21.3 실측).
따라서 plugin은 JSON 객체의 최상위 키와 `config` 아래 키를 정확히 검사하고, query와 본문의 profile이 모두 토큰에 묶인 대상과 같은지 확인해야 한다.

현재와 같은 단일 서비스 토큰에는 profile 신원이 들어 있지 않다.
그 토큰으로 요청한 서로 다른 사용자 사이의 profile 경계를 plugin만으로 증명하려면 profile별 토큰 또는 서버가 검증하는 profile 신원값이 추가로 필요하다.
Control Plane이 주인을 검사해 정확한 profile만 보낼 수는 있지만, 공유 토큰 자체가 유출되면 다른 profile을 지정할 수 있다.
`GET /api/config`는 환경 변수 참조를 펼친 설정을 돌려줄 수 있으므로 도구 화면의 조회 경로로 열지 않는다.

도구 선택값을 저장할 때는 제품이 허용한 이름만 받아 목록 전체를 계산하고, `memory`를 항상 제거해야 한다.
Control Plane MCP(`fos-assistant`)의 서버 이름은 API 허용 목록에 계속 남겨야 한다. 연결을 붙인 에이전트의 profile 도 같고, 그 목록에는 붙인 플러그인의 서버 이름이 함께 있다. 도구 저장은 그 이름을 함께 보내고, 대시보드 plugin 은 그 이름이 빠진 목록을 거절한다([`docs/features/connectors/connector/flow.md`](../../../docs/features/connectors/connector/flow.md) 의 "바인딩 설치").
등록된 MCP 서버 이름이 하나도 없는 목록은 빈 목록이 아니면 모든 활성 MCP 서버를 통과시키므로, 알 수 없는 이름만 남은 목록을 허용해서는 안 된다.
`_get_platform_tools`로 저장 뒤 실제 목록을 계산해 허용 목록과 대조한다.
새 plugin toolset은 저장 목록에 없어도 자동으로 켜질 수 있고, `agent.disabled_toolsets`는 목록을 계산한 뒤에 적용되므로 둘 다 확인해야 한다.
`agent.disabled_toolsets`에서 이름을 빼면 목록이 없는 platform 과 `hermes-discord` 같은 묶음 이름만 적은 platform 도 결과가 바뀐다. 대시보드 plugin 은 그런 platform 을 지금 계산 결과의 명시 목록으로 먼저 고정하므로, 그 platform 은 뒤에 Hermes 가 묶음에 더하는 도구를 자동으로 받지 않는다.
profile 설정 때문에 고칠 수 없는 두 거절(다른 platform 의 목록이 바뀐다, 요청 밖 API 도구가 열린다)은 400 본문에 `code: profile_config_conflict`를 넣고, Control Plane 은 이 값을 받으면 그 기본 도구를 다시 켜려 하지 않는다.

#### 도구 목록 조회와 버전 차이

**두 경로의 응답 모양과 `enabled` 의 기준이 다르다.**

| 경로 | 응답 | `enabled` 의 기준 |
| --- | --- | --- |
| 대시보드 `GET /api/tools/toolsets` | 항목 배열. 칸은 `name`, `label`, `description`, `platform`, `platform_label`, `enabled`, `available`, `configured`, `tools` | 대부분 `cli`. API 실행의 켜짐 상태와 다를 수 있다 |
| API server 의 [GET /v1/toolsets](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/platforms/api_server.py#L2324) | `{"object": "list", "platform": "api_server", "data": [...]}`. 칸은 `name`, `label`, `description`, `enabled`, `configured`, `tools` | `api_server` |

두 목록 모두 `context_engine`, `discord`, `discord_admin` 을 빼고([UNLISTED_TOOLSETS](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/toolsets.py#L761)) MCP 서버 이름을 넣지 않는다.
따라서 Control Plane MCP 서버 `fos-assistant`는 설정에 넣되, 저장 뒤 이 경로로 다시 읽은 결과와 비교하지 않는다.

#### 지난 대화 검색의 범위

`session_search` 는 사용자 한 사람의 대화에 갇히지 않는다.

| 호출 | 읽는 범위 |
| --- | --- |
| `profile` 인자 없음 | 지금 profile 의 `state.db` 에 있는 모든 대화. API, Discord, CLI 를 가리지 않는다 |
| `profile` 인자 있음, 기본 profile 에서 부름 | 그 이름의 profile 의 `state.db` 를 읽기 전용으로 연다 |
| `profile` 인자 있음, 공유 gateway 의 다른 profile 에서 부름 | 자기 profile 이 아니면 거절한다 |

거절은 [_cross_profile_reads_confined](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/session_search_tool.py#L882) 가 판정하고 [_resolve_profile_db](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/session_search_tool.py#L905) 가 한다.
`kanban`, `subagent`, `tool` 에서 시작한 세션만 목록에서 뺀다.
다른 사용자의 대화가 섞일 수 있어 이 도구는 관리자 등급이다([ADR-029](../../../backend/docs/adr/ADR-029-에이전트-도구는-control-plane-이-등급으로-판정하고-hermes-설정-api-로-쓴다.md)).

#### 스킬 파일과 색인 적용 시점

대시보드의 `POST /api/skills`와 `PUT /api/skills/content`는 `SKILL.md` 하나만 만들거나 바꾼다.
생성에는 YAML frontmatter의 `name`, `description`, 비어 있지 않은 본문이 필요하다.
스킬 이름과 범주 이름은 최대 64자이며 소문자, 숫자, 점, 밑줄, 붙임표를 쓴다. `SKILL.md`는 최대 100,000자다.

| 검사 | 언제 | 세는 법 |
| --- | --- | --- |
| 설명 60자([_description_budget_error](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/skill_manager_tool.py#L200)) | 새 스킬을 만들 때와, 고치면서 설명을 바꿀 때. 바꾸지 않은 옛 긴 설명은 그대로 저장된다 | 앞뒤 공백과 앞뒤 따옴표를 뺀 Python 문자 수, 곧 code point 수 |
| 설명 1024자([_validate_frontmatter](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/skill_manager_tool.py#L173)) | 늘 | 앞뒤를 빼지 않은 문자 수 |
| 앞머리 뒤 본문 | 늘 | 닫는 `---` 줄 뒤가 공백뿐이면 "SKILL.md must have content after the frontmatter" 로 거절한다 |

60자는 기본값이고 profile 설정 `skills.index_desc_limit` 으로 1024자까지 늘릴 수 있다.
색인은 [clip_skill_description](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/skill_utils.py#L983) 이 같은 방법으로 앞뒤를 뺀 설명을 이 폭에 맞춰 낱말 경계에서 자르고 `...` 을 붙인다.
Control Plane 이 저장 규칙을 이 검사에 맞추는 까닭은 [에이전트와 스킬의 정한 규칙](../../../docs/features/agent/agent-skill/README.md#정한-규칙)에 있다.

이 두 HTTP 경로에는 `references/`, `templates/`, `assets/`, `scripts/` 파일 인자가 없다.
`skill_manage(write_file)`는 해당 네 하위 디렉터리의 텍스트 파일을 다루며 파일당 1 MiB와 100,000자 제한이 있지만, 대시보드 HTTP 경로로 노출되지 않았다.
`DELETE /api/skills`는 없다. 스킬을 빼려면 `skills.external_dirs`에서 경로를 뺀다.

공유 gateway 의 색인은 디렉터리의 `SKILL.md` 가 바뀌면 다음 실행에서 새로 만들어진다. 대시보드처럼 다른 프로세스가 바꿔도 같다.
[reload_skills](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/agent/skill_commands.py#L901) 는 명령 목록을 다시 훑고 색인 캐시는 비우지 않는다.
바인딩 설치가 스킬 파일을 바꿀 때 `skills.disabled` 의 색인 표식(`fos-skill-index-` 앞머리)도 바꾸는 것은, 캐시 키에 디렉터리 내용이 없던 옛 버전 때문이다([ADR-20261204 / connector-apply](../../../connectors/docs/adr/ADR-20261204-connector-apply.md)).

올린 스킬 묶음은 새 버전 디렉터리에 전부 쓴 뒤 검사하고, 마지막 `PUT /api/config`에서 그 디렉터리를 `skills.external_dirs`에 게시한다.
기존 경로를 덮어쓰면 쓰는 도중의 내용이 다음 실행에 보일 수 있다.
profile 로컬 스킬이 같은 이름이면 외부 스킬보다 먼저 선택되므로 이 경로와 `POST /api/skills`를 같은 이름에 섞지 않는다.
실행 중인 요청은 이미 만든 프롬프트를 계속 쓸 수 있다.

#### profile 생성과 Control Plane MCP

profile 을 만드는 요청의 동작은 [profile 생성](profile-provisioning.md) 이 갖는다.
생성 본문의 `mcp_servers` 와 `POST /api/mcp/servers` 는 모두 설정 저장이지 gateway 연결 완료가 아니다.

공유 gateway 는 새 profile 을 받으면 [_after_profiles_added](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/run_profile_reconcile.py#L559) 에서 MCP 발견을 한 번 시도한다.
그 뒤에는 housekeeping 이 60초마다 profile 마다 `mcp_servers` 와 살아 있는 연결을 맞춘다([_mcp_config_reconciler](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/gateway/run_profile_reconcile.py#L769)).

| 달라진 것 | [reconcile_mcp_servers_with_config](https://github.com/NousResearch/hermes-agent/blob/v1.1.2/tools/mcp/runtime.py#L766) 의 동작 |
| --- | --- |
| 새 이름 | 연결한다. 앞서 실패한 서버는 30초에서 600초까지 늘어나는 대기가 끝난 뒤에 다시 연결한다 |
| 빠졌거나 `enabled: false` 인 이름 | 그 서버만 끊는다 |
| 같은 이름의 명령, 인자, 주소, 헤더, 환경 변수. `${VAR}` 로 참조한 `.env` 값만 바뀐 것도 같다 | 끊고 다시 연결한다 |
| 같은 이름의 도구 허용 목록, 제한 시간 같은 노출 정책 | 연결을 둔 채 바꾼다 |

`.env` 값만 바꾸면 연결을 구분하는 값이 달라지는 것은 2026-12-24 에 v1.0.8 소스를 가짜 값으로 돌려 확인했다. gateway 를 띄워 재지는 않았다.
플러그인 설치는 이름만 비교하던 옛 버전에 맞춰, 정의나 `.env` 값을 바꾸면 그 서버를 껐다 켠다. 판정과 근거는 [ADR-20261204 / connector-apply](../../../connectors/docs/adr/ADR-20261204-connector-apply.md) 가 갖는다.
`/reload-mcp` 는 대기를 무시하고 바로 다시 연결하지만 대화 명령이고 기본으로 확인을 거친다. 이 기능을 부르는 전용 HTTP 경로는 찾지 못했다.
