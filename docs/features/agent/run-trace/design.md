# 실행 추적 기술 설계

스펙은 [`spec.md`](spec.md) 다. 이 설계는 PR1 부터 PR4 까지의 모듈 경계와 데이터 흐름을 정하고, 자세한 칸과 작업 순서는 PR1 만 정한다.
PR2 부터는 같은 경계를 쓰고, 그 PR 이 바꾸는 결정만 이 문서에서 고친다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | `HermesRunEventStream` 이 `tool.started` 와 `tool.completed` 를 `tool_call_id` 로 짝짓고 두 사건 `timestamp` 의 차이를 걸린 시간으로 넣는다. 화면에 흘리는 사건과 저장하는 사건이 같은 값을 받는다. 짝이 없으면 hook 의 `duration_ms` 를 쓰고(DECISION3), 둘 다 없으면 비운다. PR1 화면: 실행 트리는 빈 시간을 「모름」 으로 그리고, 시작 줄과 완료 줄을 `toolCallId` 로 짝짓는다 |
| REQ2 | plugin 의 `post_tool_call` 이 실패한 도구의 오류 종류와 오류 글을 보낸다. Control Plane 이 `ToolDetailRedactor.redactError` 로 가린 뒤 200자로 자르고, 실패 표시가 참인 그 도구의 `TOOL_COMPLETED` 줄에 `error_type` 과 `error_summary` 로 적는다. 플러그인 도구, 플러그인 호출 뒤 도구, 실행 기록에 내용을 남기지 않는 도구(`WithheldToolContent`)는 오류 글을 버리고 가린 까닭(플러그인 호출 뒤면 받은 글의 길이도)을 요약에 적는다. 오류 글이 없던 실패는 `[오류 글 없음]` 이다. 실행 기록을 보는 사람이 가려서 빈 것과 원래 없던 것을 구분하게 한다. 서버가 화면 도구를 거절했으면 `BrowserToolSites` 의 규칙 코드를 완료 줄을 만들 때 요약에 먼저 적고, plugin 기록은 도착 순서와 상관없이 그 요약을 덮지 않고 오류 종류와 인자만 채운다. 코드에는 화면 글, 값, 주소가 들지 않는다 |
| REQ3 | `ExecutionEventView` 가 `errorType` 과 `errorSummary` 를 `InternalValuePolicy` 가 허락할 때만 넣는다. `durationMs` 와 `failed` 는 지금처럼 모두에게 넣는다 |
| REQ4 | 일부 구현. plugin 이 `post_api_request` 의 성공한 호출을 `/internal/hermes/model-trace` 로 보내고 Control Plane 이 `MODEL_CALL` 사건 줄로 적는다. 실패한 호출, 보조 호출과 몇 칸은 [남은 일](#남은-일) 이다 |
| REQ5 | 구현됨. 받은 기록의 session 을 실행으로 푸는 규칙(아래 「session 을 실행으로 푼다」)이 내장 하위 에이전트를 등록한 실행으로 보낸다 |
| REQ6 | plugin 본문에 결과, 요청과 응답의 본문 칸을 두지 않는다. 인자는 실패한 기록에만 둔다(아래 "실패한 호출의 인자"). 오류 글과 인자는 Control Plane 이 가린 뒤에만 저장하고, 로그에는 실행에 붙인 실패 한 줄의 가린 값과 칸 이름, 개수만 남긴다 |
| REQ7 | hook 은 기록을 메모리 대기열에 넣고 바로 돌아간다. 데몬 스레드 하나가 모아 보내고, 실패하면 버린다. 빠진 기록은 `ModelRoundTrips` 가 턴마다 받은 순번의 빈자리와 종료 표식이 알린 응답 수로 찾고, 관리자 실행 상세의 노드에 보인다. 종료 표식이 없으면 마지막 호출 뒤가 빠졌는지 알 수 없어 표시하지 않는다 |
| REQ8 | 구현됨. `MODEL_CALL` 줄은 누구의 사건 목록에도 넣지 않고 노드의 `modelCalls` 로 따로 싣는다. `MEMBER` 에게는 그 칸과 `modelCallsMissing` 이 `null` 이고 조회도 하지 않는다 |
| REQ9 | 일부 구현. 화면이 노드의 `modelCalls` 를 도구 줄 사이에 끼우고 요약을 계산한다(아래 "모델 호출을 화면에 끼운다"). 「실패 N · 보조 N」 과 그 응답이 부른 도구 수는 기록이 없어 보이지 않는다 |
| REQ10 | `MODEL_CALL` 의 토큰은 실행 줄의 값에 더하지 않는다. 다만 성공한 루트 호출은 끝난 실행의 토큰과 금액을 정하는 근거로 쓴다([ADR-20261224 / cost-settlement](../../../../backend/docs/adr/ADR-20261224-cost-settlement.md)). 이 스펙보다 나중의 결정이고, 합계에 두 번 들어가지는 않는다 |
| REQ11 | 일부 구현. 모델 호출 기록은 대화를 지워도 남는다. 줄 수 상한은 [남은 일](#남은-일) 이다. 대화 삭제의 `clearDetailsOf` 가 PR1 부터 `error_summary` 도 비운다 |
| REQ12 | `ToolDetailRedactor` 가 플러그인 호출 뒤의 빈 내용에 길이 문구를 붙이지 않는다. PR1 화면: 실행 트리의 도구 줄이 실패 표시와 관리자용 오류 종류를 보인다 |
| REQ13 | PR2. 받는 쪽이 짝을 찾지 못한 도구 기록을 새 도구 줄로 적는다 |

## 책임과 경계

| 자리 | 책임 |
| --- | --- |
| `hermes/plugins/fos-ctx/run_trace.py` (새 파일) | hook 인자에서 숫자와 오류 글만 뽑아 기록을 만들고, 대기열과 보내는 스레드를 갖는다. profile 맥락이 있는 hook 안에서 토큰과 `state.db` 경로를 기록에 담는다. 보내는 스레드는 맥락을 물려받지 못해서다 |
| `mcp.presentation.RunTraceController` | 새 내부 경로 `/internal/hermes/run-trace`. MCP 토큰 인증과 본문 읽기만 한다. 다른 내부 경로(`SubagentSessionController`)와 같은 자리다 |
| `mcp.application.dto.RunTraceBatch` | 본문 검증과 기록마다 서명 확인. 실패한 기록만 버린다. 경로는 `AgentTokenAuthenticationFilter` 와 `ControlPlaneJwtFilter` 두 목록에 함께 더한다 |
| `orchestration.trace.application.RunTraceIntake` | session 을 실행으로 풀고, 그 실행의 가림 범위로 오류 글을 가린 뒤 기록 저장에 넘긴다. session 등록과 도는 실행을 아는 패키지가 `orchestration` 이라 여기 둔다 |
| `usage.execution.application.ToolTraceLedger` | 메모리의 짝짓기 장부. 같은 도구 호출의 사건 줄과 hook 기록이 어느 쪽이 먼저 와도 한 줄에 모이게 한다 |
| `usage.execution.application.ToolTraceWriter` | 장부를 보고 hook 기록을 완료 줄에 옮긴다. 실패 규칙과 이름 확인을 갖는다 |
| `usage.execution.application.ExecutionEventRecorder` | `TOOL_COMPLETED` 를 만들 때 기다리던 기록을 채운다. 사건을 저장하는 두 자리(`ChatRunEvents.store`, `ChildRunEvents.store`)가 저장 직후 `saved` 를 부른다 |
| `hermes.infra.client.HermesRunEventStream`, `ToolElapsed` | `tool_call_id` 와 `timestamp` 를 읽고 걸린 시간을 계산한다. 끝나기 전에 같은 번호가 다시 시작되면 그 번호의 시간을 비운다 |
| `hermes.application.dto.HermesRunEvent`, `runtime.application.dto.RunEvent` | `toolCallId` 칸을 더한다 |
| `runtime.domain.WithheldToolContent` | 실행 기록에 내용을 남기지 않는 도구의 이름(사진·OCR, 원고, Memory, 할 일). 사건 스트림과 오류 요약이 같은 목록을 쓴다 |
| `usage.tree` | 응답에 `errorType`, `errorSummary` 를 역할에 맞춰 넣고 짝짓기용 `toolCallId` 를 넣는다 |
| `web/src/components/execution` | 「모름」, 실패 표시, 관리자용 오류 종류와 요약, 호출 번호로 짝짓기 |

의존 방향은 `mcp → orchestration → usage → runtime` 이고 층 순서(`TopLevelPackageOrder`)를 그대로 따른다.
새 테이블과 새 서비스는 없다. Hermes core 는 고치지 않는다.

### session 을 실행으로 푼다

`EventToolGuard` 와 같은 순서다. 등록된 하위 에이전트 session(`hermes_session_binding`)이면 그 origin 실행이고, 아니면 서명한 루트 session 과 그 profile 로 **도구가 시작한 시각에 돌던** 실행이 하나일 때 그 실행이다(`RunningExecutionRepository.findRunningAt`).
도는 실행만 찾지 않는다. 대화의 turn 은 같은 루트 session 을 쓰므로, 실행이 끝난 직후 도착한 기록이 다음 turn 에 붙거나 사라진다. 시각은 1초의 시계 차이를 감안하고, turn 경계에 걸려 후보가 둘이면 버린다.
둘 이상이거나 없으면 버린다. 남의 실행에 붙이지 않는 것이 버리는 것보다 중요하다(ADR-032 와 같은 까닭).
PR1 은 등록된 하위 에이전트 session 의 기록과 `tool_call_id` 없는 기록(코드 실행 안의 호출)을 받기만 하고 버린다. 두 기록은 PR2 가 새 도구 줄로 쓴다.

### 짝짓기 장부

`ToolTraceLedger` 는 `(실행 번호, tool_call_id)` 를 열쇠로 두 표를 갖는다. 모든 메서드는 같은 잠금 안에서 돈다.

| 표 | 값 | 채우는 때 |
| --- | --- | --- |
| 기다리는 기록 | 가린 hook 기록 | 사건 줄이 아직 저장되지 않았을 때 hook 이 도착 |
| 저장된 줄 | `TOOL_COMPLETED` 의 사건 번호 | 사건 줄을 저장한 직후 |

| 순서 | 동작 |
| --- | --- |
| hook 이 먼저 | 기다리는 기록에 넣는다. `TOOL_COMPLETED` 를 만들 때 꺼내 칸을 채운다 |
| hook 이 만들기와 저장 사이 | 기다리는 기록에 넣는다. 저장 직후의 알림이 꺼내 그 줄을 고친다 |
| hook 이 나중 | 저장된 줄 표에서 사건 번호를 찾아 그 줄을 고친다 |

같은 실행에서 번호가 다시 쓰이면(llama.cpp 는 모든 호출에 같은 번호를 쓴다) 그 번호를 「모호함」 표에 두고 기록을 버린다. 옮길 때는 사건 줄과 도구 이름이 같은지 본다. 다만 Tool Search 의 `tool_call` 은 사건이 다리 이름을, hook 이 실제 이름을 보내 이름을 보지 않는다.
오류 종류와 요약은 사건의 실패 표시가 참인 줄에만 옮긴다. 사건의 `error` 와 hook 의 `status` 는 실패를 다르게 판정할 수 있고(guardrail 거절, 경고가 섞인 성공), 실패 표시가 없는 줄에 오류가 붙어 보이면 헷갈린다. plugin 은 `status` 가 `ok` 가 아닌 기록(`error`, `blocked`, `timeout`, `cancelled`)을 실패로 보낸다.
항목은 10분 뒤 버리고 표마다 5,000개를 넘으면 오래된 것부터 버린다. Control Plane 이 다시 뜨면 장부가 빈다. 그 사이 Hermes 실행은 계속 돌고 plugin 도 계속 보내지만, 사건 스트림이 끊겨 짝지을 완료 줄이 생기지 않으므로 PR1 에서는 기록이 장부에서 만료될 뿐이다. 늦게 온 기록을 새 줄로 쓰는 PR2 는 이 경우를 다시 본다.
DB 의 `uk_execution_event_seq` 와 실행마다 메모리에 있는 사건 번호를 건드리지 않으려고 PR1 은 새 줄을 넣지 않고 있는 줄을 고치기만 한다.

### PR2 부터의 경계

| PR | 같은 경계에 더하는 것 |
| --- | --- |
| PR1 화면 | PR1 의 운영 코드가 PR 크기 상한의 80% 를 넘어 화면을 따로 낸다. 실행 트리가 빈 시간을 「모름」 으로, 실패 줄을 「실패」 로 그리고, 관리자에게 오류 종류와 요약을 보인다. 시작 줄과 완료 줄은 응답의 `toolCallId` 로 짝짓는다. Control Plane 응답은 PR1 이 이미 준다 |
| PR2 | 실행의 사건 번호를 한 곳에서 내는 `ExecutionEventSequence` 를 `usage.execution.application` 에 두고 대화 turn, 맡긴 실행, 받는 쪽이 함께 쓴다. 짝을 못 찾은 기록은 사건 스트림이 끝날 때와 늦게 온 때 새 도구 줄로 적는다. 늦게 넣은 줄은 사건 번호가 시각 순서와 어긋나므로 화면은 시각으로 끼운다. 도는 동안 받은 줄은 `ChatRunEvents` 가 대화 스트림에 끝난 도구 사건으로 흘리고, 대화 스트림의 도구 사건에도 호출 번호를 더해 작업 과정 블록이 이름 순서가 아니라 번호로 짝짓게 한다 |
| PR3 | 성공한 호출의 기록은 [응답 시간 추이](../../admin/response-time-trends/design.md) 가 먼저 구현했다. 도구 기록과 다른 경로 `/internal/hermes/model-trace` 로 받아 `ModelTraceWriter` 가 `MODEL_CALL` 과 턴 종료 표식 `MODEL_TURN_END` 로 적는다. 도구 줄의 사건 번호와 겹치지 않는 음수 번호를 써 PR2 에 기대지 않는다 |
| PR4 | `ExecutionTreeService` 가 관리자에게만 `modelCalls` 를 싣고, 화면이 줄 끼우기와 노드 요약을 계산한다 |

### 모델 호출을 화면에 끼운다

- 모델 호출은 노드의 `events` 가 아니라 `modelCalls` 에 싣는다. `events` 는 대화의 작업 과정과 「자세히 보기」 도 읽어서, 거기 섞으면 대화 화면마다 다시 빼야 한다.
- 트리에 담긴 실행의 기록을 한 번에 읽는다(`ModelRoundTrips.sessionsOf`). 응답 시간 절과 같은 중복 제거를 거쳐 두 자리의 호출 수가 같다.
- 하위 에이전트의 이름은 같은 session 의 하위 에이전트 사건에서 찾고, 없으면 화면이 session 끝부분을 쓴다.
- 화면은 호출이 끝난 시각과 도구가 시작한 시각을 견줘 끼운다. 모델이 답을 끝낸 뒤 그 답이 부른 도구가 시작하기 때문이다. 도구 줄끼리의 차례는 바꾸지 않는다. 자식 실행의 노드는 지금처럼 모든 줄 뒤에 둔다.
- 요약의 도구 시간은 시간을 모르거나 끝나지 않은 도구를 「모름」 으로 센다. 같은 노드의 도구 줄도 모르는 시간을 0ms 대신 「모름」 으로 보인다.

### 남은 일

모델 호출에서 스펙 가운데 아직 없는 것이다.

| 요구 | 없는 것 | 할 일 |
| --- | --- | --- |
| REQ4, REQ9 | 실패한 호출과 보조 호출의 기록, 요약의 「실패 N · 보조 N」 | plugin 이 `api_request_error` 와 `post_auxiliary_call` 을 보내고, 금액 정산과 완전성 판정에서 이 줄을 뺀다 |
| REQ4, REQ9 | 첫 조각까지 시간, 실제 모델과 provider, 끝난 이유, 그 응답이 부른 도구 수 | `post_api_request` 의 값을 서명하는 칸에 더한다 |
| REQ11 | 실행마다 500줄 상한과 「여기부터 기록하지 않았다」 표시 | 성공한 루트 호출은 금액 정산의 근거라, 상한이 정산을 틀리게 하지 않는 방법을 먼저 정한다 |

도구 쪽은 PR1 화면의 실패 표시, 관리자용 오류 종류와 요약, `toolCallId` 짝짓기와 PR2 전체가 남았다.

## 인터페이스와 데이터

### plugin 에서 Control Plane 으로

주소, 인증, 본문의 칸, 서명할 글, 답의 계약은 [`hermes/plugins/fos-ctx/README.md`](../../../../hermes/plugins/fos-ctx/README.md) 의 「도구 기록을 보낸다」 가 원본이다. 주소는 `FOS_CTX_POLICY_URL` 에서 만들어 운영 값을 새로 두지 않고, 인증과 서명은 다른 내부 경로와 같은 MCP 토큰과 HMAC 이다(DECISION1). 여기에는 설계 판단만 적는다.

`error_type` 은 hook 이 준 값이다. 다만 Hermes 는 결과로 판정한 실패를 모두 `tool_error` 로 넘기므로, 그때는 plugin 이 결과의 오류 코드 칸만 읽어 바꾼다. 읽는 칸과 모양은 plugin README 가 갖는다. 결과의 다른 글은 보내지 않는다.
`error_message` 는 실패한 기록에만 넣고 plugin 이 가림 규칙의 입력 상한보다 한 글자 긴 65,537자까지 자른다(스펙 DECISION13). Control Plane 은 상한을 넘은 글을 `[긴 도구 내용 가림]` 으로 통째로 가린다. 앞부분만 잘라 가리면 잘린 끝의 비밀값 조각이 토큰 모양 검사를 피할 수 있어서다. 결과와 미들웨어 이력은 넣지 않는다. 인자는 실패한 기록에만 `arguments` 로 넣는다(아래 "실패한 호출의 인자").
Hermes 는 profile 여럿을 한 프로세스에서 돌린다(multiplex). 보내는 데몬 스레드는 profile 맥락을 물려받지 못해 토큰과 `state.db` 를 바로 읽지 못한다. 그래서 hook 이 토큰과 `state.db` 경로를 기록에 담고, 보내는 스레드는 토큰마다 묶어 보낸다. 루트 session 은 보내는 스레드가 담긴 경로의 `state.db` 에서 찾는다. hook 스레드는 sqlite 를 열지 않는다. 프로세스 번호가 바뀌면(fork) 스레드를 다시 띄운다.
기록 여럿을 한 요청에 묶을 때 오류 글과 인자의 UTF-8 합이 256KB 를 넘지 않게 나눈다. 프록시의 본문 상한에 걸려 묶음을 통째로 잃지 않게 한다. 기록 하나가 그보다 크면 그 기록만 한 요청으로 보낸다. 오류 글과 인자가 둘 다 상한까지 차면 한 요청이 256KB 를 넘을 수 있고, 프록시 상한에 걸리면 그 기록 하나만 잃는다. 원인을 보려는 기록이라 드문 큰 기록 하나를 잃는 것을 받아들이고, 인자를 더 짧게 잘라 가릴 수 있는 앞부분까지 잃는 쪽을 고르지 않았다.

### 실패한 호출의 인자

사용자 결정(2026-12-14)으로 실패한 도구 호출만 인자를 가린 값으로 남긴다. Hermes 내부 저장소를 열지 않고 우리 실행 기록과 로그만으로 원인을 보려는 것이다. 성공한 호출은 지금처럼 인자를 보내지 않는다.

- plugin 은 실패한 기록의 인자를 JSON 글로 `arguments` 에 담아 65,537자까지 보낸다(fos-ctx 1.32.0). 옛 plugin 의 기록에는 칸이 없고 Control Plane 은 비워 둔다.
- Control Plane 은 받을 때 `ToolDetailRedactor.redactFailedArguments` 로 가린다. 비밀 이름의 칸, 토큰 모양, UUID 식별자를 가리고, `PersonalDataPatterns` 의 개인 식별 값 형식(주민등록번호, 카드 번호, 나눠 쓴 계좌번호, 전화번호, 이메일)도 가린 뒤 2,000자로 자른다. 입력이 65,536자를 넘으면 통째로 가린다.
- 예약 작업 도구(`task_create`, `task_update`)는 지시문(`instruction`), 사용자의 글을 옮긴 인용(`request_quotes`), 할 일의 시작 글(`start_text`) 칸도 가린다. 암호화해 저장하는 글이라 원문을 두지 않고, 이름과 시각 같은 다른 칸은 남긴다. 중계 도구로 부른 때는 아래 규칙대로 인자를 통째로 가린다.
- 칸 이름은 다른 경로보다 넓게 본다. 이름에 `pass`, `pwd`, `secret`, `token`, `cookie`, `apikey`, `credential`, `비밀번호`, `암호`, `패스워드` 가 들어 있거나, 이름의 낱말 하나가 `pin`, `otp`, `pw`(뒤에 `code`, `number` 가 붙어도 된다)이면 값 길이와 상관없이 가린다. 헤더 객체 안의 `Set-Cookie`, `x-api-key` 도 여기 걸리고, 헤더를 이름 칸(`name`, `key`, `header`, `field`)과 값 칸(`value`, `val`, `content`)의 쌍이나 `[["Authorization", "값"]]` 같은 두 칸 배열로 보내면 이름이 이 규칙에 걸리는 쌍의 값을 가린다. 대시보드 plugin 의 `SECRET_ARGUMENT_NAMES` 에 든 이름은 모두 이 규칙에 걸린다. 원인을 보려는 기록이라 덜 가려 비밀이 남는 것보다 더 가려 단서를 잃는 편을 고른다. 승인 카드와 도구 내용의 가림은 이 규칙을 쓰지 않는다.
- 계좌번호와 카드 번호는 계속 가린다(사용자 결정). 이름에 `account`, `acct`, `계좌`, `card`, `카드` 가 든 칸은 값을 통째로 가린다. 붙여 쓴 계좌번호는 모양만으로 주문 번호와 구분할 수 없어, 자유 글 안에서는 `계좌`, `account`, `bank` 같은 낱말이나 은행 이름 뒤 10자 안(줄바꿈을 건너도 된다)에 오는 숫자열을 가린다. 칸 이름도 앞 낱말도 없이 붙여 쓴 계좌번호는 남는다.
- 주소 질의의 비밀 이름 값(`?access_token=…`)과 서명, 인가 코드, 세션 값(`sig`, `signature`, `code`, `sid`), 주소의 사용자 정보(`방식://사용자:값@`, 이메일 모양보다 먼저 가려 값에 한글이나 `$` 가 섞여도 앞부분이 남지 않는다), `curl -u` 와 `--user` 의 값, `curl -b` 와 `--cookie` 의 쿠키 값, `sshpass -p` 의 값, `docker login -p` 의 값, MySQL 계열 명령의 `-p` 에 붙여 쓴 값도 가린다. 띄어 쓰거나 `=` 로 붙인 `--password`, `--passwd`, `--token`, `--secret`, `--api-key` 옵션과, 끝 낱말이 `password`, `token`, `secret`, `key` 인 합성 옵션(`--client-secret`, `--db-password`, `--secret-key`)의 값도 가린다.
- 문자열 칸의 값이 JSON 으로 읽히면(두 번 인코딩한 글 포함) 다시 읽어 같은 규칙으로 가린다. JSON 이 아닌 글에서는 이름 붙은 값을 찾되, 값이 여는 중괄호나 대괄호면 그 안의 이름을 따로 보고, 따옴표 값은 안을 다시 본다. 이름 뒤에서 줄을 넘지 않아 들여쓴 YAML 의 안쪽 줄도 본다. 셸 명령에 든 JSON 본문(`curl -d '{…}'`)의 중첩된 비밀 칸이 여기 걸린다.
- 가리기는 인자 길이에 비례하는 시간 안에 끝나야 한다. 받는 쪽이 바로 부르므로 오래 걸리면 기록을 받는 스레드가 묶인다. 그래서 이름 붙은 값의 이름은 글자 덩어리의 맨 앞에서 시작하는 128자까지만 이름으로 보고(밑줄이나 숫자로 시작하는 `_authToken`, `1password` 도 그 접두까지 이름으로 본다), 이메일 도메인은 63자 라벨 11개까지만 읽고, 명령 옵션은 같은 명령 이름 뒤 1,000자 안에서만 찾는다. 이때 따옴표 안의 글(200자까지)은 한 덩어리로 건너뛰어, `curl 'https://h/?a=1&b=2' -u 사용자:값` 처럼 주소 질의의 `&` 뒤에 온 옵션도 같은 명령으로 본다. 따옴표 덩어리가 안쪽 명령 치환(`"$(curl -u 값 …)"`)을 바깥 명령의 앞부분으로 읽어도 명령 이름이 나오는 자리마다 따로 찾으므로 안쪽 값과 바깥 값을 함께 가린다. 인자는 JSON 으로 다시 쓴 글이라 줄바꿈과 탭이 `\n`, `\t`, `\r` 두 글자가 되므로, 그 바로 뒤도 명령 이름의 시작으로 보고, 명령과 옵션, 옵션과 값 사이의 `\t`, `\r` 도 빈칸으로 본다(`echo hi\nmysql -p값`, `mysql\t-p값`). 원문이 역슬래시와 `n` 이었던 글도 시작으로 읽어 더 가린다. 공백 없는 한글 덩어리처럼 긴 글이 와도 1초 안에 끝나는지 테스트가 본다. 그래도 정규식이 스택을 넘기면 기록 수신을 실패시키지 않고 인자 전체를 `[읽지 못한 도구 인자 가림]` 으로 바꾼다.
- 아래 꼴은 가리지 않고 남는다. 모양만으로 비밀인지 알 수 없거나, 찾으려면 다른 값까지 많이 가려야 한다.
  - `password: abc def` 처럼 비밀 이름 뒤 값이 공백으로 이어진 구절의 뒷부분, 비밀 이름 다음 줄에 쓴 값, `echo 사용자:값 | chpasswd` 의 값
  - 다섯 겹 넘게 인코딩한 JSON 글의 안쪽 칸. 다시 읽는 깊이 상한(4)을 넘는다
  - 하이픈 없이 붙여 쓴 13자리 주민등록번호
  - 칸 이름도 앞 낱말도 없이 붙여 쓴 계좌번호
  - 128자보다 긴 이름이 붙은 값
  - 사용자 이름을 비운 주소의 사용자 정보(`방식://:값@`)
  - 이름과 값 쌍에서 값 칸이 `value`, `val`, `content` 가 아닌 쌍(`{"name":"Authorization","data":"…"}`)의 값, 세 칸 이상 배열(`["Set-Cookie", "값", "x"]`)의 값
  - 라벨이 11개를 넘는 이메일 주소의 뒷부분
  - 도메인 라벨 하나가 64자 이상인 이메일 주소. 라벨 길이 상한(63)을 넘어 주소로 읽지 않는다
  - 앞 낱말이 7개 이상이거나 낱말 하나가 32자를 넘는 비밀 옵션(`--a-b-c-d-e-f-g-token`)의 값. 옵션 이름은 앞 낱말 6개, 낱말마다 32자까지만 본다
  - 명령 치환이 두 겹인 따옴표(`curl "$(echo "$(curl -u a:안쪽 y)")" -u a:바깥 z`) 뒤 같은 명령의 바깥 옵션 값. 안쪽 값은 가리지만, 바깥 명령에서 보면 겹친 따옴표가 짝을 이루지 않아 옵션까지 같은 명령으로 읽지 못한다
  - 줄을 넘는 명령의 옵션 값. 따옴표 안에 줄바꿈이 든 인자 뒤의 옵션, 역슬래시로 줄을 이어 다음 줄에서 시작하는 옵션(`curl x \` 다음 줄의 `-u a:값`)이 여기 든다. 다시 쓴 `\n` 에서 명령이 끝난 것으로 본다
  - 짝 없는 따옴표 뒤의 `&`, `|`, `;` 너머에 온 같은 명령의 옵션 값(`curl -H "X: a&b -u a:값 z`). 짝 없는 따옴표는 한 글자로 읽어 그 뒤 `&` 에서 명령이 끝난 것으로 본다
- 플러그인 호출 뒤의 일반 도구와 선언을 찾은 플러그인 도구는 통째로 가리지 않고 같은 규칙을 건다. 오류 글은 지금처럼 가린 까닭만 남긴다.
- 플러그인이 `secret_arguments` 를 선언한 도구는 다른 규칙보다 먼저 모든 값을 `[가림]` 으로 바꾸고 객체의 칸 이름과 배열의 모양만 남긴다. 모델이 모양을 틀려 실패한 인자에서는 이름으로 비밀을 찾을 수 없어서다. 쓰기 도구의 작업 기록도 같은 규칙을 쓴다. 문자열 안의 JSON 은 읽지 않고 그 글을 통째로 가린다. 칸 이름에 숫자가 네 개 넘게 있으면 그 이름도 가리고, JSON 객체나 배열로 읽지 못한 인자는 통째로 가린다([ADR-20261225 / plugin-secret-arguments](../../../../connectors/docs/adr/ADR-20261225-plugin-secret-arguments.md)).
- **플러그인 도구의 선언을 찾지 못하면 인자를 통째로 `[선언을 찾지 못한 도구의 인자 가림]` 으로 바꾼다.** 카탈로그를 읽지 못했을 때, 카탈로그에 그 도구가 없을 때, 도구 정책을 선언하지 않는 플러그인일 때다. 붙은 플러그인의 도구와, Control Plane 밖의 모든 MCP 도구(`mcp__` 로 시작하고 `mcp__fos_assistant__` 가 아닌 이름)를 플러그인 도구로 본다. 중계 도구 `tool_call` 의 이름으로 온 실패도 안쪽 도구를 확인하지 못했으므로 통째로 가린다. 이 도구들의 오류 글도 받은 값을 되풀이할 수 있어 가린 까닭만 남긴다.
- 실행 기록에 내용을 남기지 않는 도구(`WithheldToolContent`)는 인자 대신 `[기록하지 않는 도구의 인자 가림]` 과 맨 바깥 칸의 이름만 남긴다. 값과 안쪽 칸은 남기지 않는다. 이름은 그 도구의 입력 스키마에 있는 것만 적고 나머지는 "모르는 칸 2개" 처럼 센다. 도구를 찾지 못하면 이름을 하나도 적지 않는다. 비서가 모양을 틀려 이름 자리에 온 값도 남기지 않으려는 것이다. 거절할 때 결과에 `code` 를 주는 도구는 그 값이 `error_type` 에 남는다(`follow_up_propose` 의 `source_too_long`). 글로만 거절하는 도구(`memory_forget`)는 어느 칸이 틀렸는지 남지 않는다. 브라우저 도구의 인자에는 입력한 로그인 값과 간편인증 본인 정보가 들어 있고, 기억, 지식, 프로필, 보고, 질문, 결제 도구의 인자에는 사람에 관한 사실과 주문 내역이 들어 있다. 칸 이름이나 형식으로는 가릴 수 없다.
- 실행에 붙인 실패는 Control Plane 표준 출력 로그에 WARN 한 줄(`도구 호출이 실패했다 executionId=… tool=… errorType=… arguments=… error=…`)로 남긴다. 값은 저장하는 것과 같은 가린 값이고, 여러 줄 오류 글의 줄바꿈은 공백으로 바꿔 한 줄을 지킨다.

### 저장

`execution_event` 에 칸 셋을 더한다(마이그레이션 `V20261105074444__execution_event_tool_trace.sql`). 이 마이그레이션은 기준 스냅샷으로 합쳐 지워 git 이력에만 있다([ADR-20261216 / migration-baseline](../../../../backend/docs/adr/ADR-20261216-migration-baseline.md)).

| 칸 | 값 |
| --- | --- |
| `tool_call_id VARCHAR(128) NULL` | 도구 사건의 `tool_call_id`. PR2 가 짝을 다시 찾을 때 쓴다 |
| `error_type VARCHAR(64) NULL` | plugin 이 보낸 오류 종류. 스펙 DECISION17 대로 받은 값을 바꾸지 않고, 칸 길이인 64자로만 자른다 |
| `error_summary VARCHAR(255) NULL` | 가린 뒤 200자로 자른 오류 글. 오류 글을 남기지 않는 도구는 가린 까닭을 적는다. 대화를 지우면 비운다 |

실패한 인자는 `failed_arguments TEXT NULL` 에 둔다(마이그레이션 `V20261206142837__execution_failed_arguments.sql`). `detail`(500자)은 도구 결과의 미리보기와 관리자 화면 규칙(ADR-038)을 이미 갖고 있고 인자를 보기에 짧아, 칸을 늘리지 않고 따로 둔다. 실패 표시가 참이고 막힌 줄이 아닌 완료 줄에만 적고, 응답에는 넣지 않는 운영 조회용이다. 대화를 지우면 비운다. 이 마이그레이션은 기준 스냅샷으로 합쳐 지워 git 이력에만 있다([ADR-20261216 / migration-baseline](../../../../backend/docs/adr/ADR-20261216-migration-baseline.md)).

색인은 더하지 않는다. PR1 은 장부의 사건 번호로 줄을 고치고 `tool_call_id` 로 찾지 않는다.
원본 스키마는 [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 「execution_event」 다.

### 응답

`ExecutionEventView` 에 `errorType`, `errorSummary`, `toolCallId` 를 더한다. 앞의 둘은 `InternalValuePolicy` 를 따르므로 관리자는 관리자 실행 상세뿐 아니라 자기 대화의 「자세히 보기」 에서도 본다([관리자 영역의 정한 규칙](../../platform/users/README.md#정한-규칙) 과 같은 규칙). `toolCallId` 는 Hermes 가 붙인 불투명한 번호라 모두에게 넣고, 화면이 같은 이름의 병렬 도구를 바른 짝으로 묶는 데만 쓴다.
대화 스트림(`ChatEvent.tool`)은 바꾸지 않는다. 대화의 작업 과정은 지금처럼 걸린 시간과 실패만 그린다. 같은 이름의 병렬 도구가 순서를 바꿔 끝나면 작업 과정 블록의 시간이 서로 바뀌어 보일 수 있다. 대화 스트림에 호출 번호를 더하는 일은 PR2 가 한다.

## 실패와 일관성

- hook 은 대기열(1,000개)에 넣고 바로 돌아간다. 가득 차면 버리고 버린 수만 센다. 보내는 스레드는 0.5초 모아 한 번에 보내고 제한 시간은 3초, 다시 보내지 않는다. 실패는 종류(`HTTP 404`, `URLError`)만 로그에 남긴다.
- 운영은 plugin 을 먼저 올린다(`hermes/docs/code-architecture.md`). 그 사이 옛 Control Plane 은 404 를 돌려주고 plugin 은 기록을 버린다. 실행에는 영향이 없다.
- Control Plane 은 기록 하나의 저장 실패를 그 기록에서 멈추고 실행 기록과 대화를 건드리지 않는다.
- 걸린 시간은 사건 시각 차이를 먼저 쓴다. 줄을 고칠 때 `duration_ms` 는 비어 있을 때만 채운다. 사건 시각 차이에는 `pre_tool_call` 의 Control Plane 판정 왕복이 들어가고, hook 의 `duration_ms` 는 판정 뒤 도구 실행만 잰다. 화면의 시간은 사용자가 기다린 시간에 가까운 앞의 값이다.
- 이미 저장된 줄은 바꾸는 칸만 쓰는 질의(`ExecutionEventRepository.recordToolTrace`)로 고친다. 엔티티를 통째로 저장하면 그 사이 대화 삭제가 비운 `detail` 을 다시 쓰기 때문이다.
- 알려진 한계: 같은 루트 session 에 `finishedAt` 이 빈 채 끝난 실행 줄이 남으면 후보가 둘이 되어 그 session 의 기록을 버린다. 호출 번호를 다시 쓰는 모델에서 hook 이 순서를 바꿔 도착하면 첫 완료 줄에 다른 호출의 기록이 붙을 수 있다. 둘 다 버리거나 드물게 틀리는 쪽이고 남의 실행으로 새지는 않는다.
- 대화를 지운 직후 늦게 온 기록이 오류 요약을 다시 쓸 수 있다. 장부의 10분 만료 안에서만 생기고, 요약은 이미 가린 값이다.
- 오류 글의 UUID 번호표는 사건 스트림의 번호표와 따로 매긴다. 같은 UUID 가 도구 내용과 오류 요약에서 다른 번호로 보일 수 있지만, 원문은 어느 쪽에도 남지 않는다.
- 플러그인 호출 여부는 도구가 시작한 시각(`ended_at - duration_ms`)으로 실행 트리 전체의 플러그인 정책 기록에서 확인한다. 사건 스트림이 쓰는 `ExecutionConnectorCalls.calledBefore` 와 같다. 조회가 실패하면 오류 글을 버린다.

## 검증 전략

| 대상 | 경계와 환경 |
| --- | --- |
| REQ1 | `HermesRunEventStreamTest` 에 v0.23.2 모양(`duration` 0, `tool_call_id`, `timestamp`)을 흘려 1.2초가 나오는지. PR1 화면: 웹 단위 테스트로 빈 시간이 「모름」 인지 |
| REQ2, REQ6 | `ToolDetailRedactorTest` 의 오류 글 가림과 200자 경계, 실패한 인자의 개인 식별 값 가림과 2,000자 경계. `RunTraceIntakeTest` 로 플러그인 도구와 플러그인 호출 뒤의 실패한 인자, 기록하지 않는 도구, 성공한 기록. `RunTraceIntakeTest` 로 실행 풀기와 플러그인 범위. `RunTraceEndpointTest`(실제 HTTP, H2)로 비밀값과 UUID 가 든 오류 글이 가려져 저장되고, 표식 글이 저장값과 로그에 없는지, 끝난 직후 온 기록이 다음 turn 에 붙지 않는지 |
| REQ3 | `ExecutionTreeServiceTest` 로 `MEMBER` 응답의 두 칸이 `null` 인지 |
| REQ7 | plugin 단위 테스트로 hook 이 보내기를 기다리지 않는지, 5초 늦는 서버와 500 에서도 hook 이 바로 돌아오는지 |
| REQ7, REQ8, REQ9 | `ExecutionTreeServiceTest` 로 호출이 붙는 노드와 차례, 하위 에이전트 이름, 빠진 기록 판정, `MEMBER` 응답의 빈 칸. `UsageControllerTest` 로 `MEMBER` 응답 글에 왕복 수치가 없는지. 웹 단위 테스트 `model-calls.test.ts` 로 끼우기와 요약, 브라우저 테스트 `execution-tree.spec.ts` 로 관리자 화면 |
| REQ12 | `ToolDetailRedactorTest` 의 빈 내용. PR1 화면: 웹 단위 테스트로 실패 줄에 오류 종류가 관리자에게만 보이는지 |
| 장부 | `ToolTraceLedgerTest` 로 세 도착 순서와 만료 |
| 배포 뒤 | 실제 실행 하나에서 도구 시간과 실패 도구의 오류 요약이 관리자 실행 상세에 보이는지(PR 본문의 후속 검증) |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | plugin 기록을 받는 인증 | 기존 내부 경로와 같은 MCP 토큰 인증과 HMAC 서명 | 작성자 | 하위 에이전트 등록, 도구 판정과 같은 신뢰 경계라 새 비밀값과 운영 값이 필요 없다 |
| DECISION2 | PR1 의 저장 방식 | 새 사건 줄을 넣지 않고 `TOOL_COMPLETED` 줄을 고친다. 순서는 메모리 장부가 맞춘다 | 작성자 | hook 은 사건 스트림과 다른 스레드로 와서, 새 줄을 넣으면 실행마다 메모리에 있는 사건 번호와 겹친다. 사건 번호를 한 곳에서 내는 일은 새 줄이 꼭 필요한 PR2 가 한다 |
| DECISION3 | 걸린 시간의 우선순위 | 사건 시각 차이를 먼저, hook 값을 다음으로 쓴다 | 작성자 | 스펙 DECISION5. 도는 동안 흘린 값과 저장값이 같아야 한다 |
| DECISION4 | 오류 글을 가리는 때 | 받을 때 가린다. 범위는 그 실행의 붙은 플러그인과 트리의 정책 기록으로 다시 만든다 | 작성자 | 가림 규칙은 `ToolDetailRedactor` 한 곳이 갖는다(ADR-047). 원문을 장부에 들고 있지 않는다 |
| DECISION5 | 받는 서비스의 자리 | `orchestration` 에 둔다 | 작성자 | session 등록과 도는 실행으로 실행을 푸는 규칙이 이미 `orchestration`(`EventToolGuard`)에 있다 |
| DECISION6 | 기록을 붙일 실행을 고르는 때 | 도구가 시작한 시각에 돌던 실행 하나 | 작성자 | 도는 실행만 찾으면 끝난 직후 도착한 기록을 잃거나 같은 대화의 다음 turn 에 붙인다(독립 검토). 후보가 둘이면 버려 남의 실행에 붙이지 않는다 |
| DECISION7 | 오류를 옮길 줄 | 사건의 실패 표시가 참인 완료 줄만 | 작성자 | hook 과 사건은 실패를 다르게 판정할 수 있다. 화면이 실패 표시와 오류 종류를 함께 보이므로 둘이 어긋나지 않게 한다 |
| DECISION8 | 실행 트리의 시작·완료 짝짓기 | 응답에 `toolCallId` 를 넣고 화면이 그것으로 짝짓는다. 없으면 지금처럼 이름 순서 | 작성자 | 걸린 시간이 실제 값으로 바뀌면 같은 이름의 병렬 도구가 바뀐 짝으로 보이는 것이 드러난다 |

장기 결정은 남기지 않는다. 플러그인 내부 경로 계약은 [`hermes/plugins/fos-ctx/README.md`](../../../../hermes/plugins/fos-ctx/README.md) 가 원본이고, 이 경로는 기존 계약과 같은 모양을 더한 것이다.
