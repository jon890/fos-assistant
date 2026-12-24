# Hermes 계약: 위임

내장 delegation 의 자식 실행, 결과와 토큰, 제한 시간, 취소의 동작을 갖는다.

## 위임

이 파일의 소스 근거는 v1.0.8 이다. 실측은 잰 버전을 함께 적었고 v1.0.8 에서는 다시 재지 않았다.

### 내장 delegation 이 실제로 하는 것

`delegate_task` 가 그 도구다. 부모 실행이 이 도구를 부르면 Hermes 가 자식 agent 를 만든다.
코드는 `agent/subagents/` 에 있고 모델에게 보이는 도구 정의는 `tools/delegate_task_tool.py` 에 있다.

#### 부모의 `instructions` 는 자식에게 가지 않는다

**Control Plane 이 `instructions` 로 주입한 Memory 는 subagent 로 넘어가지 않는다.**

[`agent/subagents/spawn.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/spawn.py#L204) 의 `_build_child_agent` 가 자식을 `skip_context_files=True` 로 만들고 자식 system prompt 를 새로 쓴다. 부모의 `instructions` 는 넣지 않고, 작업 폴더를 아는 경우에만 그 폴더의 `AGENTS.md` 같은 문맥 파일을 넣는다.
`skip_memory` 도 참이다. `compression.checkpoint_required` 를 켠 profile 만 예외인데 기본값은 거짓이고 우리 profile 틀도 켜지 않는다.
v0.21.0 실측에서도 부모는 `instructions` 에 넣은 표지 줄을 답했고, 같은 질문을 받은 자식은 표지가 없다고 답했다.

부모에 넣은 개인 Memory 가 자식에게 전해지지 않으므로 privacy 에는 안전하다.
대신 자식에게 무언가를 알려야 하면 `goal` 이나 `context` 에 직접 적어야 하고, 그 본문에 무엇을 담을지는 Control Plane 이 정해야 한다.

#### 자식 도구의 허용 범위

[`agent/subagents/toolsets.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/toolsets.py#L85) 의 `_resolve_child_toolsets` 가 정한다.

| 항목 | 동작 |
| --- | --- |
| toolset | 부모의 `enabled_toolsets` 를 물려받는다. 목록을 따로 준 자식도 부모와의 교집합만 받는다. 부모에 없는 `terminal`, `file` 을 받지 못한다 |
| 항상 제외하는 도구 | `DELEGATE_BLOCKED_TOOLS` 의 `delegate_task`, `clarify`, `memory`, `send_message`, `cronjob_manage`, `desktop_project` |
| orchestrator 예외 | 깊이가 남은 자식에게 `delegation` 을 다시 넣는다. 조건은 아래 "자식은 `max_spawn_depth` 안에서만 다시 위임한다" 에 있다 |
| `disabled_toolsets` | 부모 목록을 물려준다. orchestrator 는 여기서 `delegation` 만 뺀다 |
| MCP | 목록을 좁힌 자식도 `delegation.inherit_mcp_toolsets` 가 참이면 부모 MCP toolset 을 유지한다. 기본값은 참이다 |
| 위험한 명령 | `delegation.subagent_auto_approve` 가 거짓(기본값)이면 자식 스레드에 자동 거절 콜백을 건다 |

부모의 `approvals.mode: off` 가 자식에게 그대로 적용되는지와 자식 스킬 색인 구성은 확인하지 못했다.

#### 자식은 `max_spawn_depth` 안에서만 다시 위임한다

**기본값 1 에서는 자식이 다시 위임하지 못한다.** 부모가 깊이 0, 첫 자식이 깊이 1 이고, 깊이가 `delegation.max_spawn_depth` 보다 작은 자식만 `delegation` toolset 을 받는다.
값을 2 로 올리면 손자까지 만들 수 있고 상한은 없다. `delegation.orchestrator_enabled` 를 끄면 값과 상관없이 자식은 위임하지 못한다.
모델이 준 `role` 은 읽지 않는다. 근거는 [`agent/subagents/toolsets.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/toolsets.py#L134) 의 `child_role` 이다.
v0.21.0 실측 기록에는 값이 1 인데도 손자가 떴다고 남아 있으나, 그 버전의 소스도 같은 규칙이라 까닭은 확인하지 못했다.

사건의 `depth` 는 이 깊이보다 1 작다. 첫 자식이 `depth: 0` 이고 `parent_id` 가 자식과 손자를 연결한다.

#### 자식 토큰을 SSE 로 받을 수 있다

부모 Runs API 의 `usage` 에는 자식의 토큰이 더해지지 않는다. 자식의 사용량은 사건으로 따로 나온다.
칸 이름은 [`gateway/platforms/api_server_runs.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/gateway/platforms/api_server_runs.py#L162) 의 `_SUBAGENT_EVENT_KEYS` 가 정하고, 값이 없는 칸은 빠진다.

| 사건 | 함께 오는 칸 |
| --- | --- |
| `subagent.start` | `subagent_id`, `child_session_id`, `delegation_id`, `parent_id`, `depth`, `model`, `goal`, `task_index`, `task_count` |
| `subagent.complete` | 위의 것 전부와 `status`, `summary`, `duration_seconds`, `input_tokens`, `output_tokens`, `reasoning_tokens`, `api_calls`, `cost_usd`, `files_read`, `files_written`, `output_tail` |

v0.21.0 에서 실측한 `subagent.complete` 하나다.

```json
{"status": "completed", "duration_seconds": 0.93,
 "input_tokens": 10337, "output_tokens": 68,
 "reasoning_tokens": 0, "api_calls": 1, "cost_usd": 0.0,
 "child_session_id": "20260918_104444_6c460e"}
```

**`cost_usd` 를 비용 근거로 쓰지 않는다.** 가격표가 없는 provider 에서는 0 으로 온다.
위 실행도 토큰은 맞게 왔지만 `cost_usd` 가 0 이었다. 토큰을 저장하고 비용은 우리가 환산한다.

`child_session_id` 로 `GET /api/sessions/{id}` 를 부르면 cache 토큰까지 나온다.
응답은 `object=hermes.session` 과 중첩된 `session` 객체이고, 아래는 그 안의 필드다.
`session.parent_session_id` 가 부모 session 을 가리킨다.
Runs API 가 처음 만든 session 은 첫 실행의 `run_id` 를 쓸 수 있지만,
이어지는 실행의 번호와 부모 session 번호를 같은 것으로 취급하면 안 된다.

```json
{"id": "20260918_103840_ac00e1", "source": "subagent",
 "input_tokens": 9193, "output_tokens": 79, "cache_read_tokens": 960,
 "reasoning_tokens": 75, "estimated_cost_usd": 0.0054140625,
 "parent_session_id": "run_e4f5549bd5b04545985670d3457d830c"}
```

#### 최상위 위임의 완료 사건은 부모 스트림으로 받지 못할 수 있다

모델이 부른 최상위 `delegate_task` 는 background 로 요청된다. `background` 인자를 주어도 무시하고 스키마에도 없다. 깊이 1 이상의 자식이 부르면 동기로 기다린다([`tools/delegate_task_tool.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/delegate_task_tool.py#L254) 의 `_model_background_value`).
**background 로 떨어져 나가면 부모 실행이 자식보다 먼저 끝난다.**
그 시점에 SSE 가 닫혀 `subagent.start` 는 받지만 `subagent.complete` 와 자식 토큰은 받지 못한다.

다음 경우에는 같은 호출 안에서 동기로 돈다.

- 그 run 이 session 이력으로 결과를 받을 수 없다(아래 "API 위임 결과는 delivery 기록으로 남는다")
- 동시 자식 수(`delegation.max_concurrent_children`, 기본 10)나 profile 의 결과 보관 한도가 찼다
- `delegation.gateway_mode` 가 `inline` 이다. 기본값 `auto` 는 API server 를 background 로 둔다

실행의 자식 목록을 돌려주는 Runs 경로는 없다.
완료 사건을 받지 못한 자식의 결과와 토큰은 모르는 값으로 남기고, 아래 "자식 session 으로 결과와 토큰을 보완한다" 를 따른다.
부모가 끝났다는 이유로 자식이 중지됐다고 판정하거나 토큰을 0 으로 채우지 않는다.

#### API 위임 결과는 delivery 기록으로 남는다

**API 비동기 위임 완료는 부모의 새 모델 turn 이나 새 run 을 자동으로 만들지 않는다.**
`APIServerAdapter.supports_async_delivery` 는 거짓이다.
완료 결과는 `gateway/run_notifications.py` 의 `_self_post_api_server` 에서 [`gateway/wake.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/gateway/wake.py#L200) 의 `persist_delegation_delivery` 로 가며, 부모 session 에 `role=user`, `display_kind=async_delegation_complete` 인 메시지를 한 번 기록한다.
실제 사용자의 새 질문과 구분해야 하는 delivery 기록이다. 다음 클라이언트 turn 이 server history 를 읽을 때 문맥으로 들어간다.

**이름을 붙인 profile 에서는 이 결과 줄이 남지 않았다.** 2026-11-17 운영에서 이름을 붙인 profile 의 부모 session 에 이 줄이 없었고, 격리한 리허설에서도 v0.21.6 과 v0.23.2 모두 `default` profile 만 남겼다.
v1.0.8 소스는 부모 session 을 가진 profile 을 찾아 그 저장소에 적으려 한다(`_served_api_server_event_scope`). v0.23.2 에도 같은 이름의 처리가 있었으므로 소스만으로 고쳐졌다고 보지 않는다.
그래서 Control Plane 은 이 줄이 다음 turn 의 문맥에 들어간다고 기대지 않는다. 내장 위임의 결과는 `subagent_stop` 끝 소식으로 받은 글을 자동 turn 에 넣어 전한다([ADR-20261117 / native-delegation-wake](../../../docs/adr/ADR-20261117-native-delegation-wake.md)).

자식이 떨어져 나갈 수 있는지는 [`agent/subagents/batch.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/batch.py#L316) 의 `_resolve_async_wake_sid` 가 정한다.
Runs 가 server history 를 다시 읽는 session 이면 `session_history_delivery` 를 넘겨 background 를 허용한다.
caller 가 `conversation_history` 를 직접 주거나 `previous_response_id` 를 쓰는 요청, 한 번 묻고 끝나는 실행은 동기로 돈다.

#### 하위 에이전트의 끝 hook 은 결과 줄보다 먼저 온다

Control Plane 이 내장 위임의 결과로 자동 turn 을 여는 근거다([ADR-20261117 / native-delegation-wake](../../../docs/adr/ADR-20261117-native-delegation-wake.md)). 순서는 소스로만 확인했다.

| 확인한 것 | 근거 |
| --- | --- |
| `subagent_stop` 은 자식의 실행마다 한 번 `parent_session_id`, `parent_turn_id`, `child_session_id`, `child_role`, `child_summary`, `child_status`, `tool_call_history`, `duration_ms` 로 불린다. 맡긴 일의 글(`child_goal`)과 호출 번호는 없다. 맡긴 일의 글은 `subagent_start` 의 `child_goal` 에 있다 | [`agent/subagents/results.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/results.py#L382) 의 `_fire_subagent_stop_hooks` |
| 한 완료 단위의 자식이 모두 끝난 뒤 그 단위의 hook 이 잇달아 불린다. 단위는 기본으로 `delegate_task` 호출 하나다. `delegation.independent_completions` 를 켜면 `group` 마다 한 단위이고 `group` 이 없는 일은 저마다 한 단위다 | [`agent/subagents/batch.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/batch.py#L451) 의 `_units_of`, `_execute_and_aggregate` |
| hook 은 부모 session 에 결과 줄(`async_delegation_complete`)을 남기기 전에 불린다. 결과 줄은 단위의 runner 가 돌아온 뒤 남는다. 압축으로 session 이 바뀌었으면 이어진 session 에 남긴다 | 같은 파일과 [`gateway/wake.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/gateway/wake.py#L200) 의 `persist_delegation_delivery` |
| `child_status` 는 `completed`, `failed`, `error`, `timeout`, `interrupted` 가운데 하나다. `completed` 만 쓸 만한 답이 있다는 뜻이다. `interrupted` 는 멈추기 전까지 쓴 글을 `child_summary` 로 줄 수 있다 | [`agent/subagents/child_run.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/child_run.py#L753) 의 `_build_result_entry`, `_fabricated_entry` |
| `child_summary` 의 비밀값은 설정과 상관없이 가려서 넘긴다 | [`agent/subagents/redaction.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/redaction.py#L105) 의 `redact_child_value` |
| `subagent_stop` 은 제한 시간 worker 로 옮기지 않고 부모의 마무리 잠금 안에서 부르는 스레드가 돈다. 그래서 fos-ctx 가 보내는 동안 결과 줄이 남지 않는다 | [`hermes_cli/plugins_dispatch.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/hermes_cli/plugins_dispatch.py#L64) 의 `_HOOK_CALLER_THREAD_HOOKS`, `agent/subagents/results.py` 의 `_finalize_child_results` |
| 모델이 `delegate_task(action='continue')` 로 끝난 자식을 이어 돌리면 같은 `child_session_id` 로 두 hook 이 다시 불린다 | [`agent/subagents/spawn.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/spawn.py#L204) 의 `_build_child_agent`(`session_id`) |

**Hermes 를 올릴 때 이 표를 다시 확인한다.** hook 이름이나 인자가 바뀌면 내장 위임의 결과로 답이 열리지 않고, 자식은 1시간 뒤 알림 줄로 끝난다.
hook 이름, 인자, 부르는 스레드는 `hermes/tests/contract/test_hermes_contract.py` 의 `test_subagent_hooks` 가 소스로 본다(선언은 `hermes_contract.py` 의 `SUBAGENT_HOOKS`).

#### 자식 session 행은 등록 hook 보다 먼저 만든다

`_build_children` 은 background dispatch 전에 부모 스레드에서 자식을 만들고, `_build_child_agent` 는 `_reserve_child_transcript` 를 부른 뒤에 `subagent_start` hook 을 부른다. 예약 함수는 `source=subagent` 와 부모 session 번호를 가진 행을 먼저 저장하며, 저장에 실패하면 자식을 닫고 예외를 내 hook 으로 번호를 알리지 않는다. worker 에서 도는 자식은 owner 가 행을 예약하는 `reserve_child_store` 를 쓴다. 저장소가 없거나 기록 보존이 꺼진 자식은 행을 예약하지 않는다.

따라서 기록을 보존하는 자식은 등록 소식이 도착한 뒤 첫 모델 호출이 아직 시작하지 않았어도 session 행을 읽을 수 있다. 판단 기록 정리는 등록된 자식의 session 이 없다고 답한 때도 종료 소식을 받았을 때와 같이 유예 시간을 둔다. 근거는 [`agent/subagents/spawn.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/spawn.py#L528) 의 `_build_children`, `_build_child_agent`, [`agent/subagents/child_run.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/child_run.py#L60) 의 `_reserve_child_transcript`, [`agent/runtime_session_child.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/runtime_session_child.py#L44) 의 `reserve_child_store` 다.

#### 자식 session 으로 결과와 토큰을 보완한다

부모 run 이 끝나면 SSE 가 닫힌다. 뒤늦은 자식의 완료 사건을 재생하거나 run 조회 응답에 덧붙이는 API 는 찾지 못했다.
소비자는 별도 session 조회로 완료 표시와 사용량을 보완해야 한다.

| 경로 | 얻는 것과 한계 |
| --- | --- |
| `GET /api/sessions/{id}` | 중첩 `session` 의 모델, 부모, 종료 이유, 입력, 출력, cache 토큰. `provider` 는 없다 |
| `GET /api/sessions/{id}/messages` | 자식 답 또는 부모에게 전달된 위임 결과. `display_kind` 는 나오지만 `display_metadata` 는 나오지 않는다 |
| `GET /api/sessions` | `include_children=true` 와 `source=subagent` 를 지원한다. 기본은 자식을 제외한다. 목록은 `object=list`, `data`, `limit`, `offset`, `has_more` 다 |
| 내부 위임 영구 기록 | [`agent/subagents/background.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/background.py#L692) 의 `get_durable_delegation` 에 상태와 결과가 있다. 공개 HTTP endpoint 는 아니다 |
| 자식 로그와 manifest | 답 일부와 종료 상태가 있으나 보관 기간과 글자 제한이 있어 영구 기록을 대신하지 못한다 |

메시지 목록은 `object=list`, 실제 continuation 의 `session_id`, `data`, `pagination` 이다.
기본은 최신 500개이고 한 번에 500개까지 준다. `order`(`oldest`, `latest`), `limit`, `offset`, `before_cursor` 를 받는다.
메시지 API 만으로 작업별 위임 식별자와 토큰을 모두 얻을 수 있다고 가정하면 안 된다.
자식 session 의 `agent_close` 만으로 작업 성공을 단정하지 않는다.

**완료 사건의 입력 토큰과 session 입력 토큰은 합산 기준이 다르다.**
사건의 `input_tokens` 는 자식의 `session_prompt_tokens` 이고([`agent/subagents/child_run.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/child_run.py#L1294) 의 `emit_complete`), session 은 cache 를 뺀 `input_tokens` 와 cache read 와 write 를 따로 누적한다([`agent/turn_usage.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/turn_usage.py#L30)).
사건의 입력 토큰과 맞추려면 session 의 입력, cache read, cache write 를 합산한다.
비용 계산에서는 cache 토큰에 일반 입력 단가를 일괄 적용하지 않는다.
부모 usage 에 자식 usage 가 포함되지 않으므로 부모와 각 자식의 기록을 중복 없이 더한다.
조회하지 못한 사용량은 모르는 값으로 남긴다.

v0.21 계열에서 확인했을 때 종료된 자식 session 은 다시 조회해도 토큰과 종료 시각이 같았다. 실행 중인 session 의 값 변화는 확인하지 않았다.

근거는 [`gateway/platforms/api_server.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/gateway/platforms/api_server.py#L2383) 의 `_session_response`, `_message_response`, `_handle_list_sessions` 와 [`gateway/platforms/api_server_store.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/gateway/platforms/api_server_store.py#L98) 의 `read_session_messages_response` 다.

#### 자식 session 의 provider 는 저장소에만 있다

| 확인한 것 | 근거 |
| --- | --- |
| API server 의 session 응답은 정해 둔 칸만 내보내고 그 목록에 provider 가 없다. 단건 조회와 목록이 같은 함수를 쓴다 | [`gateway/platforms/api_server.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/gateway/platforms/api_server.py#L2383) 의 `_session_response` 의 `safe_keys` |
| session 저장소의 `sessions` 표에 `billing_provider` 칸이 있다. profile 마다 저장소가 따로 있다 | [`persistence/sqlite/_schema_ddl.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/persistence/sqlite/_schema_ddl.py#L192) |
| session 을 만들 때 요청한 경로가 먼저 적힌다. 그 경로가 실패하고 fallback 이 성공하면, 처음으로 사용량이 잡힌 호출의 모델과 provider 로 그 줄을 고친다. 그 뒤에는 줄을 바꾸지 않는다 | [`persistence/sqlite/conversation/_store/usage.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/persistence/sqlite/conversation/_store/usage.py#L167) 의 `first_accounted_route` |
| 호출마다의 모델과 provider 는 `session_model_usage` 표에 짝으로 쌓인다. 본 대화의 호출은 `task` 가 빈 줄이고, 보조 호출은 `task` 에 이름이 있다 | 같은 파일의 `_record_model_usage` 와 [`persistence/sqlite/conversation/_store/sessions.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/persistence/sqlite/conversation/_store/sessions.py#L860) 의 `get_recent_session_model_route` |
| `subagent_stop` hook 은 provider 를 받지 않는다 | 위 "하위 에이전트의 끝 hook 은 결과 줄보다 먼저 온다" |

**`sessions` 한 줄은 모델과 provider 의 짝을 하나만 담는다.**
자식이 도는 중에 모델이나 provider 가 바뀌면 그 줄의 값은 처음 것이고, 바뀐 뒤의 호출은 `session_model_usage` 에만 남는다.
그래서 한 줄의 값으로 금액을 환산하려면 `session_model_usage` 에서 `task` 가 빈 줄의 짝이 하나뿐인지 함께 본다.

대시보드도 이 저장소를 읽는다. 대시보드는 gateway 와 다른 프로세스이고 profile 마다 저장소 파일을 따로 연다.
Hermes 의 읽기 전용 열기는 저장소가 비었으면 503 으로 답한다. 표나 칸이 빠졌고 그 저장소를 쓰는 gateway 가 없을 때만 빠진 것을 한 번 더한다([`hermes_cli/web_server_sessions.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/hermes_cli/web_server_sessions.py#L390) 의 `_open_session_db_at_path`).

Control Plane 은 이 값을 대시보드 plugin 의 읽기 경로로 받는다([ADR-067](../../../backend/docs/adr/ADR-067-native-하위-에이전트의-provider-는-대시보드-plugin-이-session-저장소에서-읽어-준다.md)).
plugin 은 Hermes 의 저장소 클래스를 쓰지 않고 SQLite 의 읽기 전용 방식으로 파일을 직접 연다.
**Hermes 버전을 올릴 때 위 표의 표 이름과 칸 이름을 다시 확인한다.**

#### 자식의 모델은 비워 두면 부모의 것을 물려받는다

`delegation.provider` 와 `delegation.model` 이 비어 있으면(기본값) 자식은 부모의 provider, 자격 증명, 모델을 그대로 쓴다.
`delegation.model` 만 적으면 provider 는 부모의 것을 쓰고 모델만 바꾼다. `delegation.provider` 를 적으면 그 provider 의 자격 증명을 새로 푼다.
provider, 주소, 모델을 따로 정하지 않은 자식만 부모의 fallback 목록을 물려받는다.
근거는 [`agent/subagents/config.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/config.py#L534) 의 `_resolve_delegation_credentials`, `_resolve_child_fallback_chain` 이다.

우리 profile 틀은 두 값을 적지 않으므로 자식은 그 실행이 고른 provider 와 모델로 돈다.

#### 제한 시간은 우리가 정하지만 상한은 있다

MCP 도구 호출의 제한 시간이다. 근거는 [`tools/mcp/models.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/models.py#L201) 의 `_resolve_tool_timeout` 이다.

| 항목 | 값 |
| --- | --- |
| 호출 하나의 제한 시간 | 기본 300초 |
| 서버마다 바꾸는 자리 | 그 서버 설정의 `timeout` |
| 전역으로 바꾸는 자리 | `timeouts.mcp.tool_call` |
| 연결 제한 시간 | 기본 60초 |

v0.21.0 실측에서 제한 시간을 넘긴 호출은 `MCP call failed: TimeoutError` 도구 결과로 돌아오고, 실행 자체는 정상 종료했다.

**실행을 기다리는 도구는 이 시간 안에 끝나야 한다.**
오래 걸리는 작업을 그 안에서 기다리면 제한 시간에 걸린다.
아래 "기다리는 도구는 실제로 끊긴다" 를 본다.

#### 하위 에이전트의 단계 제한

v1.0.8 에서 `delegation.max_iterations` 를 적지 않으면 자식의 모델 반복 단계에 상한이 없다([config.py](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/config.py) 의 `_get_max_iterations`). profile 틀은 이 값을 적지 않는다.
`delegation.child_timeout_seconds` 의 기본값도 0(없음)이라, 진행이 이어지는 자식은 Hermes 가 스스로 끊지 않는다. 진행이 없는 자식은 heartbeat 감시가 잡는다.

#### 재귀를 막는 자리가 Hermes 에 없다

v0.21.0 실측에서 도구 안에서 다시 Runs API 를 부르게 하면 깊이가 4까지 올라가도 Hermes 는 개입하지 않았다.

Hermes 는 그 도구가 자기를 다시 부른다는 것을 알지 못한다.
도구 호출은 그저 외부 HTTP 호출이다.
**멈추는 자리를 Control Plane 이 가져야 한다.** 실행 트리의 깊이를 우리가 세고 우리가 거절한다.

#### 기다리는 도구는 실제로 끊긴다

위 재귀 측정에서 아래 실행을 기다리던 루트 실행의 도구 호출이 제한 시간에 끊겼다.
**끊긴 뒤에도 그 아래 실행들은 계속 돌아 완료로 끝났다.**
도구 호출이 끊기는 것과 그 도구가 시작한 실행이 멈추는 것은 별개다.

겹쳐 도는 실행은 한 gateway 와 provider 에 몰린다.
`gateway.api_server.max_concurrent_runs` 의 기본값이 10 이고 넘으면 429 를 준다.

그래서 이 구조를 쓴다면 도구가 실행이 끝날 때까지 기다리게 만들지 않는다.
실행 번호를 바로 돌려주고 진행은 따로 묻는 형태여야 한다.
예외는 상한을 둔 기다림이다. 대화 turn 의 `agent_delegate` 와 `agent_delegate_steps` 는 제한 시간(300초)보다 짧은 상한(기본 2분)까지만 기다리고 넘으면 번호를 돌려준다([ADR-20261121 / delegate-wait](../../../backend/docs/adr/ADR-20261121-delegate-wait.md)).

계획 카드가 켜져 있을 때 `agent_delegate_steps` 의 `preview: true` 는 계획을 저장하고 바로 돌려준다. `with_user_message: true` 를 함께 주면 하위 작업을 실행할 때 그 계획을 최초로 만든 사용자 메시지 전체를 기존 TXT 첨부로 넘긴다. 계획을 고쳐도 최초 메시지를 쓰며 요청자 소유의 비공개 에이전트만 원문을 받는다. 고친 글의 원문을 넘겨야 하면 `work_id` 없이 새 계획을 만든다([사용자 결정 DECISION31](../../../docs/features/agent/plan-preview/spec.md#결정)). `agent_plan_start` 는 `work_id` 하나를 받고, 서버가 로그인 확인을 요청한 계획만 시작한다. 같은 계획을 두 번 시작해도 하위 작업은 한 번만 대기 줄에 들어간다.

#### 취소가 아래로 내려가지 않는다

`POST /v1/runs/{run_id}/stop` 은 동작한다.
`{"status": "stopping"}` 을 주고 잠시 뒤 조회하면 `cancelled` 다.

**그러나 그 실행의 도구가 시작한 실행은 멈추지 않는다.**
루트 실행을 취소한 뒤에도 그 도구가 만든 아래 실행이 완료로 끝나고
다시 그 아래를 시작하는 것을 v0.21.0 에서 실측했다.
취소를 아래로 전파하는 것도 Control Plane 의 몫이다.

모델이 부른 `delegate_task` 자식도 같다. [`hermes/plugins/fos-ctx/README.md`](../../plugins/fos-ctx/README.md#하위-에이전트는-부모-run-보다-오래-산다) 의 "하위 에이전트는 부모 run 보다 오래 산다" 대로 background 자식은 부모 run 에서 떨어져 나가 따로 돈다.
중지한 뒤 자식이 실제로 계속 도는지는 실행으로 확인하지 않았다. 아래는 소스로 확인한 것이다.

##### native 하위 에이전트를 멈추는 길

| 확인한 것 | 근거 |
| --- | --- |
| `POST /v1/runs/{run_id}/stop` 은 부모 agent 에 hard interrupt 를 걸고, 그 interrupt 는 부모에 붙은 자식에게만 내려간다. 동기로 도는 자식은 붙어 있어 함께 멈춘다 | [`agent/interrupt_control.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/interrupt_control.py#L280) 의 `interrupt`, [`agent/subagents/child_run.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/child_run.py#L160) 의 `_attach_child` |
| background 자식은 등록 직전에 부모에서 떼어지고 부모의 interrupt 를 따르지 않게 돈다. 그래서 부모 run 의 중지가 미치지 않는다 | [`agent/subagents/batch.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/batch.py#L502) 의 `_dispatch_background`, `_run_registered_unit` |
| API server 에 background 자식을 멈추는 HTTP 경로가 없다. run 경로는 `events`, `approval`, `clarify`, `steer`, `resolve-unknown`, `stop` 이다 | [`gateway/platforms/api_server_runs.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/gateway/platforms/api_server_runs.py#L323) 의 `_http_routes` |
| 모델은 `delegate_task(action='stop')` 으로 자기가 띄운 자식을 멈출 수 있다. 모델이 도는 turn 안에서만 부르므로 사용자의 중지에는 쓰지 못한다 | [`tools/delegate_task_tool.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/delegate_task_tool.py#L196) |
| `subagent_stop` hook 은 자식이 끝난 뒤 오는 알림이다. 반환값은 버려져 자식을 멈추는 수단이 아니다 | [`agent/subagents/results.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/results.py#L382) 의 `_fire_subagent_stop_hooks` |
| `pre_tool_call` hook 이 `{"action": "block"}` 과 `message` 를 돌려주면 도구 호출 한 번을 거절한다. 자식 실행을 끝내지는 않는다 | [`hermes_cli/plugins.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/hermes_cli/plugins.py#L1311) 의 `_get_pre_tool_call_directive_details` |
| background 자식을 멈추는 함수는 `agent.subagents.background.interrupt_for_session(parent_session_id=...)` 이다. 대화형 gateway 의 `/stop` 이 이것을 부르고, API server 의 중지는 부르지 않는다. 공개 plugin API 가 아니다 | [`agent/subagents/background.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/subagents/background.py#L1529) |
| turn 이 끝나면 `on_session_end` hook 이 `session_id`, `interrupted`, `turn_exit_reason` 을 받는다. 사용자의 중지로 멈춘 turn 은 `interrupted_by_user` 이고, 모델 호출 중에 멈추면 `interrupted_during_api_call` 이다. 시스템이 멈춘 turn 은 `interrupted_by_system(<주체>)` 나 `interrupted_during_api_call(<주체>)` 다 | [`agent/turn_finalizer.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/turn_finalizer.py#L983), [`agent/turn_iteration_prep.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/turn_iteration_prep.py#L395), [`agent/interrupt_control.py`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/interrupt_control.py#L118) |

**그래서 core 를 고치지 않고 사용자의 중지로 멈출 수 있는 길은 하나이고 조건이 붙는다.**
profile 플러그인이 `on_session_end` 에서 `interrupted` 이고 `turn_exit_reason` 이 위의 사용자 중지 값일 때 `interrupt_for_session(parent_session_id=session_id)` 를 부르는 것이다.
gateway 의 `/stop` 과 같은 함수이고, 부모 session 이 정확히 같은 자식만 멈춘다. Control Plane 이 대화마다 고유한 session 을 보내므로 다른 사용자의 자식을 멈추는 길은 없다.

이 길의 한계다.

- **부모 run 이 이미 끝났으면 멈추지 못한다.** 중지가 아무것도 하지 않고 hook 도 다시 오지 않는다. background 자식은 대개 이 경우다
- 공개 API 가 아닌 내부 함수에 기댄다. Hermes 버전을 올릴 때마다 함수 이름과 인자를 다시 확인해야 한다
- 압축으로 turn 중간에 session 이 바뀌면 값이 맞지 않아 자식을 놓친다. 다른 자식을 멈추지는 않는다
- 한 프로세스가 여러 profile 을 multiplex 하면 기록이 공유된다. 격리는 session 이 고유한 것에만 기댄다

**이 저장소는 이 길을 구현하지 않는다.** 플러그인은 이 저장소의 `hermes/plugins/fos-ctx/` 가 갖고, 이 길은 그 플러그인의 후속 작업 후보다.
그 전까지 Control Plane 이 막는 것은 아래 표와 같다. 멈춘 turn 의 자식이 사용자의 권한을 쓰는 길은 이미 막혀 있다([ADR-037](../../../backend/docs/adr/ADR-037-hermes-하위-에이전트-session-의-주인은-만들-때-등록한-줄로-정한다.md)).

그래서 Control Plane 은 지금 이만큼 막는다.

| 무엇 | 지금 |
| --- | --- |
| 자식의 Control Plane MCP 호출(`memory_read`, `artifact_write`, `agent_list`, `agent_delegate`, `agent_status`, `agent_stop`, `follow_up_propose`, `memory_remember`) | origin 실행이나 그 루트 실행이 `CANCELLED` 면 거절한다([ADR-037](../../../backend/docs/adr/ADR-037-hermes-하위-에이전트-session-의-주인은-만들-때-등록한-줄로-정한다.md)). 다른 거절과 같은 도구 결과다 |
| 자식의 Hermes 자체 도구(웹 검색, 터미널 등) | 막지 못한다 |
| 자식 run 자체 | 멈추지 못한다. 동기 위임 자식만 부모 run 의 중지와 함께 멈춘다. background 자식을 멈추는 길은 위 "native 하위 에이전트를 멈추는 길" 에 있고 구현하지 않았다 |

#### 취소한 실행의 조회 응답

v0.21.0 에서 실제 중지를 한 번 왕복시켜 확인했다.
중단과 끝 사건의 모양은 ["실행 이벤트가 실제로 오는 형태"](runs-api.md#실행-이벤트가-실제로-오는-형태) 에 있다.

| 무엇 | 실측 |
| --- | --- |
| `GET /v1/runs/{run_id}` 의 `status` | `cancelled` |
| 그 응답의 `output` | 비어 있다 |
| 그 응답의 `usage` | 비어 있다. 그래서 중지한 실행의 토큰 기록도 빈다 |
| 그 응답의 `session_id` | 그 turn 에 보낸 session 이다. 보통 turn 은 대화의 session 이고 `@` 맡김 turn 은 맡김마다 새로 정한 session 이다. 중지해도 바뀌지 않는다 |
| 사건 스트림 | 중지를 보낸 뒤 10초 안에 닫혔다 |

**멈춘 자리까지의 답은 조회 응답에서 얻을 수 없다.** 스트림으로 받은 조각을 모아 둔 것만이 그 답이다.
[ADR-021](../../../backend/docs/adr/ADR-021-중지한-답은-멈춘-자리까지-남긴다.md) 이 뒤받침으로 둔 경로가 실제로 쓰이는 경로다.
turn 이 시작되기 전에 멈추면 `output` 에 "Stopped before this turn started." 같은 안내 글이 올 수 있다. Control Plane 은 취소한 run 의 `output` 을 답으로 저장하지 않고 스트림 조각만 쓴다. 조각이 없으면 답 메시지를 남기지 않아 그 질문은 [다시 시도] 할 수 있다.

**새 대화의 session 은 Control Plane 이 첫 turn 전에 정한 `fos-<uuid>` 다.**
뒤의 turn 은 같은 값을 이어 쓰고, 첫 turn 을 중지해도 그 값이 그대로다. 예외는 둘이다. `@` 맡김 turn 은 새 `fos-<uuid>` 로 돌고 대화의 값을 바꾸지 않는다. 대화방은 날이 바뀐 첫 메시지에서 옛 session 을 요약한 뒤 두 값을 새 `fos-<uuid>` 로 바꾼다([에이전트 팀](../../../docs/features/agent/agent-team/flow.md) 의 "대화방")([ADR-031](../../../backend/docs/adr/ADR-031-mcp-호출의-부모-실행은-profile-플러그인이-서명한-루트-session-으로-찾는다.md)).
중지한 turn 뒤에도 session 이 같아서 다음 turn 은 중지 전의 맥락을 이어 받는다.

중지한 실행은 그 session 으로 실제로 돈 모델을 읽지 못했다. Control Plane 은 그때 요청에 보낸 모델을 적는다.
