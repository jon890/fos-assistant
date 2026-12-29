# MCP 와 토큰 흐름

화면의 질문이 Hermes 실행으로 넘어가고, 그 실행 안의 모델이 Control Plane MCP 도구를 부를 때 토큰으로 profile 을 증명하고 실행 줄에서 요청자를 찾아 그 사용자의 권한으로 도구를 돌릴 때까지의 흐름이다.

대조: 2026-12-08 (main ee6a2f9b9)

기능의 핵심과 처음 볼 곳은 [README](README.md) 가, 결정은 [ADR-032](../../../../backend/docs/adr/ADR-032-mcp-토큰은-profile-을-증명하고-실제-사용자는-부모-실행에서-정한다.md) 와 [ADR-037](../../../../backend/docs/adr/ADR-037-hermes-하위-에이전트-session-의-주인은-만들-때-등록한-줄로-정한다.md) 이 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  ask[화면이 짧은 수명 JWT 로 질문을 보낸다]:::web
  revoked{허용 목록에서 꺼진 사용자인가}:::cp
  stop[401 ACCESS_REVOKED 로 막고 웹이 세션을 끊는다]:::web
  record[실행 줄에 사용자와 루트 session 을 적는다]:::cp
  submit[API_SERVER_KEY 로 그 profile 에 실행을 보낸다]:::cp
  model[모델이 Control Plane 도구를 고른다]:::hermes
  child[하위 에이전트가 생기면 subagent_start 에서 주인 실행을 등록한다]:::hermes
  guard[안전 목록 밖 도구는 tool-guard 에 사건 살펴보기 트리인지 묻는다]:::hermes
  sign[fos-ctx 가 루트 session 을 찾아 profile 토큰으로 _fos_ctx 를 서명한다]:::hermes
  token{토큰으로 profile 을 정하고 서명을 확인한다}:::cp
  bad[HTTP 401 이거나 거절]:::cp
  origin{등록이나 루트 session 으로 도는 실행에서 origin 실행 하나를 찾는다}:::cp
  reject[같은 도구 결과 하나로 거절한다. 까닭은 서버 로그에만 남는다]:::cp
  check{먼저 살펴보기 트리에서 받는 도구인가}:::cp
  run[origin 실행의 사용자 권한으로 도구를 돌린다]:::cp
  answer[모델이 결과로 답을 마치고 화면에 보인다]:::web

  ask --> revoked
  revoked -- 꺼짐 --> stop
  revoked -- 켜짐 --> record --> submit --> model
  model -.-> child
  model --> guard --> sign --> token
  token -- 모르는 토큰, 서명 틀림 --> bad
  token -- 통과 --> origin
  origin -- 못 찾음, 둘 이상, 중지됨 --> reject
  origin -- 하나 --> check
  check -- 아니다 --> reject
  check -- 받는다 --> run --> answer

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델, Hermes 에 설치한 fos-ctx plugin 이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 화면에서 Control Plane 으로, Control Plane 에서 Hermes 로 | 화면, Control Plane | [두 방향의 인증](#두-방향의-인증), [사용자와 로그인 흐름의 사용자를 껐을 때](../users/flow.md#사용자를-껐을-때) |
| 실행 줄에 session 적기 | Control Plane | [실행 줄에 적는 session](#실행-줄에-적는-session) |
| 하위 에이전트 등록 | Hermes, Control Plane | [하위 에이전트 session 을 등록할 때](#하위-에이전트-session-을-등록할-때) |
| 도구 판정 묻기 | Hermes, Control Plane | [도구 판정에 답할 때](#도구-판정에-답할-때) |
| 토큰과 서명, 요청자 판정 | Control Plane | [MCP 호출의 요청자를 정할 때](#mcp-호출의-요청자를-정할-때), [요청자 판정이 갈리는 지점](#요청자-판정이-갈리는-지점) |
| 살펴보기 트리에서 받는 도구 | Control Plane | [Control Plane MCP](#control-plane-mcp) |
| 도구 실행 | Control Plane | [Control Plane MCP](#control-plane-mcp) 의 도구 표, [결과물 쓰기 도구](#결과물-쓰기-도구), [파일 공간에 넣는 도구](#파일-공간에-넣는-도구) |
| 토큰 발급과 폐기 | 관리자 화면, Control Plane | [토큰 관리 경로](#토큰-관리-경로) |

## 멈춤과 실패

- 토큰이 없거나 모르거나 폐기됐으면 HTTP 401 이다. 서명이 없거나 틀렸으면 거절한다.
- origin 실행을 찾지 못했거나, 둘 이상이거나, 그 트리가 중지됐으면 까닭과 관계없이 같은 도구 결과 하나로 거절한다. 다른 사용자가 지금 실행 중인지 밖에서 알아내지 못하게 하려는 것이다.
- 하위 에이전트 등록이 실패해도 Hermes 는 자식을 돌린다. 그 자식의 Control Plane 도구 호출만 거절된다.
- 도구 판정 경로의 예외는 막는 쪽(`block`)으로 답하고 404 를 내지 않는다.

## 관찰과 원고 도구 연결

list_media_observations와 record_media_observation은 같은 Control Plane MCP 서버에 등록되어 있다.
입력, 응답, 출처와 예산은 [사진 첨부 계약](../../chat/attachment/flow.md#관찰-api와-mcp-연결)이 갖는다.
fos-ctx REQUIRED_TOOLS에 두 도구를 추가해 서명을 만들지 못하면 막는다.
원고 content_draft_write와 content_draft_read는 record_media_observation 뒤에, 만든 그림을 원고에 넣는 content_draft_image와 content_draft_preview, content_draft_save는 그 뒤에 등록되어 있다.
write와 read의 저장, 재시도, 오류 계약은 [원고 저장 계약](../../chat/content-draft/flow.md#mcp와-배치)이, content_draft_image는 [만든 그림을 원고에 넣기](../../chat/content-draft/flow.md#만든-그림을-원고에-넣기)가, preview와 save는 [원고 MCP 도구와 화면 연결](../../chat/content-draft/flow.md#mcp-도구와-화면-연결)이 갖는다.
fos-ctx REQUIRED_TOOLS에도 원고 도구가 모두 들어가며 살펴보기에서는 모두 차단한다.
새 정의는 memory_remember 앞에 넣고 작업 기준의 기존 도구 전체와 상대 등록 순서를 보존한다.
memory_search가 합쳐진 기준에서는 그 정의, 서명, 살펴보기 허용과 이름, schema 기반 검사를 유지한다.
도구 개수나 마지막 도구를 과거 값으로 고정하지 않는다.
서명 규격과 native 자식 등록, Memory 도구의 인자, 권한, 본문 반환 규격은 바꾸지 않는다.
JSON 파싱 실패는 도구와 상관없이 -32700/id=null을, JSON 이지만 JSON-RPC 메시지가 아닌 본문은 -32600/id=null을 HTTP 200 으로 반환한다. 인증 필터의 401/403은 그보다 먼저다.
파싱 실패와 유효 JSON의 인자 오류를 구분하고 입력 원문, 예외 cause를 로그에 남기지 않는다. 인자 오류의 응답 모양은 아래 [인자 오류](#인자-오류)가 갖는다.

## 요구

- Control Plane 이 Hermes 에 여는 도구는 MCP 서버 하나(`fos-assistant`)에 모은다.
- 사용자가 걸린 도구는 서명한 `_fos_ctx` 로 찾은 **origin 실행**의 사용자 권한으로만 돈다. 토큰과 모델이 준 인자는 사용자를 정하지 못한다.
- 요청자를 정하지 못한 호출은 까닭과 관계없이 같은 도구 결과로 거절한다. 다른 사용자가 지금 실행 중인지 밖에서 알아낼 수 없어야 한다.
- MCP 토큰은 관리자만 profile 에 묶어 발급하고 폐기한다.

결정은 [ADR-032](../../../../backend/docs/adr/ADR-032-mcp-토큰은-profile-을-증명하고-실제-사용자는-부모-실행에서-정한다.md) 와 [ADR-037](../../../../backend/docs/adr/ADR-037-hermes-하위-에이전트-session-의-주인은-만들-때-등록한-줄로-정한다.md) 에 있다.
Hermes 쪽에서 서명하고 session 을 등록하는 계약은 [`hermes/plugins/fos-ctx/README.md`](../../../../hermes/plugins/fos-ctx/README.md) 가 갖는다.

## 프로토콜은 공식 SDK 가 처리한다

JSON-RPC 를 읽고 메서드를 나누는 일, `initialize` 와 `ping`, 도구 목록과 도구 결과의 모양은 공식 MCP Java SDK 의 상태 없는 서버가 만든다(사용자 결정 2026-12-27).
우리 코드는 도구 정의를 SDK 에 넘기고, 부른 도구의 요청자와 권한을 확인해 돌린다. SDK 를 부르는 곳은 `McpSdkServer` 하나다.

SDK 가 대신하지 못해 `McpController` 와 `McpToolListSessions` 에 남긴 것은 이렇다.

| 남긴 것 | 까닭 |
| --- | --- |
| HTTP 요청을 SDK 에 잇는 일과 `Mcp-Session-Id` | SDK 의 세션 있는 전송은 모르는 세션을 404 로 거절한다. Control Plane 이 다시 떠도 Hermes 의 연결이 끊기지 않아야 한다 |
| 목록이 바뀌었다는 알림을 답 앞에 끼우는 일 | SDK 는 알림을 `GET` 스트림으로만 보내고, 세션 없는 전송은 보내지 못한다. 알릴 때와 다시 알릴 때는 [Hermes 계약](../../../../hermes/docs/contract/mcp-connectors.md#도구-정의의-갱신)이 갖는다 |
| 없는 도구와 모양이 틀린 호출의 답 | SDK 의 오류 글에는 모델이 고칠 방법이 없다 |
| 인자 검사 | 등록부가 고칠 방법을 붙여 거절한다. SDK 의 스키마 검사는 껐다 |

- 도구 정의는 설정과 지시문에 따라 달라지므로 SDK 의 서버를 요청마다 만든다. 도구를 부를 때는 이름만 있는 정의를 줘, 지시문을 읽지 못하는 동안에도 도구가 돈다.
- 도구는 요청을 받은 스레드에서 돈다. 오래 기다리는 도구는 답할 때까지 그 HTTP 요청을 열어 둔다.
- 도구 밖에서 난 예외는 -32603 과 고정된 글로 답하고 로그에는 예외의 종류만 남긴다. SDK 에 맡기면 클래스 이름과 보낸 값이 답과 로그에 나온다.
- 프로토콜 버전은 실제 Hermes 와 맞춰 본 하나만 답한다. 값은 `McpSdkServer` 가 갖는다.

## 인자 오류

도구 handler 가 인자를 거절하면(모르는 키, 모양, 길이, 경로와 확장자, 커서) Control Plane 은 JSON-RPC 오류가 아니라 `isError` 도구 결과로 답한다.
Hermes 는 JSON-RPC `error.data` 를 버리고 `MCP call failed: MCPError: Invalid params` 만 모델에 넘겨, 모델이 고칠 방법을 받지 못하기 때문이다.
도구는 `McpArgumentsRejected` 를 던지고, `McpController` 가 한 곳에서 도구 결과로 바꾼다.
`tools/call` 의 `name` 이 글이 아니거나 `arguments` 가 객체가 아닌 요청도 같은 결과다. 없는 도구(`-32601`)와 파싱 실패(`-32700`)는 JSON-RPC 오류 그대로다.

결과의 글은 JSON 하나다.

| 칸 | 값 |
| --- | --- |
| `code` | 늘 `invalid_params`. fos-ctx 실행 기록이 이 값을 오류 종류로 보낸다 |
| `reason` | 영문 거절 사유 코드. 따로 정하지 않은 거절은 `invalid_arguments`, 결과물 쓰기는 `bad_path` 같은 종류, 기억 검색의 순위가 바뀐 커서는 `search_restart` |
| `message` | 기본 오류 안내. 공통 인자 검사에서 오류 위치와 까닭을 찾으면 한 줄을 덧붙인다 |
| `next` | "다음 방법: …" 이나 "사용자에게 바로 알린다." 끝 줄([도구 실패 스펙](../../agent/tool-fallback/spec.md)의 REQ3) |

Hermes 는 이 결과를 `{"error": "<글>"}` 로 바꿔 모델에 주고, 같은 서버 연결의 연속 실패 횟수에 도구 반환 오류로 센다([도구 hook 계약](../../../../hermes/docs/contract/tool-hooks.md)).

예를 들어 첫 단계에 선언하지 않은 `known` 칸을 보내면 `steps[0]`에 없는 칸이라고 안내한다.
입력값은 안내에 넣지 않는다. 모르는 이름이 아래 서버 로그와 같은 표시 기준을 벗어나면 "이름을 알 수 없는 칸"으로 안내한다.
필수 칸에 `null`을 보내면 값을 채우고, 생략할 수 있으나 `null`을 받지 않는 칸이면 그 칸을 빼도록 안내한다.
기본값이 있는 칸은 생략하면 기본값을 쓰며, 그 칸에 `null`을 보내도 칸을 빼도록 안내한다.

**거절마다 서버 로그에 WARN 한 줄을 남긴다.** 칸은 `tool_name`, `argument_keys`(받은 인자의 키 이름을 쉼표로 이은 것), `reject_reason` 이고, 실행 번호 `execution_id` 와 도구 호출 번호 `tool_call_id` 는 MDC 칸으로 붙는다.
인자 값, 대화 본문, 사용자 번호, 대화 번호는 남기지 않는다. 키 이름은 `[A-Za-z_][A-Za-z0-9_]` 64자까지만 그대로 두고 나머지는 `?` 로, 20개를 넘는 키는 `+N` 으로 센다. 모델이 지어낸 키에 자유 글을 넣어도 로그로 가지 않는다.
실행 기록(`execution_event`)으로는 인자를 보내지 않는 규칙([실행 추적 스펙](../../agent/run-trace/spec.md)의 REQ6)과 따로, 이 로그는 서버 표준 출력에만 남는다.

**MCP 요청을 처리하는 동안 로그의 MDC 에 `execution_id` 와 `tool_call_id` 를 둔다.** 요청자를 정한 직후 넣고 요청이 끝날 때 `RequestIdFilter` 가 요청 전 모습으로 되돌린다. 그 요청의 예외 로그도 같은 칸을 갖는다. 도구 호출 번호는 `[A-Za-z0-9_.:-]` 128자까지만 넣는다.

옛 Control Plane 이 `-32602` 로 답한 인자 오류는 fos-ctx 가 Hermes 의 정해진 글을 보고 같은 `invalid_params` 로 기록한다([fos-ctx README](../../../../hermes/plugins/fos-ctx/README.md#도구-기록을-보낸다)).

## 두 방향의 인증

요청이 한 방향으로만 흐르지 않는다.
Control Plane 이 Hermes 를 부르고, Hermes 가 다시 Control Plane 을 부른다.
**그 둘이 쓰는 토큰이 다르다.**

| 번호 | 누가 누구를 | 토큰 | 그 토큰이 말하는 것 |
| --- | --- | --- | --- |
| ① | 웹 → Control Plane | 짧은 수명 JWT | 이 사람이 로그인했다 |
| ② | Control Plane → Hermes | `API_SERVER_KEY` | 이 profile 을 쓸 자격이 있다 |
| ③ | Hermes → Control Plane | `agent_token` | 이 요청이 어느 profile 에서 왔다 |

**①은 사용자를 정하고 ③은 profile 만 정한다.**
①은 요청마다 새로 만들어 저장하지 않는다. ③은 한 번 발급해 폐기할 때까지 쓰고 해시만 저장한다.
①을 받을 때마다 Control Plane 이 그 사용자가 허용 목록에서 꺼졌는지 확인한다. 흐름은 [`docs/features/platform/users/README.md`](../users/flow.md#사용자를-껐을-때) 의 "사용자를 껐을 때" 가 갖는다.
②도 profile 만 정한다. 어느 사용자의 실행인지는 Control Plane 이 알고 Hermes 에게 알리지 않는다.
**요청 본문에 사용자를 적게 하면 모델이 그것을 바꿀 수 있다.**
③도 사용자를 정하지 못한다. MCP 연결과 그 토큰은 profile 에 하나다.
그래서 사용자는 Control Plane 이 이미 기록한 실행에서 꺼낸다. 아래 "MCP 호출의 요청자를 정할 때" 가 그 판정이다.

## MCP 요청자

코드는 `McpCallerResolver` 와 `orchestration.trace.application.SessionOwnerResolver` 가 갖는다. 모든 MCP 도구가 `McpCallerResolver` 의 판정을 지난다.

### 토큰 관리 경로

관리자만 부른다. 경로와 응답은 `AgentTokenAdminController` 가 갖는다.
토큰은 profile 에 묶어 발급하고 원문은 한 번만 돌려준다. **사용자로 발급하는 길은 없다.** 폐기해도 행은 남는다.
그 profile 에 에이전트가 있는지는 보지 않는다. profile 을 먼저 만들고 에이전트를 나중에 붙이는 순서가 있어서다.

하위 에이전트 session 등록 경로도 같은 토큰으로 인증한다. 이 경로는 MCP 도구가 아니어서 `tools/list` 에 나오지 않는다.
`ControlPlaneJwtFilter` 는 이 경로를 `/mcp` 처럼 건너뛰므로 사용자 JWT 로 부르면 401 이다.

### 실행 줄에 적는 session

Hermes 에 보낼 session(`runtimeSessionId`)과 실행 줄에 적을 session(`correlationSessionId`)은 뜻이 다르다. 둘을 `chat.conversation.domain.RunSession` 하나로 넘긴다.
문자열 둘을 나란히 받으면 순서를 바꿔도 컴파일되기 때문이다.
대화 turn 은 대화의 session 을 보내고 대화의 루트 session 을 적는다. 흐름의 하위 실행과 위임 자식은 `RunSession.fresh()` 로 새 session 을 정해 부모의 session 을 이어받지 않는다.

**실행 줄에 session 을 적는 실행만 요청자가 될 수 있다.**
session이 없는 실행 안에서는 사용자가 걸린 도구를 쓸 수 없다.

### MCP 호출의 요청자를 정할 때

`memory_read`, `memory_search`, `memory_set_kinds`, `memory_remember`, `artifact_write`, `agent_list`, `agent_delegate`, `agent_delegate_steps`, `agent_status`, `agent_stop`, `follow_up_propose`, `list_media_observations`, `record_media_observation`, `content_draft_write`, `content_draft_read`, `content_draft_image`, `content_draft_preview`, `content_draft_save`, `approval_resume`, `file_space_put`, `file_space_search`, `file_space_read`, `file_space_send`가 모두 이 길을 지난다.
그 호출의 session 에 하위 에이전트 등록이 있으면 등록의 origin 실행을, 없고 session 이 루트와 같으면 그 루트 session 으로 도는 실행 하나를 origin 으로 삼는다. 그 실행의 `user_id` 가 요청자다.

같은 profile 에서 두 사용자의 실행이 함께 돌아도 섞이지 않는다.
대화마다 루트 session 이 다르고, 호출마다 자기 루트 session 에 서명이 붙기 때문이다.
토큰이 어느 사용자로 발급됐었는지는 결과를 바꾸지 않는다.

#### 요청자 판정이 갈리는 지점

| 경우 | 결과 |
| --- | --- |
| 토큰이 없거나, 모르는 토큰이거나, 폐기됐다 | HTTP 401 |
| profile 이 빈 토큰이다 | HTTP 401. 옛 토큰을 사용자로 돌리던 경로는 지웠다([ADR-032](../../../../backend/docs/adr/ADR-032-mcp-토큰은-profile-을-증명하고-실제-사용자는-부모-실행에서-정한다.md)) |
| `_fos_ctx` 가 없거나 모양이 틀렸거나 서명이 맞지 않는다 | 거절한다 |
| 서명이 맞고 그 호출의 session 에 하위 에이전트 등록이 있다 | 등록의 origin 실행의 사용자로 돈다. origin 실행이 `SUCCEEDED` 나 `FAILED` 로 끝났어도, 같은 대화의 다음 turn 이 돌고 있어도 같다 |
| 등록이 있는데 origin 실행이나 그 실행 트리의 루트 실행이 `CANCELLED` 다 | 거절한다. 사용자가 turn 이나 흐름을 중지해도 Hermes 하위 에이전트는 계속 돌 수 있어서다. Control Plane MCP 도구만 막고, 하위 에이전트의 Hermes 자체 도구와 run 은 멈추지 못한다([ADR-037](../../../../backend/docs/adr/ADR-037-hermes-하위-에이전트-session-의-주인은-만들-때-등록한-줄로-정한다.md)) |
| 등록의 루트 session 이 서명한 루트와 다르다 | 거절한다 |
| 등록이 없고 그 호출의 session 이 루트와 다르다 | 거절한다. 등록이 빠진 하위 에이전트와 `compression.in_place: false` 로 교체된 최상위 session 이 여기 온다. 둘을 나눌 수 없어 추측하지 않는다 |
| 등록이 없고 session 이 루트와 같지만 그 루트 session 으로 도는 실행이 없다 | 거절한다. 끝난 실행, Control Plane 이 시작하지 않은 run(Hermes cron, 다른 채팅 플랫폼 gateway)이 여기 온다. 요청자를 알 수 없어서다 |
| 그 루트 session 으로 도는 실행이 다른 profile 의 것이다 | 거절한다 |
| 도는 실행이 둘 이상이다 | 거절한다. 가장 최근 것을 고르지 않는다 |

거절은 모두 **같은 도구 결과** 하나로 보인다. `isError: true` 와 `McpToolService.invalidContext()` 의 문구다.

모델에게 가는 실패 글(도구 결과의 `isError` 참, 없는 도구의 JSON-RPC 오류)은 "다음 방법: …" 이나 "사용자에게 바로 알린다." 한 줄로 끝난다. 실패 결과 함수(`McpToolService.failure`, `jsonFailure`)와 `McpArgumentsRejected` 가 `ToolFailureText` 만 받아 끝 줄 없는 글은 컴파일되지 않는다. JSON 실패는 같은 줄을 `next` 칸에 둔다. 기준은 [도구 실패 뒤 다른 방법 설계](../../agent/tool-fallback/design.md) 의 "바꾸는 실패 글" 이다.
서명이 틀린 것과 남의 profile 이 도는 것을 밖에서 나누지 못하게 해, 다른 사용자가 지금 실행 중인지 훑어 알아내지 못하게 한다.
까닭은 서버 로그에만 남는다. 압축 교체일 수 있는 경우(`DELEGATION_CONTEXT_UNAVAILABLE`), 등록이 없는 하위 에이전트(`SUBAGENT_SESSION_UNREGISTERED`), 중지된 origin(`ORIGIN_CANCELLED`)을 따로 남긴다.

#### 하위 에이전트 session 을 등록할 때

Hermes 의 하위 에이전트는 부모 run 보다 오래 살 수 있다. 그래서 fos-ctx plugin 이 `subagent_start` hook 에서 만들어지는 순간의 주인을 등록한다.
부모가 하위 에이전트면 부모 등록의 origin 을, 부모가 최상위 session 이면 그 루트 session 으로 도는 실행을 origin 으로 적는다.
그 자식이 만든 자식도 같은 origin 을 이어받는다. 부모 run 이 먼저 끝나거나 같은 대화의 다음 turn 이 돌아도 등록은 처음 origin 에 남는다.
다른 에이전트에게 맡긴 FOS 실행 안에서 만든 하위 에이전트는 그 FOS 실행을 origin 으로 갖는다. 그 FOS 실행이 제 session 으로 돌기 때문이다.
응답 코드와 거절 조건(같은 등록의 재전송, 다른 origin, 부모를 풀지 못함, 서명, session 길이)은 [`hermes/plugins/fos-ctx/README.md`](../../../../hermes/plugins/fos-ctx/README.md#하위-에이전트-session-등록-계약) 의 "하위 에이전트 session 등록 계약" 이 갖는다. 아래는 그 밖의 경우다.

| 경우 | 결과 |
| --- | --- |
| `child_session_id` 가 루트 session 이거나, 그 profile 의 실행 줄이 쓰는 session 이거나, 대화가 적어 둔 session 이다 | `403` 으로 거절한다. 최상위 session 에 등록이 생기면 뒤 turn 이 앞 turn 에 묶인다. 압축 교체된 최상위 session 은 대화에만 남아 있어 대화도 본다 |
| 플러그인이 등록하지 못했다 | Hermes 는 hook 예외를 삼키고 자식을 돌린다. 그 자식의 호출은 위 판정에서 거절된다 |
| 부모 등록의 origin 실행이나 그 루트가 이미 `CANCELLED` 다 | 등록은 받는다. 그 자식의 MCP 호출이 위 판정에서 거절된다 |
| Control Plane 이 다시 떴다 | 등록은 데이터베이스에 있어 그대로 쓴다 |
| 부모 turn 이 끝난 뒤 하위 에이전트가 결과물을 썼다 | 파일은 대화 폴더에 남지만 어느 답에도 묶이지 않는다. 답에 묶는 것은 turn 이 끝날 때 폴더를 훑는 방식이다 |

끝 소식(`subagent_stop`)은 깨울 자식(`wake_eligible`)이 아닌 등록에도 `stopped_at` 을 적는다. 깨우기는 지금처럼 깨울 자식의 줄만 본다.
연결 값 받기는 이 판정에 조건을 하나 더한다. 등록된 하위 에이전트 session 은 끝 소식이 없고 등록 뒤 내장 위임 기한(1시간)이 지나지 않았을 때만 지금 도는 것으로 본다. 루트 session 은 `RUNNING` 인 실행만 받는 위 판정 그대로다(`SessionOwnerResolver.resolveRunning`, [사용자 비밀값 보관 설계](../user-secret-store/design.md) 의 "지금 도는 실행").

#### 도구 판정에 답할 때

fos-ctx 는 안전 목록 밖의 도구 호출마다 `POST /internal/hermes/tool-guard` 로 그 session 이 사건 살펴보기 트리인지 묻는다([ADR-20261105 / event-watch](../../../adr/ADR-20261105-event-watch.md)). 인증은 위와 같은 profile 토큰이고, 본문과 서명은 [`hermes/plugins/fos-ctx/README.md`](../../../../hermes/plugins/fos-ctx/README.md) 의 "도구 판정" 이 갖는다.
fos-ctx 는 Hermes 의 `image_generate` 가 만든 그림을 `POST /internal/hermes/generated-image` 로 올린다([ADR-20261119 / generated-image](../../../adr/ADR-20261119-generated-image.md)). 인증은 같은 profile 토큰이고, 본문과 서명은 같은 README 의 "만든 그림을 올린다", 저장과 답에 묶는 규칙은 [`generated-image.md`](../../chat/generated-image/README.md) 가 갖는다.
그림을 고칠 바탕 사진은 `POST /internal/hermes/image-source` 로 하나씩 받는다([ADR-20261120 / image-source](../../../adr/ADR-20261120-image-source.md)). 인증은 같은 profile 토큰이고 본문은 같은 README 의 "그림을 고칠 사진을 받는다" 가 갖는다.
비서가 웹 검색과 페이지 읽기로 찾은 주소는 `POST /internal/hermes/found-links` 로 알린다([ADR-20261121 / found-link-image-source](../../../adr/ADR-20261121-found-link-image-source.md)). 인증은 같은 profile 토큰이고 본문은 같은 README 의 "찾은 주소를 알린다" 가 갖는다.
도구마다 걸린 시간과 실패한 도구의 오류는 `POST /internal/hermes/run-trace` 로 보낸다([실행 추적 설계](../../agent/run-trace/design.md)). 인증은 같은 profile 토큰이고 본문은 같은 README 의 "도구 기록을 보낸다" 가 갖는다.
`EventToolGuard` 는 위 요청자 판정과 같은 자료(자식 등록, 루트 session 에서 도는 실행)로 트리를 풀되, 풀지 못한 session 을 늘 거절하지 않는다. 점검 대화의 session 이거나 그 profile 에서 사건 살펴보기가 도는 동안만 막는다. 보통 대화와 Hermes 의 다른 플랫폼 대화를 깨지 않으려는 것이다. 순서는 [사건 감지 설계](../../proactive/proactive/design.md) 의 "사건 실행의 도구 판정" 이 갖는다.
판정 중 예외는 200 의 `block` 이고 서명이 틀리면 `403 TOOL_GUARD_REJECTED` 다. fos-ctx 는 404 도 다른 실패처럼 막는다.

### Control Plane MCP

Memory 제목 검색과 본문 읽기, 기억과 개인 지식 문서 남기기와 지우기, 작업 지식 읽고 쓰기, 사용자 프로필 읽고 바꾸기, 결과물 쓰기, 할 일 남기기와 끝내기, 다른 에이전트에게 맡기기와 맡은 일의 보고와 질문, 플러그인 목록 읽기, 예약 작업 다루기, "내 브라우저" 다루기(`McpBrowserTabCalls.NAMES`), 서비스 연결 카드 띄우기, 사진 관찰 읽고 남기기, 멈춘 승인 이어 가기(`approval_resume`)를 Control Plane 의 MCP 서버 하나가 맡는다.
경로는 `McpController`, 서버 이름과 프로토콜 버전은 `McpSdkServer`, 도구 목록은 `McpToolService` 가 갖는다. Hermes 는 이 서버의 도구를 `mcp__fos_assistant__<도구>` 로 보인다.

**사람이 없는 실행의 도구 경계.** 2026-12-20 사용자 결정으로 도구를 실행 종류만으로 제한하지 않되, 예약 작업 지우기와 원고 임시저장은 예외다(2026-12-21 개정). `McpController` 는 승인이 필요한 쓰기와 결제, 프로필 처음 나누기의 도구를 거절하고 해당 점검 대화에 결과물을 쓰도록 확인한다.

- 읽기와 위임, 작업 지식과 기억 쓰기, 내 파일 찾기와 읽기, 예약 작업 만들기와 변경을 도구 자체의 권한에 따라 받는다.
- 예약 작업 지우기와 원고 임시저장은 살펴보기와 사람이 시작하지 않은 일에서 나온 실행에서 막는다. 그 실행이 맡긴 일과 따로 도는 일도 막고, 사람이 대화에서 맡긴 일은 받는다. 연결을 기다린 일 이어 가기(`connection_resume`)와 계좌 도구도 같은 문턱(`McpToolRule.ATTENDED_ONLY`)을 쓴다. 판정은 [멈춘 예약 작업을 켤 때](../../proactive/schedule/flow.md#작업)와 같다. 원고 임시저장은 무인 실행이면 도는 중에 사용자가 쓴 글이 들어가도 막는다.
- 브라우저 열기와 읽기는 사용자 스위치, 차례와 공개 웹 주소의 경계를 따른다. 비서 제안에서는 질문과 로그인 카드를 올리지 않는다.
- 프로필 처음 나누기는 도구를 받지 않는다.
- 맡은 에이전트의 질문에 답하는 `agent_ask_answer` 는 질문이 올라온 뒤 같은 사용자가 같은 대화에 쓴 글로 시작한 실행에서만 받는다.

자세한 규칙은 [먼저 살펴보기의 읽기 경계](../../proactive/proactive/flow.md#읽기-경계)와 [사람이 없는 실행의 도구 경계](../../agent/open-agent-tools/spec.md#사람이-없는-실행의-도구-경계)를 따른다.

**도구 설명은 영어 요지 한 문장으로 시작한다.** Hermes 의 도구 검색(`tool_search`)은 영어 낱말만 색인하고 매 실행 목록에는 설명의 첫 문장만 들어가서, 한국어 설명만 있으면 이름과 인자 이름으로만 찾힌다.
요지는 무엇을 하는지와 언제 부르는지를 80자 안에 담고, 서비스 이름과 사이트 이름은 넣지 않는다.
새 방식의 도구는 [도구 등록부 ADR](../../../../backend/docs/adr/ADR-20261225-mcp-tool-registry.md)을 따른다. `McpTool` 을 구현한 클래스가 이름과 부를 수 있는 조건(`McpToolRule`)을 갖고, 한국어 설명과 영어 요지는 `ToolInstructions` 가 선언한 DB 지시문에서 읽는다. 초기 문장은 [지시문 변경 파일](../../../../backend/core/src/main/resources/db/instructions/README.md)에 둔다.

아직 옮기지 않은 도구는 `McpToolDeclaration` 으로 선언한다. 운영 코드의 도구는 `@McpToolMethod` 를 쓰지 않는다.

승인 재개 도구 `approval_resume` 의 영어 요지와 부를 수 있는 조건(`McpToolRule`)은 `McpApprovalResumeTool.declaration()` 이 갖는다. 인자로 처리를 고르는 곳은 `McpController` 다.

화면 도구의 요지는 `browser/service/tools/agent-tools.ts` 의 `lead` 에 있다. 브라우저 순서와 로그인, 서비스 연결, 구매 후보, 결제 도구의 요지는 `McpToolCatalog` 의 `ENGLISH_LEADS` 에 있고 조건은 `McpController` 에 있다. 목록을 만들 때 한국어 설명 앞에 요지를 붙인다.

계획 카드가 켜져 있으면 `agent_delegate_steps` 의 요지만 계획 카드를 말하는 문장으로 바뀐다([계획 카드 설계](../../agent/plan-preview/design.md) 의 "비서의 지시").
`McpToolCatalogTest` 가 목록의 모든 도구를 만들어 이름이 영어 낱말 둘 이상의 snake_case 인지, 이름이 겹치지 않는지, 설명이 이름의 낱말을 담은 영어 문장으로 시작하는지 본다. 플러그인 도구의 같은 규칙은 `hermes/tests/connectors/test_connectors_contract.py` 의 `tool_search_problems` 가 본다.

| 도구 | 계약을 갖는 곳 |
| --- | --- |
| `memory_read` | [`docs/features/memory/memory/flow.md`](../../memory/memory/flow.md) 의 "Memory 본문을 읽는 길" |
| `memory_search` | [`docs/features/memory/memory/flow.md`](../../memory/memory/flow.md) 의 "기억 검색의 구현 계약". 현재 origin의 권한으로 제목과 일반 본문을 관련도 순으로 찾거나 커리어 문서의 종류로 찾고 검색 오류를 빈 결과로 바꾸지 않는다 |
| `memory_set_kinds` | [커리어 문서의 종류 설계](../../memory/career-doc-types/design.md) 의 "종류만 바꾸기". 요청자의 개인 기억과 문서의 종류만 바꾸고 본문과 판 번호는 그대로 둔다 |
| `artifact_write` | 아래 "결과물 쓰기 도구" |
| `agent_list`, `agent_delegate`, `agent_delegate_steps`, `agent_status`, `agent_stop` | [`docs/features/agent/agent-skill/flow.md`](../../agent/agent-skill/flow.md) 의 "다른 에이전트에게 맡기기" |
| `follow_up_propose`, `follow_up_list`, `follow_up_done` | [`docs/features/proactive/attention/flow.md`](../../proactive/attention/flow.md) 의 "제안 도구" 와 [서비스 개념 설계](../../agent/service-concepts/design.md) 의 "PR3 할 일과 기억 도구". 사용자가 직접 시킨 할 일만 바로 만들고 끝낸다. 대화가 바깥 글을 읽었으면 바로 하지 않는다. 그때 사람 메시지 실행의 끝내기는 사용자가 이번 메시지에서 직접 한 말(`user_said`)이 확인되면 바로 끝내고, 아니면 할 일을 바꾸지 않고 확인 카드를 만든다(`confirm`). 기본 대화는 지금과 바로 앞 session 에서, 그 밖의 대화는 대화 전체에서 본다([확인 카드 설계](../../proactive/follow-up-confirm-card/design.md) 의 "실행 나누기") |
| `work_tree_list`, `work_tree_read` | [작업 트리 설계](../../agent/work-tree/design.md) 의 "조회 도구(PR1)". 요청자의 작업 보드(대기, 진행 중, 완료)를 찾고 작업 하나의 단계와 결과 한 줄, 링크 글을 읽는다. 실행 트리의 루트에서 부른 호출만 받는다. 결과는 바깥 글로 감싸고 출처 판정과 할 일 바로 만들기 판정의 내부 도구가 아니다 |
| `task_suggestion_check` | [맡길 일 카탈로그 설계](../../agent/task-catalog/design.md#받지-못한-제안의-까닭-알리기) 의 "받지 못한 제안의 까닭 알리기". 비서 제안 실행의 카드 초안을 저장하지 않고 검사해, 받지 못할 칸과 까닭을 돌려준다. 그 실행 밖에서는 실패로 답한다 |
| `conversation_search`, `conversation_read` | [지난 대화 찾기 설계](../../chat/conversation-search/design.md) 의 "인터페이스와 데이터". 요청자 자신의 지난 메시지를 찾고 그 앞뒤를 읽는다. 사용자가 시작한 turn 과 사용자가 등록한 예약 작업의 루트에서 부른 호출만 받고, 맡긴 일의 결과를 전하는 turn 과 살펴보기 트리를 비롯한 나머지는 거절한다. 남의 것, 없는 것, 지운 것은 응답이 같다. 결과는 바깥 글로 감싸고 출처 판정의 내부 도구가 아니다. 검색어와 찾은 글은 실행 기록과 로그에 남기지 않는다 |
| `account_list`, `account_save`, `account_card` | [저장한 계좌 설계](../../memory/account-numbers/design.md) 의 "비서 도구". 번호를 받거나 돌려주는 칸이 없고, 서버가 사용자가 이번 메시지에 직접 쓴 글에서 번호를 꺼낸다. 번호 바꾸기와 지우기, 말만 한 번호는 카드만 띄운다. `account_save` 와 `account_card` 는 사람이 직접 쓴 메시지에 답하는 루트 실행만, `account_list` 는 그 대화가 맡긴 하위 작업까지 받는다. 사람이 시작하지 않은 일에서 이어진 실행은 셋 다 받지 않는다 |
| `memory_forget` | [`docs/features/memory/memory/flow.md`](../../memory/memory/flow.md) 의 "대화에서 기억 지우기". 사람이 직접 지우라고 한 turn 에서만 승인 카드 없이 지운다. 결과에 기억의 글이 없다 |
| `memory_undo` | [기억 저장 기준 설계](../../memory/memory-capture-rules/design.md) 의 "되돌리기 도구". 합쳐 만든 문서의 합치기나 아직 확정하지 않은 지우기를 문서 번호로 되돌린다. 결과에 기억의 글이 없다 |
| `content_draft_write`, `content_draft_read` | [원고 저장 계약](../../chat/content-draft/flow.md#mcp와-배치) |
| `content_draft_preview`, `content_draft_save` | [원고 MCP 도구와 화면 연결](../../chat/content-draft/flow.md#mcp-도구와-화면-연결) |
| `content_draft_image` | [만든 그림을 원고에 넣기](../../chat/content-draft/flow.md#만든-그림을-원고에-넣기) |
| `memory_remember` | [`docs/features/memory/memory/flow.md`](../../memory/memory/flow.md) 의 "에이전트가 기억을 남기는 길" |
| `file_space_put` | 아래 "파일 공간에 넣는 도구" |
| `file_space_search` | 아래 "파일 공간에서 찾는 도구" |
| `file_space_read` | 아래 "파일 공간의 글을 읽는 도구" |
| `file_space_send` | [받은 파일 설계](../../browser/browser-files/design.md) 의 "비서 도구 `file_space_send`". "내 파일" 의 파일 하나를 요청자가 연결한 본인 주소로 바로 보낸다. 받는 주소 인자가 없고, 쓸 수 있는 에이전트는 읽기와 같다. 살펴보기와 사람이 없는 실행, 예약 작업에서 이어진 실행은 받지 않는다 |
| `connector_list` | [서비스 개념 설계](../../agent/service-concepts/design.md) 의 "`connector_list`". 요청자의 플러그인마다 연결 상태, 이 에이전트에 붙은 상태, 연결 화면 링크를 준다. 결과는 바깥 글이 아니라 기억 바로 저장 판정의 내부 도구다 |
| `connection_resume` | [서비스 연결 설계](../../connectors/chat-service-connection/design.md#준비를-기다렸다가-이어-가기) 의 "준비를 기다렸다가 이어 가기". 준비 중인 서비스를 안내받은 답이, 준비가 끝난 뒤 앞서 부탁한 일을 저절로 이어 갈지 정한다. 살펴보기와 사람이 없는 실행은 받지 않는다 |
| `task_list`, `task_read`, `task_create`, `task_update`, `task_set_state`, `task_delete` | [서비스 개념 설계](../../agent/service-concepts/design.md) 의 "PR2 예약 작업 도구". 요청자의 일반 예약 작업만 다룬다. `task_read` 는 작업 하나의 지시문까지 읽고, 그 내용은 실행 기록에 남기지 않는다. 지시문을 바꾸는 `task_update` 는 `task_read` 가 준 지문이 지금 값과 같을 때만 저장한다. 지우기도 승인 카드 없이 바로 한다. 기억의 출처 판정에서 `task_read` 는 바깥 글을 읽은 것으로 세고 나머지는 내부 도구다 |
| `browser_page_read`, `browser_page_screenshot`, `browser_page_click`, `browser_page_open`, `browser_page_act` | [에이전트의 내 브라우저 조작](../../browser/agent-browser/flow.md) 의 "도구". 요청자 브라우저만 쓰고 공개 웹이 아닌 주소는 보지 않는다. 쓰기가 아닌 누르기(`browser_page_click`), 지금 화면에서 주소 열기, 화면 조작(`browser_page_act`)은 카드 없이 바로 하고 돈이 걸린 결제와 증권 주문 단추만 넘기기 카드로 사람에게 넘긴다. 사진은 결과에 그림 조각(`image`)을 붙인다. 실행 기록에 인자와 결과를 남기지 않고 사이트 이름만 남긴다 |
| `browser_turn_wait` | [에이전트의 내 브라우저 조작](../../browser/agent-browser/flow.md) 의 "도구" 와 [큰 작업 카드의 흐름](../../agent/multi-task-card/flow.md#브라우저-차례) 의 "브라우저 차례". 다른 일이 브라우저를 쓰는 중일 때 차례를 20초까지 기다리고, 오지 않으면 앞에 선 수를 준다 |
| `service_connect` | [대화로 하는 서비스 연결과 브라우저 카드의 흐름](../../connectors/chat-service-connection/flow.md#대화의-사이트-연결) 의 "대화의 사이트 연결" 과 [설계](../../connectors/chat-service-connection/design.md) 의 "PR2 연결 도구". 연결 카드나 로그인 카드를 띄우고 사람이 마친다. 사람이 볼 카드라 먼저 살펴보기는 받지 않는다 |
| `knowledge_write`, `knowledge_archive` | [`docs/features/memory/memory/flow.md`](../../memory/memory/flow.md#지식-문서) 의 "지식 문서" 와 [기억 저장 기준 설계](../../memory/memory-capture-rules/design.md). 개인 지식 문서를 만들고 고치고 합치고 보관한다. 승인 카드 없이 바로 쓰고, 보관은 되살릴 수 있다 |
| `task_knowledge_read`, `task_knowledge_write`, `task_knowledge_result` | [작업 지식 흐름](../../memory/task-knowledge/flow.md) 과 [작업 지식 설계](../../memory/task-knowledge/design.md) 의 "모델 도구". 사이트의 공용 절에 내 overlay 와 검토 전 제안을 붙여 읽고, 고른 것(`overlay`)과 사이트 없는 사실(`topic`)은 바로 남기고, 사이트의 길(`proposal`)은 공용 제안으로 보내고, 읽은 대로 됐는지를 적는다 |
| `user_profile_read`, `user_profile_update` | [사용자 프로필 설계](../../memory/user-profile/design.md) 의 "대화로 바꾸기: 두 도구(PR1)". 요청자의 프로필을 읽고, 이번 메시지에서 본인이 말한 칸만 카드 없이 바꾼다 |
| `agent_report` | [큰 작업 카드의 흐름](../../agent/multi-task-card/flow.md#결과-보고) 의 "결과 보고". 하위 작업을 맡은 에이전트가 결과 한 줄과 바꾼 칸을 남긴다 |
| `ask_user` | [맡은 에이전트의 질문 카드 흐름](../../agent/delegated-ask/flow.md). 맡은 일 도중 사람에게 질문 카드를 띄운다 |
| `agent_ask_answer` | [맡은 에이전트의 질문 카드 설계](../../agent/delegated-ask/design.md) 의 "답하기". 사용자가 대화에 쓴 답을 그 질문에 넘긴다. 사람이 보낸 글에 답하는 turn 만 쓴다 |
| `list_media_observations`, `record_media_observation` | [사진 첨부 계약](../../chat/attachment/flow.md#관찰-api와-mcp-연결) 의 "관찰 API와 MCP 연결". 위 "관찰과 원고 도구 연결" 절도 본다 |
| `approval_resume` | [browser-cowork 설계](../../browser/browser-cowork/design.md) 의 "PR4 이어 가기". 호출한 대화의 사람 기다림 승인 하나를 같은 승인으로 한 번 더 실행한다 |

**Hermes 는 MCP 도구 이름 앞에 서버 이름을 붙인다.** 그래서 서버 이름에 특정 기능의 이름을 넣지 않고, Control Plane 이 여는 도구는 모두 이 서버 하나에 둔다.

**서버 이름을 바꿀 때는 등록 이름과 허용 목록을 한 번에 바꾼다.**
`platform_toolsets.api_server` 의 MCP 이름은 허용 목록이다. 목록에 등록되지 않은 이름만 남으면 Hermes 는 허용 목록이 없는 것으로 보고 전역 MCP 서버를 모두 켠다. 근거는 [v0.21.5 `hermes_cli/tools_config.py`](https://github.com/NousResearch/hermes-agent/blob/v2026.9.24/hermes_cli/tools_config.py) 의 `_get_platform_tools` 다.
그래서 대시보드 plugin 이 옛 이름과 새 이름을 함께 받는 동안 등록과 목록을 바꾸고, backend 가 새 이름을 쓰게 한 뒤 옛 이름을 막는다.
MCP 서버를 등록하는 설정 틀은 `hermes/profile-template/` 가 갖는다. 토큰 값을 넣고 실제 연결을 확인하는 일은 비공개 저장소 `fos-home-infra` 가 맡는다.

#### 기능별 동작과 경로

에이전트가 한 기능의 데이터를 찾고, 읽고, 만들고, 고치고, 지울 때 어느 도구를 타는지 비서 실행 기준으로 모은 표다. 칸에는 도구 이름이나 "실행 공간의 셸"(Hermes 의 `terminal`, 파일 도구, `execute_code`. 사용자별 Docker 실행 공간에서 돈다)을 적는다.
"길 없음(막음)" 은 막은 결정이 문서에 있어 링크를 단 것이고, "길 없음(정하지 않음)" 은 막은 근거도 만들겠다는 결정도 찾지 못한 것이다. 도구를 더하거나 바꾸는 PR 이 이 표도 함께 고친다.

| 기능 | 찾기 | 읽기 | 만들기와 쓰기 | 고치기 | 지우기 |
| --- | --- | --- | --- | --- | --- |
| 내 파일(보관함) | `file_space_search`. 요청자가 주인인 에이전트에서만 찾고 링크까지만 준다([workspace 스펙](../../agent/workspace/spec.md) REQ19, REQ20) | `file_space_read` 가 링크로 글 형식 파일의 글을 한 번에 40,000자까지 읽고 이어 읽는다. PDF, 엑셀, 워드, 파워포인트는 실행 공간에 놓고 경로를 준다. 쓸 수 있는 에이전트는 찾기와 같다([file-space-read 스펙](../../agent/file-space-read/spec.md)). 맡긴 일의 결과물은 지금처럼 `work_tree_read` 의 `file:<번호>` 로도 4,000자까지 읽는다. 실행 공간의 셸은 이렇게 놓은 문서 말고는 보관한 파일을 보지 못한다. 본문이 데이터베이스 행에 암호화되어 있다([ADR-20261101 / artifact-vault](../../../adr/ADR-20261101-artifact-vault.md)) | `file_space_put`. 자동 보관은 `artifact_write` 의 HTML 과 `image_generate` 의 그림이다 | 길 없음(정하지 않음). 같은 파일을 다시 넣으면 "이미 있음" 으로 답한다 | 길 없음(막음, [workspace 스펙](../../agent/workspace/spec.md) DECISION11. 사용자 화면에서만 지운다) |
| 에이전트 작업 폴더(`/workspace`) | 실행 공간의 셸 | 실행 공간의 셸. Control Plane 은 `file_space_put` 을 받았을 때만 읽기 전용으로 읽는다([ADR-20261119 / file-space-put](../../../adr/ADR-20261119-file-space-put.md)) | 실행 공간의 셸([실행 공간 계약](../../../../hermes/docs/contract/sandbox.md)) | 실행 공간의 셸 | 실행 공간의 셸. 승인 카드는 없고 fos-ctx 가 Hermes 가 위험하다고 분류한 명령만 막는다 |
| 대화 결과물(대화 폴더) | 길 없음(정하지 않음) | 길 없음(막음, 폴더를 셸에 붙이지 않는다. [실행 공간 계약](../../../../hermes/docs/contract/sandbox.md)). 예외로 `work_tree_read` 가 맡긴 일의 결과 HTML 을 읽는다 | `artifact_write` | `artifact_write` 로 같은 경로를 덮어쓴다 | 길 없음(정하지 않음). 보관 기간이 지나면 정리하고 사용자는 화면에서 지운다 |
| 사진과 문서 첨부 | 실행 입력의 사진 구역과 "[이 대화의 문서 참조]". 셸은 그 사용자의 첨부 디렉터리 전체를 읽기 전용으로 본다([ADR-091](../../../adr/ADR-091-사진-첨부는-사용자별로-저장하고-실행-공간에는-그-사용자만-붙인다.md)). 실행 입력은 이번 대화의 파일만 알려 주고, 셸로 다른 대화의 첨부를 읽는 것은 막지 않는다([첨부 스펙](../../chat/attachment/spec.md) DECISION5) | 사진은 fos-ctx 의 `attachment_inspect`(같은 대화의 사진만)와 `vision_analyze`, 문서는 실행 공간의 셸([사진 첨부 계약](../../chat/attachment/flow.md)) | 사용자가 올린 것만. `content_draft_image` 는 만든 그림의 첨부 사본을 만든다 | 길 없음(정하지 않음) | 길 없음(정하지 않음). 보낸 사진을 지우는 단추도 없다. 보내지 않은 첨부는 올린 지 하루가 지난 뒤 Control Plane 이 지운다([첨부 스펙](../../chat/attachment/spec.md) DECISION6) |
| 사진 관찰 | `list_media_observations`(현재 대화) | `list_media_observations` | `record_media_observation` | `record_media_observation` 의 `expectedRevision`. 사용자가 정정한 값은 바꾸지 못한다 | 길 없음(정하지 않음). 첨부를 지울 때 함께 지워진다 |
| 기억 | `memory_search`, 실행 입력의 요약 구역 | `memory_read` | `memory_remember`, 승인 카드 없이 바로 | `memory_remember` 의 `memory_id`, `replaces`. 종류만은 `memory_set_kinds` | `memory_forget`. 이번 사람 메시지가 지우라고 한 기억만 카드 없이 지우고 `memory_undo` 로 되돌릴 수 있다. `knowledge_archive` 도 기억을 보관하며 이 조건이 없다 |
| 개인 지식 문서 | `memory_search`, 요약 구역 | `memory_read`(링크 key 를 번호로 풀어 준다) | `knowledge_write`, 승인 카드 없이 바로 | `knowledge_write` 의 `memory_id`, `replaces`. 종류만은 `memory_set_kinds` | `knowledge_archive`(보관, 되살릴 수 있다). `memory_forget` 도 지식 문서 줄을 받는다 |
| 할 일 | `follow_up_list`(열린 것만), `work_tree_list` | `follow_up_list` | `follow_up_propose`. 사용자가 시켰으면 바로 열고 아니면 제안으로 남긴다 | `follow_up_done` 의 `title`, `due_at`. 조건은 끝내기와 같다 | 끝내기만 `follow_up_done`. 버리기와 다시 열기는 길이 없다([서비스 개념 스펙](../../agent/service-concepts/spec.md) DECISION34) |
| 예약 작업 | `task_list` | `task_read` | `task_create`, 바로 | `task_update`, `task_set_state`, 바로 | `task_delete`, 바로. Hermes 의 `cronjob` 은 관리자 전용이고 막아 둔다([실행 공간 계약](../../../../hermes/docs/contract/sandbox.md)) |
| 원고 | 길 없음(정하지 않음). 앞의 쓰기 결과에서 `draftId` 를 알아야 한다 | `content_draft_read`(현재 대화) | `content_draft_write`, `content_draft_image`, `content_draft_preview` | `content_draft_write` 의 `expectedRevision` | 길 없음(정하지 않음). 외부 임시저장은 `content_draft_save`가 승인 카드 없이 시작한다 |
| 연결 | `connector_list` | `connector_list` | `service_connect` 가 카드를 띄우고 사람이 마친다 | 길 없음(정하지 않음) | 길 없음(막음, [서비스 개념 스펙](../../agent/service-concepts/spec.md) DECISION6. 떼기와 해제는 사람이 한다) |
| 바인딩(에이전트에 붙인 연결) | `connector_list` 의 `thisAgent` | `connector_list` | 길 없음. 연결하면 저절로 붙는다([플러그인 연결](../../connectors/connector/flow.md) 의 「연결 뒤 붙이기」) | 길 없음(정하지 않음) | 길 없음(막음, 같은 DECISION6) |
| 에이전트 | `agent_list` | `agent_list`, 맡긴 일은 `agent_status` | 길 없음(막음, [서비스 개념 스펙](../../agent/service-concepts/spec.md)) | 길 없음(막음, 같은 스펙) | 길 없음(막음, 같은 스펙) |
| 맡기기(위임) | `work_tree_list`, `agent_status` | `agent_status`, `work_tree_read` | `agent_delegate`, `agent_delegate_steps`. Hermes 내장 `delegate_task` 도 있다 | `agent_report`(진행 보고) | `agent_stop` |
| 내 브라우저 | — | `browser_page_read`, `browser_page_screenshot` | `browser_page_open`, `service_connect` | `browser_page_act`, `browser_page_click`. 돈이 걸린 단추만 사람에게 넘긴다([돈이 나가는 일만 승인하는 규칙](../../connectors/connector-policy/README.md#돈이-나가는-일만-승인한다)) | 카드 없음 |
| 작업 트리 | `work_tree_list` | `work_tree_read` | 길 없음(정하지 않음). 다른 도구의 결과로만 생긴다 | `agent_stop`, `agent_report` | 길 없음(정하지 않음) |
| 맡길 일 제안 | 길 없음(막음, [ADR-20261208 / task-suggestions](../../../../backend/docs/adr/ADR-20261208-task-suggestions.md)가 새 MCP 도구를 기각했다) | 길 없음(같은 ADR) | 제안은 살펴보기 실행의 답 블록으로만 낸다 | 길 없음(같은 ADR) | 길 없음(같은 ADR) |
| 작업 지식 | `task_knowledge_read` 의 절 목록 | `task_knowledge_read` | `task_knowledge_write`. overlay 와 주제 요령은 바로, 사이트의 길은 `proposal` 로 관리자에게 제안한다 | overlay 는 `site`, `section`, `expected_revision`, 주제 요령은 `item_id`, `expected_revision`. 결과는 `task_knowledge_result` 로 적는다 | overlay 는 빈 배열로 보관한다. 주제 요령은 `memory_forget` 과 `knowledge_archive` 가 닿는지 확인하지 못했다. 공용은 길 없음(막음, [작업 지식 스펙](../../memory/task-knowledge/spec.md) DECISION13, 관리자만 고친다) |
| 사용자 프로필 | 해당 없음(프로필은 사용자마다 한 줄이다) | `user_profile_read`, 실행 입력의 프로필 구역 | `user_profile_update`. 이번 메시지에서 본인이 말한 칸만 카드 없이 쓴다 | `user_profile_update` | `user_profile_update` 로 칸을 비우거나 `anniversaries_remove`. 카드 없음 |
| 알림 | 길 없음(정하지 않음) | 길 없음(정하지 않음) | 직접 쓰는 길 없음(정하지 않음). 승인 카드와 질문 카드가 알림을 부른다 | 길 없음(정하지 않음) | 길 없음(정하지 않음) |
| 지난 대화 | `conversation_search`. 요청자 자신의 대화만 찾는다([지난 대화 찾기 스펙](../../chat/conversation-search/spec.md)). Hermes `session_search` 는 관리자 전용 도구이고 다른 profile 의 대화까지 읽어 쓰지 않는다 | 지금 대화는 Hermes session 이력. 그 밖은 `conversation_read` 가 찾은 메시지의 앞뒤 세 줄까지 읽는다 | 해당 없음 | 길 없음(정하지 않음) | 길 없음(정하지 않음) |

같은 데이터에 길이 둘인 곳은 아래처럼 정했다.

- 내 파일은 `file_space_search` 로 찾아 링크를 받고 `file_space_read` 로 그 글을 읽는다. 맡긴 일의 결과물은 `work_tree_read` 의 `file:` 로도 읽는다([file-space-read 스펙](../../agent/file-space-read/spec.md)).
- 사진과 문서 첨부는 사진 보기 도구가 같은 대화의 사진만 보고, 실행 공간의 셸은 그 사용자의 모든 대화의 첨부를 읽는다. 셸의 범위는 좁히지 않고, 보내지 않은 첨부를 올린 지 하루 뒤에 지워 셸에서 읽히는 기간을 줄인다([첨부 스펙](../../chat/attachment/spec.md) DECISION5 부터 DECISION9).

#### API server 에서 MCP 도구를 여는 범위

`platform_toolsets.api_server` 의 `no_mcp` 는 API server 로 들어온 실행에서 MCP 도구를 통째로 막는다.
`no_mcp` 대신 서버 이름을 허용 목록으로 적으면 그 서버의 도구만 모델에 전달한다.
도구가 없던 profile 에 MCP 서버를 처음 열면 Hermes 가 `tool_search`, `tool_describe`, `tool_call` 중계를 함께 넣어 입력이 도구 정의보다 크게 늘 수 있다.
이미 이 중계를 쓰는 profile 은 MCP 서버를 더해도 서버의 도구 정의만큼만 늘어난다.

#### 입력 비용은 API 콜 수가 정한다

실행의 입력 토큰은 provider 에 보낸 모든 API 콜의 입력을 더한 값이다.
추가 API 콜 하나는 그 시점의 전체 프롬프트 하나만큼 들기 때문에 대화가 길수록 도구 호출도 비싸진다.
`memory_read` 를 부른 턴은 API 콜이 한두 번 늘고, 한 턴에 항목을 몇 개 읽든 늘어나는 콜 수는 같다.
그래서 항목 수보다 도구를 부르는 턴 수가 입력 비용을 정한다.

항상 층(`retrieval` 이 `ALWAYS`)은 API 콜을 늘리지 않고 본문 길이만큼만 입력을 늘린다(한 글자당 약 0.49 토큰).
Memory 색인 한 줄은 약 12 토큰이다.
그래서 항목이 필요한 실행 하나만 비교하면 항상 층이 도구보다 싸다.
항목이 필요 없는 실행에도 본문을 넣는 비용까지 포함하면 사용 빈도가 손익분기를 정한다.
아래 값보다 본문이 길면 도구가 유리하다.

| 항목이 필요한 비율 | 새 대화 | 이어진 대화 |
| --- | --- | --- |
| 2회에 1회 | 8,000자 한도 안에서는 해당하지 않음 | 8,000자 한도 안에서는 해당하지 않음 |
| 4회에 1회 | 약 7,600자 | 8,000자 한도 안에서는 해당하지 않음 |
| 10회에 1회 | 약 3,000자 | 약 4,100자 |
| 50회에 1회 | 약 600자 | 약 800자 |

이 값은 측정한 프롬프트 크기와 API 콜 수를 기준으로 한 판단값이다.
profile 의 도구 구성이나 대화 길이가 달라지면 손익분기도 달라진다.

### 결과물 쓰기 도구

`artifact_write` 는 일반 파일 도구가 없는 profile 에 결과물 저장만 연다.
결정은 [ADR-028](../../../../backend/docs/adr/ADR-028-결과물은-사용자의-대화-폴더에-mcp-도구로-쓴다.md) 에 있다.
인자와 검사 규칙, 응답 모양, 오류 번호는 `McpController`, `McpToolService`, `McpDtos` 가 갖는다.

- origin 실행의 사용자로 `ConversationAccess.requireOwn(CurrentUser, UUID)` 를 호출한다. 확인 전에는 폴더 생성과 URL 조회를 하지 않는다
- `conversation_id` 가 없거나 빈 글이면 서명으로 찾은 origin 실행의 대화에 쓴다. origin 실행은 `_fos_ctx` 의 root session 으로 찾는다. 값을 줬는데 그 사용자의 대화가 아니면 지금처럼 거절한다
- 없는 대화, 지운 대화, 다른 사용자의 대화는 같은 `isError: true` 결과로 숨긴다. 같은 사용자의 다른 대화는 허용한다
- 모르는 인자는 무시한다. 쓰기에 쓰이지 않아 거절하면 모델이 고칠 곳을 모른다
- content 와 source_url 이 둘 다 없거나 둘 다 있으면, source_url 이 https 가 아니면, source_url 의 경로가 이미지가 아니면 그 이유를 돌려준다. 실행 공간의 파일은 content 에 본문을 넣으라고 안내한다. 인자 거절 로그는 이유 종류만 남기고 값과 본문은 남기지 않는다
- 실행을 가리키는 값은 모델이 주는 인자가 아니라 플러그인이 서명한 `_fos_ctx` 로만 온다. 그 까닭은 [도구 호출에는 실행을 가리키는 값이 없다](../../../../hermes/plugins/fos-ctx/README.md#도구-호출에는-실행을-가리키는-값이-없다) 절이 갖는다
- 호스트 경로와 내부 대화 번호는 반환하지 않는다. URL 의 query, 응답 본문, 파일시스템 경로를 오류나 로그에 노출하지 않는다
- 같은 경로를 덮어쓸 때도 임시 파일을 완성한 뒤 교체한다. 상한 초과나 다운로드 실패는 임시 파일을 지우고 기존 파일을 보존한다
- HTML 을 답에 묶는 일은 쓰기 도구가 하지 않는다. 묶는 시점은 [`docs/features/chat/attachment/README.md`](../../chat/attachment/flow.md#결과물을-mcp-로-쓸-때) 가 갖는다
- 선택 인자 `title`, `description` 은 HTML 의 제목과 한 줄 설명이다. 보관할 때 "내 파일" 의 제목이 된다. HTML 이 아니면 쓰지 않고, 암호화를 쓸 수 없으면 제목만 버리고 파일은 쓴다

`source_url` 의 주소 검사와 SSRF 방어는 `ArtifactSourceFetcher` 와 `ArtifactSourceProperties` 가 갖는다.
허용 목록을 비워 두는 까닭, 검사한 IP 로 연결하는 까닭, 결과물 폴더의 경계로 Hermes 의 `HERMES_WRITE_SAFE_ROOT` 를 쓰지 않는 까닭은 [ADR-028](../../../../backend/docs/adr/ADR-028-결과물은-사용자의-대화-폴더에-mcp-도구로-쓴다.md) 이 갖는다.

### 파일 공간에 넣는 도구

`file_space_put` 은 에이전트가 만든 파일을 요청자의 "내 파일"(보관함)에 넣는다. 결정은 [ADR-20261119 / file-space-put](../../../adr/ADR-20261119-file-space-put.md), 기능은 [`workspace.md`](../../agent/workspace/flow.md) 의 "보관한 결과물" 이 갖는다.
인자는 `FileSpacePutArguments`, 경로 판정과 결과 문구는 `McpFileSpacePut` 이 갖는다.

- 인자는 `path`(필수), `title`, `description` 뿐이다. 대화와 사용자는 인자로 받지 않고 서명한 `_fos_ctx` 의 origin 실행에서 정한다
- `path` 가 그 대화의 결과물 폴더 경로로 시작하거나 상대 경로면 결과물 폴더의 파일이다. `/workspace/` 로 시작하면 origin 실행의 에이전트가 쓰는 실행 공간(`Agent.sandboxOwner()`)의 파일이다. 그 밖의 절대 경로는 찾지 못한 것으로 답한다. `/workspace/` 가 아닌 경로에서 찾지 못하면 실패 글에 실행 공간에서 만든 파일은 `/workspace/` 경로로 다시 부르라는 안내를 덧붙인다. 실행 공간의 파일 도구가 결과물 폴더 경로에 쓴 파일은 Control Plane 에 보이지 않기 때문이다
- 실행 공간은 Control Plane 이 읽기 전용으로 붙인 루트에서 링크를 따라가지 않고 읽는다. `mcp` 가 `workspace` 를 부르지 못해 `mcp.application.port.SandboxFiles` 를 `workspace` 가 구현한다
- 결과는 성공이면 `saved`, `already`, `title`, `link`, `message` 를 담은 글이다. 실패면 `isError` 이고 "파일 공간에 넣지 못했다" 로 시작해 까닭(`UNSUPPORTED_TYPE`, `TOO_LARGE`, `QUOTA_FULL`, `NOT_FOUND`, `UNAVAILABLE`)과 "사용자에게 넣었다고 말하지 않는다" 를 담고 끝 줄로 끝난다. 호스트 경로와 내부 번호는 결과와 로그에 담지 않는다
- 보관 자리가 차 있으면 10초까지 기다린다

### 파일 공간에서 찾는 도구

`file_space_search` 는 요청자의 "내 파일" 을 찾아 파일마다 제목, 설명, 종류, 넣은 날, 나온 대화의 제목, `/files?item=<번호>` 링크를 준다. 설계는 [workspace 설계](../../agent/workspace/design.md) 의 "`file_space_search` 도구(PR3a)" 가 갖는다.
인자는 `FileSpaceSearchArguments`, 찾기와 결과 문구는 `McpFileSpaceSearch` 가 갖는다.

- 인자는 `query`, `kind`(`image`, `document`, `table`), `from`, `to`(`YYYY-MM-DD`, 서비스 시간대, 양 끝 포함)이고 모두 선택이다. 찾는 범위는 "내 파일" 화면의 검색과 같다
- 최신순 20개와 `more` 를 준다. 파일 본문은 주지 않는다
- origin 실행의 에이전트가 요청자의 것이 아니면 `isError` 와 `NOT_ALLOWED` 다. 사진 첨부와 같은 판정이다
- 결과는 바깥 글로 감싸고 출처 판정의 내부 도구가 아니다. 제목과 설명이 웹에서 읽은 글일 수 있다
- 결과 문장은 내용을 `file_space_read` 에 link 를 넘겨 읽으라고 안내한다

### 파일 공간의 글을 읽는 도구

`file_space_read` 는 "내 파일" 링크(`/files?item=<번호>`, 서비스 주소가 붙은 꼴도 받는다)로 파일 하나의 글을 읽는다. 설계는 [file-space-read 설계](../../agent/file-space-read/design.md) 가 갖는다.
인자는 `FileSpaceReadArguments`, 링크 풀기와 쓸 수 있는 에이전트 판정과 결과의 크기 맞추기는 `McpFileSpaceRead`, 주인 확인과 글 풀기는 `VaultFileTexts` 가 갖는다.

- 인자는 `link`(필수)와 `offset`(선택, 0 이상 코드 포인트 자리)이다. 링크 꼴이 아니면 `INVALID_LINK` 결과이고, 칸이 틀리면 인자 오류다
- 글 형식(HTML 의 보이는 글, md, txt, csv, tsv, css)만 읽는다. UTF-8 이 아니면 CP949 로 푼다. 그림과 형식 표에 없는 옛 보관본은 `UNSUPPORTED_FORMAT` 에 제목과 설명만 준다
- PDF, 엑셀, 워드, 파워포인트는 서버가 풀지 않는다. 대화 첨부와 같은 자리에 하루짜리 사본을 놓고 `format` 과 `path` 를 준다. 파일 도구와 셸이 꺼진 에이전트는 `UNSUPPORTED_FORMAT`, 첨부의 크기 상한을 넘으면 `TOO_LARGE` 이고 파일을 놓지 않는다
- 결과는 메타 JSON 한 줄, `---` 줄, 파일 글이다. 본문은 한 번에 40,000자까지이고 Hermes 가 재는 결과 전체가 48,000자를 넘지 않게 줄 끝에서 자른다. 남으면 `next_offset` 을 준다
- 쓸 수 있는 에이전트는 찾기와 같은 판정이다. 아니면 `NOT_ALLOWED` 다. 지운 파일, 남의 파일, 없는 번호는 같은 `NOT_FOUND` 다
- 성공과 실패 결과를 모두 바깥 글로 감싸고 출처 판정의 내부 도구가 아니다. 이 도구를 부른 대화는 바깥 글을 읽은 대화가 된다
