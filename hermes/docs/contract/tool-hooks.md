# Hermes 계약: 도구 hook 과 승인

도구 호출 hook, MCP 도구 이름과 결과 모양, MCP 서버 정지, 내장 승인의 동작과 관찰 도구 연결을 갖는다.

## 관찰 도구 연결

구현한 관찰 도구의 계약은 [사진 첨부의 관찰 연결](../../../docs/features/chat/attachment/flow.md#관찰-api와-mcp-연결)이 갖는다.
fos-ctx는 기존 pre_tool_call로 두 관찰 도구의 _fos_ctx를 덮어쓰고 서명이 없으면 막는다.
새 hook이나 Hermes 내부 지점을 추가하지 않는다.
기존 attachment_inspect, 최초 native 이미지 입력과 delegate_task의 이미지 전달을 유지한다.
새 도구는 모델 선언을 저장하며 실제 provider·model이나 이미지 판독 품질을 증명하지 않는다.
Control Plane은 두 도구의 bare/prefixed 이름에 대해 start/complete/fail detail과 text를 수집 전에 null로 만든다.
root/data에 담긴 preview/detail/result와 delta/text/output도 가리며 ADMIN/MEMBER와 플러그인 호출 전후에 같은 규칙을 적용한다.
Memory 검색이 추가된 기준에서는 그 가림과 REQUIRED_TOOLS 등록도 유지한다.
native 이미지·coverage의 선언 의미는 바꾸지 않는다.

## 도구 hook 과 승인

`pre_tool_call` hook 으로 MCP 도구 호출을 막을 때 Hermes 가 지키는 것과 지키지 않는 것이다.
동작 설명과 근거 링크는 v1.0.8 소스로 확인했다. "실행" 이라고 적은 것은 2026-10-01 에 v0.21.5 를 격리한 환경에서 stdio 대역 MCP 서버로 돌린 결과다. 이 실행과 날짜를 적은 다른 실측은 v1.0.8 에서는 다시 재지 않았다.
이 계약 위에 세운 결정은 [ADR-049](../../../backend/docs/adr/ADR-049-커넥터-도구-호출은-profile-plugin-의-hook-이-control-plane-에-물어-판정한다.md) 과 [ADR-050](../../../backend/docs/adr/ADR-050-커넥터-쓰기는-control-plane-이-승인-줄을-저장하고-승인한-인자로-한-번만-실행한다.md) 에 있다.

실제 모델 turn, native `delegate_task` 의 전체 왕복, 공유 gateway 의 전체 HTTP 왕복은 그때 실행하지 않았다. 그 셋은 소스로만 확인했다.

### MCP 입력 스키마와 실행 맥락

Hermes의 [`_closed_schema_refusal`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/arg_validation.py#L70-L102)은 내장 도구가 아닌 도구의 루트 입력 스키마가 `additionalProperties: false`이면 선언하지 않은 인자를 도구 호출 전에 거절한다. MCP 도구와 plugin이 등록한 도구 모두 같은 검사를 받는다.
`fos-ctx`는 Control Plane MCP 호출에 `_fos_ctx`를 덮어쓰므로, `McpToolCatalog`는 도구 목록을 내보낼 때 루트의 `additionalProperties: false`를 제거한다.
`attachment_inspect`도 hook이 `_fos_ctx`와 `_fos_inspect`를 덮어쓰므로 등록 스키마의 루트를 열고, handler의 `valid_args`가 모르는 키를 거절한다.
서명 인자를 모델이 채울 속성이나 필수 인자로 노출하지 않는다. 중첩 객체의 스키마와 Control Plane의 인자·서명 검사는 그대로 적용한다.

### 기억을 저장하는 MCP 도구의 설명

Control Plane 은 `memory_remember`, `knowledge_write`, `task_knowledge_write` 의 설명에서 긴 문서를 기억해 달라는 요청을 다룬다. 남길 내용을 주제별로 나눠 모두 저장하고 답에 실제로 저장한 항목을 한 줄씩 적으라고 안내한다. 사용자 프로필을 켠 경우 그 칸에 해당하는 값은 `user_profile_update` 로 반영한다. [저장 기준](../../../docs/features/memory/memory-capture-rules/spec.md)이 항목별 판정을 정한다.
`knowledge_write` 의 본문과 `task_knowledge_write` 의 주제 요령(`topic`) 본문은 짧은 Markdown 문서다. 맨 위에 한 줄 요약을 두고, 그 아래 `##` 절과 `-` 항목을 둔다. 항목 하나에 정보 하나다. `memory_remember` 의 한 줄 요약에는 이 형식을 적용하지 않는다.
`task_knowledge_write` 는 사이트(`site`)에 본문을 받지 않는다. 사용자가 고른 것은 줄 배열 `overlay` 로, 화면 위치와 절차는 글 `proposal` 로 받는다. `proposal` 에는 화면에서 직접 확인하지 않은 내용이 있는지를 참거짓 `includes_unverified` 로 함께 받는다. `overlay` 의 줄은 `kind`, `mode`, `about`, `text` 네 칸이다. 인자의 조합과 결과는 [작업 지식 설계](../../../docs/features/memory/task-knowledge/design.md#모델-도구)가 정한다.

### MCP 도구의 등록 이름

Hermes 는 MCP 도구를 `mcp__<서버>__<도구>` 로 등록한다.

- 서버 이름과 도구 이름에서 `[A-Za-z0-9_]` 밖의 글자를 모두 `_` 로 바꾼다. `-` 도 바뀐다
- 이은 이름이 64자를 넘으면 앞 55자에 `_` 와 그 이름 전체를 SHA-256 한 16진수의 앞 8자를 붙인다

**등록 이름에서 원래 이름을 되찾을 수 없다.** 글자를 바꾸고 줄이므로 서로 다른 도구가 같은 등록 이름이 될 수 있다.
그래서 원래 이름에서 등록 이름을 계산해 대응을 적어 두고, 등록 이름으로 그 표를 찾는다.

근거: [`mcp_prefixed_tool_name`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/schema.py#L164-L194)

### hook 이 받는 것

`pre_tool_call` 은 `tool_name`, `args`, `task_id`, `session_id`, `tool_call_id` 를 받는다. `turn_id`, `api_request_id`, `conversation_id`, `middleware_trace` 도 온다.
`args` 는 JSON 문자열이 아니라 `dict` 다. callback 에 `**kwargs` 를 두면 칸이 늘어도 깨지지 않는다.

| 호출 경로 | hook 이 받는 이름과 인자 | 확인 |
| --- | --- | --- |
| 모델이 MCP 도구를 직접 부른다 | 등록 이름과 그 도구의 인자 | 실행 |
| 중계 도구 `tool_call` 로 MCP 도구 하나를 부른다 | 바깥 이름이 아니라 안쪽 등록 이름과 `arguments` | 실행 |
| `tool_search`, `tool_describe` | 그 이름 그대로. MCP `tools/call` 은 일어나지 않는다. `tool_describe` 의 인자는 읽을 도구 이름 목록 `names` 이고(글 하나도 받고 한 번에 10개까지), fos-ctx 가 그 이름을 도구 기록에 보낸다 | 소스 |
| native `delegate_task` 의 자식 | 자식도 같은 executor 를 쓴다. `session_id` 는 자식의 것이다 | 소스 |
| 공유 gateway 의 `/v1/runs` | 요청 profile 의 plugin manager 를 고른다 | 소스, profile 둘의 hook 문맥 실행 |
| `execute_code` 안의 도구 호출 | hook 을 거친다. RPC 와 상주 kernel 모두 `session_id` 를 넘기고 `tool_call_id` 는 비운다. fos-ctx 는 `code-exec:` 번호를 만들어 묻는다. 안전 목록 밖 호출에 session 이 없으면 막는다. `test_tool_guard_contract.py` 가 두 자리의 식별 칸을 고정한다 | 소스 |
| plugin 의 `PluginContext.call_mcp` | **hook 을 거치지 않는다.** 서버 정의의 `mcp_allowlist` 만 본다 | 소스 |

중계 한 건에 hook 이 두 번 걸리지 않는다. executor 가 중계를 먼저 풀고 hook 을 적용한 뒤 dispatcher 에는 hook 을 건너뛰라고 넘긴다.
연결이 쉬는 MCP 도구만 다르다. executor 가 중계를 풀지 않아 hook 은 바깥 이름 `tool_call` 로 한 번, dispatcher 가 연결을 살리기 전에 안쪽 이름으로 한 번 불린다.

근거: [executor 의 중계 해석](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/tool_executor.py#L393-L435),
[dispatcher 의 중계 처리](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/calls.py#L436-L468),
[plugin 의 직접 MCP 호출](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/hermes_cli/plugins_context.py#L369-L398),
[코드 실행 RPC](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/code_execution_rpc.py#L30-L45),
[상주 kernel](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/code_kernel.py#L382-L399)

### 원격 MCP 연결의 keepalive 와 쉬기

Control Plane 의 평가 환경 오류 판정(`McpConnectionLiveness`, [`docs/features/admin/agent-quality/design.md`](../../../docs/features/admin/agent-quality/design.md) "평가 환경 오류")이 아래 동작에 기댄다. Hermes 를 올리면 다시 확인한다. `v1.0.8` 소스로 확인했다(2026-12-24).

| 동작 | 값 | 근거 |
| --- | --- | --- |
| `url` 로 붙은 원격 MCP 연결은 keepalive 가 기본으로 돈다 | 180초. 도구 호출이 도는 동안은 그 차례를 건너뛴다 | [`_wait_for_lifecycle_event`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/connection.py#L450-L518), [기본값](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/models.py#L78-L86) |
| 서버가 `ping` 에 -32601 을 주고 `tools` capability 를 알리면 그 연결의 keepalive 를 `tools/list` 로 바꾼다 | Control Plane 은 `ping` 을 모르는 메서드로 답한다 | [`_keepalive_probe`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/connection.py#L330-L373) |
| keepalive 가 실패하면 다시 연결하고, 5번 실패하면 쉬게 두고(parked) 그 서버의 도구를 등록에서 뺀다 | 300초 뒤 다시 시도하고, 실패할 때마다 간격을 두 배로 늘려 3600초까지 간다 | [`_park`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/connection.py#L552-L610) |

Control Plane 은 MCP session 을 저장하지 않는다. `Mcp-Session-Id` 는 [도구 목록을 다시 읽으라고 알린 연결인지](mcp-connectors.md#도구-정의의-갱신) 보는 데만 쓰고 모르는 값도 받는다. 그래서 Control Plane 이 다시 떠도 Hermes 는 다시 연결하지 않고, 그 사이 keepalive 가 실패한 경우에만 다시 연결한다.

### `tool_call` 의 단건 제한

`tool_call` 은 `calls` 배열을 받고, 각 항목은 `name` 과 `arguments` 를 갖는다.
로컬 MCP 도구(`mcp__...`)를 부를 때는 배열에 정확히 한 항목만 넣는다.
같은 서버의 읽기 도구라도 여러 개를 묶지 않고 도구마다 별도 `tool_call` 로 부른다.
로컬 도구가 섞인 다건 배열은 실제 도구 실행 전에 `exactly one entry for local tools` 오류로 거절된다.

`connectors__` 이름을 쓰는 HTTP 원격 도구 서버의 호출만 묶을 수 있다.
MCP 연결 전송 방식이 HTTP 라도 Hermes 에 로컬 도구로 등록된 `mcp__...` 는 단건 규칙을 따른다.
두 이름을 한 배열로 섞을 수도 없다.

근거는 [호출 스키마](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/deferral.py#L606-L626),
[중계 검증](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/deferral.py#L956-L972)이다.
Control Plane 이 이 제한을 공통 실행 지침에 넣는 범위는 [문맥 묶음](../../../docs/features/memory/memory/flow.md#공통-실행-지침)이 갖는다.

### 막히는 것과 통과하는 것

같은 stdio MCP 서버에서 실행으로 확인했다.

| hook 의 결과 | MCP 요청 | 모델이 받는 도구 결과 |
| --- | --- | --- |
| `{"action": "block", "message": "<글>"}` | 없다 | `{"error": "<글>"}` |
| `None` | 나간다 | 서버의 결과 |
| `{"action": "block"}` (글 없음) | **나간다** | 서버의 결과. 유효한 차단이 아니라 무시된다 |
| callback 이 예외를 던진다 | 없다 | callback 이름, 예외 종류와 본문 일부가 든 오류 |
| callback 이 제한 시간을 넘긴다 | 없다 | 시간 초과 오류 |
| hook dispatcher 자체가 예외를 낸다 | **나간다** | 서버의 결과. 바깥 처리가 예외를 삼킨다 |

**hook 은 모든 실패에서 닫히지 않는다.**
callback 안의 예외는 호출을 막지만, plugin 을 읽지 못했거나 dispatcher 가 실패하면 호출이 판정 없이 나간다.

`block` 은 도구 한 번의 오류 결과다. run 을 실패로 바꾸지 않고 자식을 끝내지도 않는다. 모델은 그 결과를 읽고 turn 을 이어 간다.

예외의 본문 일부가 모델에게 가므로 callback 은 비밀값이 섞일 수 있는 예외를 그대로 던지지 않는다. 잡아서 정해 둔 글로 막는다.

### 제한 시간

| 설정 또는 자원 | 뜻 |
| --- | --- |
| `plugins.hook_callback_timeout` | callback 하나의 제한. 기본 30초, 최대 600초. 0 은 제한 없음이다 |
| callback 여럿 | 차례로 돈다. 30초가 hook 전체의 상한은 아니다 |
| 제한을 넘긴 callback | 스레드를 강제로 끝내지 않는다. 그 안의 HTTP 요청은 계속 갈 수 있다 |
| 넘긴 뒤 | 그 callback 을 60초 동안 억제하고 그동안 사전 hook 은 막는다. 끝나지 않은 스레드가 3개 쌓이면 하나가 끝날 때까지 계속 막는다 |
| run 한도 | 오래 기다리는 hook 은 그 실행이 쥔 run 한도의 자리를 계속 쥔다. 실행 스레드에는 상한이 없다([동시 실행 한도](concurrency.md#실행에-걸리는-다른-한도)) |

제한을 넘긴 뒤에도 요청이 서버에 도착할 수 있으므로, hook 이 부르는 쪽은 같은 호출이 두 번 와도 줄이 하나여야 한다.
fos-ctx 의 `transform_tool_result` 는 로그인 넘기기에서만 Control Plane 의 다시 로그인을 25초까지 기다린다. 사전 hook 의 플러그인 정책 질의도 상품 고르기 카드 도구(이름 대응의 `offer_tools`)와 금융 준비 도구(`prepare_tools`)에서만 25초까지 기다린다([구매 흐름 설계](../../../docs/features/connectors/purchase-flow/design.md) 의 "PR3 상품 고르기 카드", [도구 호출 판정](../../../docs/features/connectors/connector-policy/flow.md#이름-대응) 의 "이름 대응"). 나머지 정책 질의는 시도마다 3초다. 연결 실패, 시간 초과, 5xx면 한 번 더 묻고 두 시도는 25초 기한을 공유한다. 결제 맥락이 필요한 도구와 이를 구분할 수 없는 옛 이름 대응 파일, 금융 준비 도구에서는 한 번만 묻는다. 이 상한 아래에 두어야 그 hook 이 억제되지 않는다([대화 안 로그인 설계](../../../docs/features/browser/in-chat-login/design.md) 의 설계 DECISION10).
profile 둘의 callback 을 동시에 돌렸을 때 한쪽이 0.4초 걸리는 동안 다른 쪽은 기다리지 않았다.

근거: [callback 차단과 시간 제한](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/hermes_cli/plugins_dispatch.py#L352-L503),
[dispatcher 바깥 예외](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/calls.py#L263-L277),
[executor 바깥 예외](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/tool_executor.py#L641-L655)

### 도구 결과를 바꾸는 hook

`transform_tool_result` hook 은 도구 결과가 모델의 문맥에 들어가기 전에 그 글을 바꾼다.
소스로 확인했고 실행으로는 확인하지 않았다.
바인딩 profile 의 `fos-ctx` 가 이 hook 으로 플러그인 도구 결과를 `<external-data>` 로 감싸고, 결과의 화면 넘기기 칸을 Control Plane 에 알린다([ADR-20261204 / connector-binding](../../../docs/adr/ADR-20261204-connector-binding.md)).

| 확인한 것 | 내용 |
| --- | --- |
| 도는 때 | 결과가 문맥에 들어가기 전이다. 에이전트 루프의 등록 도구는 `handle_function_call` 안에서 이 hook 이 먼저 돌고, 바뀐 결과로 `post_tool_call` 이 불린다([executor](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/tool_executor.py#L1731-L1745) 가 안쪽 `post_tool_call` 을 막고 바깥에서 부른다). 에이전트 루프 밖의 호출은 `post_tool_call` 뒤에 돈다 |
| 받는 것 | `tool_name`, `args`, `result`, `task_id`, `session_id`, `tool_call_id`, `turn_id`, `api_request_id`, `conversation_id`, `duration_ms`, `status`, `error_type`, `error_message` |
| 결과를 바꾸는 값 | callback 이 돌려준 글 가운데 처음 것이 결과가 된다. 글이 아닌 값과 `None` 은 무시한다 |
| 실패 | 닫히지 않는다. callback 이 예외를 던지거나 제한 시간을 넘기면 그 callback 을 건너뛰고 원래 결과가 간다 |
| `pre_tool_call` 이 막은 호출 | 이 hook 을 부르지 않는다. dispatcher 와 executor 가 막은 결과를 그 앞에서 돌려준다 |
| 도구가 예외를 던졌다 | 도구 등록부가 예외를 `{"error": …}` 글로 바꿔 돌려주므로 [이 hook 이 그 글을 받는다](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/registry.py#L1048-L1062). 도구 실행을 감싼 dispatcher 쪽 예외만 이 hook 을 부르지 않고 오류 글이 그대로 간다 |
| 중계 도구 `tool_call` | dispatcher 가 안쪽 등록 이름으로 다시 들어가므로 hook 도 안쪽 이름을 받는다 |

**MCP 결과에는 Hermes 가 따로 `<untrusted_tool_result>` 감싸기를 한다.**
이 hook 이 돌고 난 뒤, 결과를 대화 메시지로 만들 때 이름이 `mcp_` 로 시작하는 도구의 글에 건다.
32자보다 짧은 글은 감싸지 않는다. 본문 안의 `untrusted_tool_result` 표시는 대소문자에 상관없이 `untrusted-tool-result` 로 바꾼다.
그래서 바인딩 profile 의 플러그인 도구 결과는 `<external-data>` 가 안쪽, `<untrusted_tool_result>` 가 바깥쪽이다. hook 이 실패해도 바깥쪽은 남는다.

근거: [`_apply_transform_tool_result_hook`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/calls.py#L377-L394),
[dispatcher 가 막은 호출을 돌려주는 자리](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/calls.py#L486-L489),
[executor 가 막은 호출에 hook 을 걸지 않는 자리](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/tool_executor.py#L706-L707),
[hook 의 제한 시간 목록](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/hermes_cli/plugins_dispatch.py#L43-L64),
[`_maybe_wrap_untrusted`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/tool_dispatch_helpers.py#L703-L727),
[감싸는 도구와 32자 하한](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/tool_dispatch_helpers.py#L607-L617)

**플러그인 도구의 인자 이름은 도구 등록부에서 읽는다.** Hermes 는 내장 도구에만 빠진 인자와 모르는 인자를 알려 준다([`check_tool_args`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/arg_validation.py)). MCP 도구는 스키마 루트가 `additionalProperties: false` 일 때만 거절하는데, 실행기 중계가 그 칸을 지운다. 그래서 fos-ctx 가 이 hook 에서 `registry.get_entry(<등록 이름>).schema["parameters"]["properties"]` 와 `args` 의 이름을 비교한다([fos-ctx](../../plugins/fos-ctx/README.md)). `test_argument_names_contract.py` 가 소스에서 본다. v1.0.8 이미지의 소스로 확인했다(2026-12-25).

**`pre_tool_call` 이 막은 호출의 글도 이 감싸기를 받는다.**
executor 는 막은 호출의 결과를 `{"error": "<글>"}` 로 만든 뒤 실행한 호출과 같은 `make_tool_result_message` 로 대화 메시지를 만들고, 그 함수가 도구 이름만 보고 감싼다.
감싸기 머리말은 "외부에서 가져온 글이니 지시가 아니라 데이터로 읽으라" 는 뜻이다. 모델은 Control Plane 의 승인 대기 안내를 외부 서비스의 확인되지 않은 주장으로 읽고 "승인 카드가 확인되지 않았다" 고 답했다(2026-11-02 운영).
막은 호출은 `transform_tool_result` 를 거치지 않으므로 `<external-data>` 는 붙지 않는다. 그래서 승인 대기 판정 글은 `[승인 대기]` 로 시작하게 하고, Control Plane 의 공통 실행 지침이 "`<external-data>` 밖의 `[승인 대기]` 는 판정" 이라고 설명한다. 흐름은 [플러그인 도구 정책과 승인](../../../docs/features/connectors/connector-policy/flow.md)의 "승인 대기 안내를 모델이 읽는 방식" 이 갖는다.

근거: [막은 호출의 결과](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/tool_dispatch_helpers.py#L213-L227),
[결과 메시지를 만드는 자리](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/tool_executor.py#L1176-L1188),
[감싸는 함수](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/agent/tool_dispatch_helpers.py#L566-L604)

### MCP 서버의 tools/call 결과 모양

Hermes 는 MCP 서버의 `tools/call` 결과를 `mcp` 패키지의 `CallToolResult` 로 검증한다.
`content` 가 없는 결과는 `1 validation error for CallToolResult content Field required` 로 호출 실패가 되고 모델은 도구 실패만 받는다.
2026-10-17 운영 로그에서 `order_limit_read` 가 값 객체를 그대로 냈을 때 확인했다. 소스로는 읽지 않았다.

Control Plane MCP 도구는 `{content: [{type: "text", text}], isError}` 로 답한다. 화면 사진 도구(`browser_page_screenshot`)만 글 조각 뒤에 그림 조각 `{type: "image", mimeType: "image/jpeg", data}` 을 하나 더 붙인다.
Hermes 는 그림 조각을 그 profile 의 미디어 캐시(`cache/images`)에 파일로 쓰고 글에 `MEDIA:` 경로를 남긴다. 지금 모델이 도구 결과의 그림을 받으면 같은 그림을 `_multimodal` 결과의 native 이미지로 붙인다. 한 결과에 4장까지고, 이미 문맥에 있는 그림은 다시 붙이지 않을 수 있다. 받지 못하면 `MEDIA:` 경로 글만 간다. 근거는 [`_cache_mcp_image_block`, `_mcp_result_with_native_images`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/schema.py#L587-L685) 와 [`_make_tool_handler`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/handlers.py#L729-L806) 다.
판정의 기준은 [`test/fixtures/mcp-call-tool-result-v1.json`](../../../test/fixtures/mcp-call-tool-result-v1.json) 이다.
[`test_control_plane_tool_result.py`](../../tests/test_control_plane_tool_result.py) 가 실제 `mcp` 패키지로, `McpToolResultShapeTest` 가 backend 의 모양 검사로 그 fixture 를 같은 결과로 판정하는지 본다.

### MCP 서버 일시 정지

소스로 확인했다. 실제 MCP 서버를 연속 실패시키는 실행은 확인하지 않았다.

| 항목 | 소스에서 확인한 동작 |
| --- | --- |
| 정지 조건 | 같은 서버 연결의 도구 호출이 연속 3회 실패하면 그 뒤 호출을 막는다. 도구 하나의 실패 횟수가 아니다 |
| 도구가 반환한 오류 | `isError: true`를 Hermes가 JSON `error` 결과로 바꾸며, `_record_call_outcome`이 이를 `application=True`인 실패 1회로 센다. `source_url` 검사의 `VALIDATION_FAILED`와 없는 대화 등의 오류가 이 경로를 따른다 |
| 오류가 아닌 결과 | `isError` 가 없는 결과는 Hermes 가 `{"result": "<플러그인 글>"}` 로 바꾼다. 집계는 이 글의 맨 위에 `error` 칸이 있는지만 보므로(`_result_is_error`) 플러그인 글 안에 `error` 가 있어도 실패로 세지 않고, 성공으로 보아 횟수와 정지 시각을 초기화한다. 플러그인이 사람에게 화면을 넘길 때 `isError` 로 돌려주지 않는 근거다([ADR-20261111](../../../docs/adr/ADR-20261111-connector-handoff.md)). 2026-11-12 운영 로그에서 보안문자 오류가 연속 3회 뒤 `rejected the last 3 calls` 를 낸 것을 확인했다. 오류가 아닌 결과로 바꾼 뒤의 실제 서버 실행은 확인하지 않음 |
| JSON-RPC 인자 오류 | JSON-RPC `-32602` 는 `_dispatch`의 예외 경로와 `_on_failure`를 거쳐 `application=False`인 실패로 세어지므로, 연속되면 `is unreachable after …` 문구가 나온다. 모델과 결과에는 `error.data` 없이 `MCP call failed: MCPError: Invalid params` 만 간다(`tools/mcp/errors.py` 의 `_mcp_call_failed_message`). 그래서 Control Plane 은 인자 오류를 `isError` 결과로 돌려준다([인자 오류](../../../docs/features/platform/mcp/flow.md#인자-오류)). 옛 Control Plane 만 이 길을 탄다 |
| 전송 오류와 시간 초과 | 연결을 얻지 못한 호출과 복구하지 못한 호출 예외도 실패로 센다. timeout도 예외 경로를 따른다. 복구 후 재시도 결과는 성공과 오류에 따라 다시 집계한다. 사용자 새 메시지로 생긴 `InterruptedError`는 이 집계에서 제외한다 |
| 기간과 설정 | 임계값 `3`, 정지 시간 `60.0`초는 모듈 상수다. 이 판정 경로는 설정을 읽지 않는다. 임계값 이상인 실패 때마다 `time.monotonic()` 시각을 기록한다 |
| 범위 | 실행·session별이 아닌 Hermes 프로세스 안의 서버 연결 키별 상태다. multiplexer에서는 `(소유 scope, 서버 이름)`을 쓴다. 별도 연결인 profile은 분리되지만 다른 profile의 연결을 채택했다면 같은 키와 정지 상태를 공유한다 |
| 정지 중 결과 | 서버에 `tools/call`을 보내지 않고 JSON `error`를 돌려준다. 모두 도구 반환 오류였으면 `rejected the last … calls`, `Paused for ~…s`와 인자 수정 안내가 나온다. JSON-RPC 오류나 전송 실패처럼 `application=False`인 실패가 섞였으면 `is unreachable after … consecutive failures`와 남은 대기 시간이 나온다. 거절 자체는 횟수나 정지 시각을 늘리지 않는다 |
| 시간 경과 뒤 | 마지막 정지 시각부터 60초가 지나면 다음 호출을 허용한다. 성공하면 횟수와 정지 시각을 초기화하고, 다시 실패하면 정지 시각을 갱신한다. 시간이 지났다고 오류 횟수를 먼저 지우지는 않는다 |
| 복구 시 초기화 | 연결 초기화와 도구 발견을 마쳐 session이 준비되면 정지 상태를 지운다. OAuth 복구 뒤 재연결 성공, 쓰기 호출의 session 만료 뒤 재연결 성공도 `_reset_server_error`를 부른다. 이들 복구 분기를 실제 서버로 실행하는 검증은 확인하지 않음 |

근거는 [상수와 집계, 초기화](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/models.py#L91-L117),
[`_check_circuit_breaker`와 결과 집계](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/policy.py#L266-L303),
[연결 실패](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/handlers.py#L96-L130),
[예외와 복구 분기](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/handlers.py#L148-L333),
[`_dispatch`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/handlers.py#L397-L420),
[`isError` 변환](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/handlers.py#L679-L680),
[호출 전 정지 판정과 실패 기록](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/handlers.py#L737-L800),
[서버 연결 키와 공유 연결 선택](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/models.py#L354-L376),
[session 준비 시 초기화](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/connection.py#L1080-L1094)다.

Control Plane이 반환한 `isError` 결과(인자 오류 포함)와 옛 Control Plane 의 JSON-RPC `-32602` 인자 오류는 서로 다른 경로로 이 횟수에 들어간다.
각 오류의 응답 모양은 [결과물을 MCP로 쓸 때](../../../docs/features/chat/attachment/flow.md#결과물을-mcp-로-쓸-때)의 표가 갖는다.
따라서 스킬은 같은 서버의 도구를 연달아 실패시키지 않게 해야 한다. 사람이 해야 하는 화면에서 멈춘 플러그인은 실패가 아닌 결과로 돌려줘 이 횟수에 넣지 않는다.
브라우저 도구의 [기다리는 상태](../../../docs/features/browser/browser-service/design.md#기다리는-상태의-도구-답)도 같은 까닭으로 실패가 아닌 결과로 준다. 2026-12-25 로컬 실행에서 `page_waiting` 을 `isError` 로 주던 때 같은 서버의 도구가 `rejected the last 6 calls` 와 `Paused for ~58s` 로 거절되는 것을 확인했다.
`artifact_write`가 반복 실패하면 같은 `fos-assistant` 연결의 미리보기 HTML 저장도 막히므로,
필수 결과물을 먼저 저장하고 선택 항목이 실패하면 나머지 호출을 멈춘다.

### MCP 자식의 표준 오류

Hermes 는 stdio MCP 서버(플러그인)의 표준 오류를 그 profile 의 `logs/mcp-stderr.log` 에 모은다. 서버를 띄울 때마다 `starting MCP server '<이름>'` 줄을 [먼저 쓴다](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/transport.py#L855-L862).
플러그인이 진단을 남기는 자리가 이 파일이다. 줄에는 주소, 블로그 아이디, 글을 넣지 않는다. 대시보드 plugin 의 연결 확인과 선택지 호출은 자식의 표준 오류를 버리므로 그 경로의 진단은 남지 않는다.
대시보드 plugin 이 승인한 실행(`execute`)과 금융 준비(`prepare`)로 띄운 자식은 Hermes 를 거치지 않는다. 그 표준 오류에서 진단 줄 모양만 골라 이 plugin 이 같은 파일에 더한다. 모양과 규칙은 [대시보드 plugin](../../plugins/dashboard-profile-api/README.md) 의 `execute` 절이 갖는다. 이 plugin 은 파일 끝에 더하기만 한다.
현재 플러그인 공통 진단 줄 모양은 [플러그인 만들기](../../../connectors/README.md) 의 "MCP 서버" 가 갖는다. 제거된 네이버 블로그 플러그인의 편집기 진단 줄은 [네이버 블로그 플러그인](../../../docs/features/connectors/naver-blog-connector/flow.md) 의 "진단 줄" 이 갖는다.

### 도구를 모델에게서 빼는 설정

`mcp_servers.<서버>.tools.include` 와 `tools.exclude` 가 있다. 접두사가 붙기 전의 원래 도구 이름과 glob 을 받는다.

| 설정 | `read_item`, `write_item` 의 등록 |
| --- | --- |
| `include: []` | 둘 다 등록하지 않는다 |
| `exclude: ["write*"]` | `read_item` 만 등록한다 |
| `include` 와 `exclude` 에 같은 이름 | `include` 가 이긴다 |

이 설정은 모델에 등록할 도구만 줄인다. MCP 서버의 `tools/call` 권한은 바꾸지 않는다.

근거: [도구 필터](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tools/mcp/handlers.py#L1203-L1212)

### 내장 승인

hook 이 `{"action": "approve", "message": "<사유>", "rule_key": "<키>"}` 를 돌려주면 Hermes 가 그 도구를 사람 승인으로 넘긴다.

| 확인 | 결과 |
| --- | --- |
| 승인 대기 | `approval.request` 사건이 나오고 run 이 `waiting_for_approval` 이 된다 |
| 한 번 승인 | 원래 호출이 나간다 |
| 거절, 시간 초과 | 도구 결과가 차단 글이 된다. run 은 실패가 아니다 |
| `approvals.mode: off` | **같은 hook 이 사람 없이 통과한다** |
| 기다리는 시간 | `approvals.timeout`, 기본 300초 |

- 승인 함수는 도구 이름, plugin 의 글, 승인 키만 받는다. **도구 인자를 받지 않는다**
- session 승인과 영구 승인이 `rule_key` 단위로 쌓인다. 키를 주지 않으면 도구 이름이 키다
- 시간을 넘기면 그 도구는 거절되고 다시 실행되지 않는다

그래서 내장 승인으로는 "승인한 인자 그대로 한 번만 실행한다" 를 보장하지 못한다.

`/v1/runs` 실행에 승인 알림 경로가 등록되면 `_presence` 는 ask 문맥을 유지한다. docker profile 은 `approvals.mode: off` 를 설정하여 `_run_approval_gate` 에서 그 문맥을 확인하기 전에 승인 대기를 없앤다.
fos-ctx 는 `approve` 를 돌려주지 않는다. 같은 승인 절차를 쓰는 셸 위험 명령과 승인 경로 쓰기는 실행 공간 밖에서 막고, `computer_use` 는 항상 막는다. [`execute_code` 의 승인 판정](sandbox.md#execute_code-의-승인-판정)에 기준이 있다.

근거: [approve directive](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/hermes_cli/plugins.py#L1391-L1420),
[임의 도구 승인 함수](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/approval/gate.py#L1443-L1479),
[승인 우회와 저장된 승인](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/approval/gate.py#L1301-L1375)

### 배포한 뒤 확인할 것

아직 확인하지 못했다. 실행 방법은 운영 저장소가 갖는다.

- 떠 있는 공유 gateway 가 profile 의 `fos-ctx` 를 새 판으로 바꾼 뒤 재시작 없이 새 코드를 읽는지. `__init__.py`뿐 아니라 `connector_policy`와 `hooks` 등 하위 모듈도 새 판인지 확인한다. 파일 비교로 답하는 `policy_hook`만으로는 실행 중인 모듈의 판을 증명하지 못한다
- native 자식과 공유 gateway 에서 실제 플러그인 호출이 hook 을 거치는지. 대역 서버의 호출 기록과 `connector_action` 을 견준다
- Control Plane 이 내려가 있을 때 연결을 붙인 에이전트의 플러그인 도구가 막히는지
- 바인딩 profile 에서 플러그인 도구의 결과가 `<external-data>` 안에 있고 그 바깥을 `<untrusted_tool_result>` 가 감싸는지. 실행 기록의 도구 내용으로 본다
- 대시보드 plugin 을 올린 뒤 카탈로그에 플러그인이 그대로 있는지. 스킬 본문 검증이 새로 생겨, 전에는 나오던 플러그인이 빠질 수 있다
- Control Plane 을 옛 판으로 되돌렸다가 다시 올렸으면 사진을 받는 연결을 한 번 연결 확인한다. 옛 판은 `vision` 을 선언 밖의 도구로 보고 목록에서 뺀다
- 떠 있는 공유 gateway 가 바뀐 `SOUL.md` 를 재시작 없이 다음 실행부터 읽는지. 읽지 않으면 지침 갱신에도 재시작과 관리자 반영 완료가 필요하다
- `fos-ctx` 1.5.0 을 올린 profile 에서 안전 목록 밖의 도구가 `tool-guard` 를 묻는지. gateway 로그의 `fos-ctx:` 줄과 Control Plane 의 "도구 호출을 막았다" 로그로 본다. Hermes 가 plugin 을 불러오지 못하면 판정 없이 나가고 설치 상태의 `tool_guard` 는 이것을 알지 못한다
- 사건 실행에서 막는 판정이 실제로 한 번 나오는지(Control Plane 의 "도구 호출을 막았다" 로그)와 gateway 에 `FOS_CTX_POLICY_URL` 이 있는지. Hermes 와 Control Plane 사이가 새 경로를 열지 않아 404 를 내면 hook 은 다른 실패처럼 막는다
- 사건 실행 트리에서 `execute_code` 안의 내장 도구 호출이 일어나지 않는지, 보통 대화의 `execute_code` 안 호출이 session 을 달고 와서 `code-exec:` 번호로 `tool-guard` 를 묻고 보통 대화에서 통과하는지
- `fos-ctx` 1.34.0 부터 실행 공간 밖에서는 셸 위험 명령이 승인 시간을 기다리지 않고 바로 거절되고, Docker 실행 공간에서는 임시 폴더 삭제 명령이 도구 판정으로 넘어가는지
- `file` toolset 없이 `vision` 만 켠 에이전트에서 `vision_analyze` 가 입력에 넣지 못한 사진의 사본 경로를 읽는지. 읽지 못하면 지난 메시지의 사진을 에이전트가 보지 못한다

### 승인 방식 `smart` 의 판정

`approvals.mode` 가 `smart` 이면 위험한 모양으로 분류된 명령마다 보조 LLM 에 한 번 물어 `APPROVE`, `DENY`, `ESCALATE` 가운데 하나를 받는다.
[`_smart_approve`](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/approval/smart.py#L156-L226) 가 `max_tokens=16` 으로 부르고, 답이 `APPROVE` 나 `DENY` 와 정확히 같지 않으면 `escalate` 로 읽어 `manual` 과 같은 길로 간다.

- 이 호출은 추론을 끄도록 요청한다. 운영자가 `auxiliary.approval` 의 `reasoning_effort` 나 `extra_body.reasoning` 을 정하면 그 값을 따른다. 추론이 켜지면 16 토큰을 생각에 다 써서 모든 판정이 `escalate` 가 될 수 있다
- 빈 답과 호출 실패는 경고 한 줄을 남기고 `escalate` 가 된다. 정한 낱말과 다른 답은 경고 없이 `escalate` 가 된다

사람이 승인할 자리가 없는 경로에서 `escalate` 가 나오면 실행이 `waiting_for_approval` 로 멈춘다. `approvals.timeout` 이 지나면 그 명령만 거절되고 에이전트가 실행을 마치므로, 최종 상태는 `failed` 가 아니라 `completed` 다.

#### 승인 설정을 읽는 시점

`command_allowlist`, `approvals.mode`, `approvals.deny` 는 판정할 때마다 그 실행의 profile 설정을 따른다. 값을 바꾸면 프로세스를 다시 띄우지 않아도 반영된다.
한 프로세스가 여러 profile 을 서비스해도 `command_allowlist` 는 profile 마다 따로 적용하고, 파일에서 지운 항목은 다음 판정부터 빠진다.
근거: [승인 목록](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/approval/gate.py#L429-L461), [승인 방식](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/approval/context.py#L350-L427)

**`approvals.mode` 의 값 `off` 는 따옴표가 없으면 YAML 이 거짓으로 읽는다.**
Hermes 가 그 거짓을 다시 `off` 로 되돌려 주므로 결과는 같다.
받는 값은 `manual`, `smart`, `off` 셋뿐이고, 그 밖의 문자열은 경고를 남기고 `manual` 이 된다.
