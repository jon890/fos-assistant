# 큰 작업 카드 기술 설계

[비서의 작업 상태 관리](../../agent/agent-work-loop/design.md) 적용 시 아래의 기존 규칙보다 이 절을 먼저 따른다. 로그인 만료는 끝 상태다. 그 결과를 기다리는 줄은 최초 만료 줄을 원인으로 기록하고 시작하지 않는다. 만료가 마지막 줄을 닫았을 때만 자동 결과 답을 생략한다. 성공이 섞이면 일부 끝남, 성공 없이 실패가 섞이면 실패, 그 밖에는 시간 지남으로 표시한다.

스펙은 [`spec.md`](spec.md)(확인 2026-12-04, 코디네이터가 사용자 위임으로 확인)다. 아래 "PR 나눔" 의 PR1-1(하위 작업 저장과 차례 정하기), PR1-2(멈춤과 이어 가기, 그만두기), PR1-3(결과 답과 카드 응답), PR1-4(알림 줄 없애기와 웹 일 카드), PR1-5(일을 만들고 고치는 서비스), PR1-6(켜기), PR2-1(결과 보고의 검사와 가림, 저장, 일 이름, 카드 응답의 보고와 머리 값, 조작 수), PR2-1b(조작 목적과 줄 읽기 API), PR2-2(큰 작업 카드 화면), PR2-3(결과 보기 화면), PR3(브라우저 차례), PR4(비서의 먼저 로그인)를 모두 구현했다.

2026-12-05 에 사용자가 로그인과 브라우저 차례의 결정을 다시 정했다(스펙 DECISION22, DECISION26, DECISION28, DECISION33 부터 DECISION36). 로그인은 비서가 맡기기 전에 먼저 받고, 브라우저 차례는 5분에 넘어가되 로그인 탭은 10분까지 남는다. 이 개정이 닿는 곳은 아래 "브라우저 차례(PR3)", "비서의 먼저 로그인(PR4)", "PR 나눔" 의 "2026-12-05 개정의 영향" 이다.

같은 날 사용자가 맡긴 일 카드 시안을 확인했다(스펙 REQ11 부터 REQ13, DECISION37 부터 DECISION58). 카드는 맡은 에이전트가 남긴 결과 보고로 무엇을 바꿨는지를 그린다. 이 개정이 닿는 곳은 아래 "맡은 에이전트의 결과 보고(PR2)" 와 "PR 나눔" 의 PR2 줄이다.

2026-12-07 에 사용자가 로그인 뒤 구매 흐름을 맡긴 일 카드 한 장으로 그린 시안을 확인했다(스펙 REQ14, DECISION59 부터 DECISION61). 이 개정이 닿는 곳은 아래 "플러그인 카드 기다림과 단계 보기(2026-12-07)" 와 "PR 나눔" 의 "2026-12-07 개정의 영향" 이다. 구매에만 걸리는 값(상품 카드의 상태별 기다림, 담당이 고르는 길, 다시 찾기 API)은 [쇼핑 구매 설계](../../connectors/purchase-flow/design.md) 의 "PR6 카드 한 장(서버)" 가 갖는다.

지금은 맡긴 실행 하나가 카드 하나이고, 맡긴 실행이 끝날 때마다 비서 대화의 자동 turn 이 결과를 받는다. 이 설계는 그 사이에 **일**(카드 하나)과 **하위 작업**(줄 하나)을 Control Plane 이 저장하는 단위로 넣는다. 맡긴 실행은 하위 작업의 한 번 실행이 되고, 하위 작업은 사람 손이나 브라우저 차례를 기다린 뒤 같은 Hermes session 으로 다시 실행된다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | (PR1) 비서가 MCP 도구 `agent_delegate_steps` 한 번으로 일 하나의 하위 작업 목록과 `after`(앞 하위 작업)를 넘긴다. 하나만 맡기는 `agent_delegate` 와 `/` 스킬 맡기기도 하위 작업이 하나인 일을 만든다. 독립된 일은 도구를 따로 부른다. 8개 상한은 도구가 거절하고 거절 글이 더 크게 묶으라고 안내한다. 나누는 판단은 도구 설명과 품질 묶음 문항으로 본다. 아래 "맡기는 도구" |
| REQ2 | (PR1 서버, PR2 화면) 카드가 생기는 때는 카드 조회가 정한다. 하위 작업이 둘 이상인 일은 저장한 즉시 카드다. 하나인 일은 지금 조건(30초, 승인, 넘기기) 그대로다. 줄 목록과 줄 상태는 카드 응답의 `subtasks` 이고 PR2 가 그린다. 아래 "카드 응답" |
| REQ3 | (PR1) 사용자마다 하위 작업에 딸린 도는 실행(하위 작업 자신과 손자)이 4개 아래일 때만 차례 대기 줄을 시작한다. 순서는 다시 줄 선 것 먼저, 그다음 맡긴 순서다. 사람 손과 브라우저를 기다리는 하위 작업은 `RUNNING` 이 아니라 세지 않는다. 사용자 실행 한도를 5로 올리고, 손자도 4자리에 세며 대화 한 자리를 남기는 판정을 받게 해 대화 자리를 지킨다. 한도나 Hermes 가 바빠 시작하지 못하면 실패가 아니라 다시 줄을 선다. 아래 "차례 정하기" |
| REQ4 | (PR1) 앞 하위 작업이 모두 `SUCCEEDED` 가 된 줄만 시작 후보다. 시작할 때 Control Plane 이 앞 하위 작업의 결과를 `<external-data>` 로 감싸 지시 뒤에 붙인다. 비서를 부르지 않는다. 아래 "앞 결과 넘기기" |
| REQ5 | (PR1) 실행이 끝날 때 사람 손을 기다리는 것이 남았으면 하위 작업을 `PAUSED` 로 둔다. 넘기기를 닫거나, 다시 로그인하거나, 승인한 실행이 끝나면 Control Plane 이 같은 session 으로 다시 실행한다. 대화에 메시지를 남기지 않는다. 카드 상태는 줄 상태로 계산한다. 아래 "멈춤과 조용한 이어 가기", "카드 응답" |
| REQ6 | (PR1 결과 답, PR2 줄 결과) 일의 모든 하위 작업이 끝 상태가 되면 한 번만 마무리하고, `SUCCEEDED` 가 하나라도 있으면 그 일만 담은 자동 turn 하나를 연다. 알림 줄은 남기지 않는다. 맡긴 답이 기다리는 시간 안에 모두 끝나면 맡긴 답이 받는다. 줄의 결과는 PR2 의 결과 읽기 API 로 연다. 아래 "일 하나의 결과 답" |
| REQ7 | (PR1 처리, PR2 단추) 줄 그만두기와 카드 머리 그만두기 API. 대화로 고치는 것은 `agent_delegate_steps` 의 `replaces` 가 그 하위 작업을 새 지시로 같은 자리에서 다시 하게 한다(스펙 DECISION32). 어느 입구로 그만둬도 넘기기와 승인 정리를 같은 port 로 한다. 아래 "그만두기" |
| REQ8 | (PR3) 사용자마다 브라우저 차례 줄 하나를 Control Plane 메모리에 두고, 브라우저를 쓰는 플러그인 호출의 판정과 Control Plane 브라우저 도구가 차례를 청한다. 하위 작업은 차례가 아니면 멈췄다가 차례가 오면 이어 가고, 그 밖의 실행은 짧게 기다리는 도구를 되풀이해 그 답 안에서 기다린다. 로그인을 기다리며 쥔 차례는 5분에 놓고, 로그인 탭이 열린 동안은 차례를 받은 쪽도 기다린다. 사람의 원격 화면은 줄 밖이다. 아래 "브라우저 차례(PR3)" |
| REQ9 | (PR2) 웹이 카드 응답으로 센다. "맡긴 일 N건" 은 진행 중과 확인 필요 카드 수, "확인할 일 N건" 은 확인 필요인 줄 수에 카드에 딸리지 않은 것을 더한다 |
| REQ10 | (PR4) 비서가 맡기기 전에 플러그인이나 브라우저 도구로 사이트를 한 번 읽고 로그인이 필요한지 판단한다(도구 설명과 작업 지식). 로그인 화면이면 지금처럼 그 답에 로그인 카드가 뜬다. 비서 답의 넘기기가 닫히면 Control Plane 이 사용자 메시지를 남기지 않는 이어 가는 turn 을 같은 session 으로 열고, 그 답은 로그인 카드가 있던 답에 이어 보인다. 아래 "비서의 먼저 로그인(PR4)" |
| REQ11 | (PR2-1 서버, PR2-3 화면) 맡은 에이전트가 MCP 도구 `agent_report` 로 남긴 마지막 보고를 하위 작업 줄에 암호화해 두고, 카드 응답의 줄마다 보고와 일의 머리 값(일 이름, 맡긴 시각, 일부 끝남)을 준다. 웹은 보고로만 그린다. 아래 "맡은 에이전트의 결과 보고(PR2)" |
| REQ12 | (PR2-1, PR2-1b, PR2-3) 보고는 끝낼 때와 멈출 때 부르게 지시하고, 서버는 조작 기록에서 칸을 만들지 않는다. 작업 과정은 줄의 실행 사건을 읽는 API 로 펼치고, Control Plane 브라우저 도구의 선택 인자 `purpose` 를 줄 문구로 쓴다. 비밀값과 개인 식별 값은 모델 표시와 서버 가림의 두 겹으로 전후 값을 지운다 |
| REQ13 | (PR2-2, PR2-3) 여러 줄 카드는 줄을 접고 펼친 줄에 REQ11 부품을 다시 쓴다. 일 이름은 `agent_delegate_steps` 의 `title` 이다 |
| REQ14 | (구매 PR6 서버, 구매 PR7 웹) `agent_report` 의 선택 칸 `steps` 가 참인 보고를 웹이 단계 줄로 그리고, 줄의 기다림 카드를 지금 단계 안에 둔다. 하위 작업이 띄운 플러그인 고르기 카드는 `SubtaskWaits` 의 기다림이고, 시간이 지난 기다림은 새 값 `timedOut` 으로 하위 작업을 `PAUSED` 에 둔 채 줄 상태 "시간 지남" 이 된다(REQ5, REQ9 개정). 아래 "플러그인 카드 기다림과 단계 보기(2026-12-07)" |

## 책임과 경계

| 모듈 | 이번에 갖는 것 |
| --- | --- |
| `orchestration` | 하위 작업 줄의 저장과 상태 전이. 일 만들기(`agent_delegate`, `agent_delegate_steps`, `/` 스킬 맡기기), 차례 정하기와 시작, 앞 결과 넘기기, 실행이 끝난 뒤의 전이, 다시 실행하기, 그만두기, 일의 마무리, 일의 결과를 자동 turn 에 내는 결과 출처(`AutoTurnResultSource` 구현). 넘기기와 승인은 모르고 아래 port `SubtaskWaits` 로 묻는다 |
| `connector` | port `SubtaskWaits` 의 구현. 하위 작업 실행의 남은 기다림(넘기기, 승인) 조회, 다시 실행할 입력 글 만들기, 그만둔 하위 작업의 넘기기 닫기와 승인 거절. 넘기기가 닫히거나, 다시 로그인하거나, 승인 줄이 끝나면 `orchestration` 의 다시 실행을 부른다. 카드 조회(`DelegatedTaskCards`)가 일 카드를 만들고, 일 카드 조립은 새 클래스로 나눈다(지금 427줄) |
| `usage.execution` | 실행 줄의 `subtask_id` 칸. 사용자 실행 한도 값을 5로 올리고, 하위 작업 안의 위임(손자)이 대화 한 자리를 남기는 판정 종류를 더한다 |
| `chat.nextturn` | 자동 turn 을 여는 자리(`DelegationWakeService`). 일 하나의 결과는 다른 결과와 섞지 않고 혼자 한 turn 으로 연다. 위임 결과 직접 조회는 `subtask_id` 가 빈 줄만 본다 |
| `chat.delivery` | 결과 전달 묶음(`result_delivery`)에 `work_id` 를 적는다. 일의 묶음은 알림 줄을 만들지 않는다. 자동 turn 을 열 수 없는 일은 실행 없는 `FAILED` 묶음으로 남긴다 |
| `mcp` | 도구 정의와 인자 검사. `McpToolService` 가 500줄이라 맡기기 도구는 새 클래스로 나눈다. `approval_resume` 은 부른 실행이 하위 작업이면 그 하위 작업의 승인 줄만 고른다 |
| `browser`(PR3) | 사용자마다의 브라우저 차례 줄(`BrowserTurns`). 차례를 쥔 쪽은 뜻을 모르는 열쇠 글로만 받고, 차례를 넘기면 Spring 사건을 낸다. 로그인 잠금(`BrowserLoginHold`)이 남은 동안은 받은 차례를 쓰지 못한 것으로 본다 |
| `chat`, `connector`(PR4) | 비서 답의 넘기기가 닫힌 뒤 사용자 메시지 없이 이어 가는 turn(지금 읽기 전용 대화의 `HandoffLoginContinuation` 을 넓힌다)과, 그 답을 앞 답에 이어 보이는 표시 |
| `mcp`(PR2-1, PR2-1b) | `agent_report` 도구의 인자 검사와 부른 실행이 하위 작업 자신인지 확인(PR2-1), Control Plane 브라우저 도구의 `purpose` 인자(PR2-1b). 저장은 `orchestration` 에 맡긴다 |
| `orchestration`(PR2-1) | 하위 작업의 마지막 보고를 가리고 암호화해 저장하기, `agent_delegate_steps` 의 `title` 저장 |
| `connector`(PR2-1, PR2-1b) | 카드 응답에 줄마다 보고, 조작 수, 일의 머리 값을 넣기(PR2-1)와 줄의 결과와 작업 과정 읽기 API(PR2-1b) |
| `web` | PR1 의 마지막 단계가 카드 파서에 `workId` 와 `anchorMessageId` 를 받고, 일 카드의 그만두기를 새 경로로 부르고, 결과 다시 전달 단추를 카드에 둔다. PR2 가 큰 작업 카드와 줄, 셈, 결과 보기를 그린다 |
| `hermes` | 바뀌지 않는다. 도구 판정의 막는 글과 MCP 도구는 Control Plane 이 정한다 |

**의존 방향은 지금 층 순서(`TopLevelPackageOrder`) 그대로다.** 순서는 아래에서 `browser`, `usage`, `chat`, `orchestration`, `mcp`, `connector` 다.

| 거꾸로 써야 하는 것 | 방법 |
| --- | --- |
| `chat` 이 일의 결과를 읽는다 | `chat` 의 port `AutoTurnResultSource` 를 `orchestration` 이 구현한다. 지금 `NativeDelegationResultSource` 와 같다 |
| `orchestration` 이 넘기기와 승인을 묻고 정리한다 | `orchestration` 에 port `SubtaskWaits` 를 두고 `connector` 가 구현한다. 하위 작업을 그만두거나 다시 하는 모든 입구(카드 API, `agent_stop`, `replaces`, 맡긴 답 중지)가 이 port 로 넘기기와 승인을 정리한다 |
| `browser` 가 차례를 넘긴 것을 `orchestration` 이 안다 | `browser` 가 Spring 사건 `BrowserTurnGranted(userId, holderKey)` 를 내고 `orchestration` 이 듣는다 |

`connector` 는 `orchestration` 위라 넘기기와 승인이 끝날 때 다시 실행(`SubtaskResume`)을 바로 부른다.

**Control Plane 은 비서가 정한 순서만 지킨다.** 무엇을 몇 개로 나누고 누구에게 맡기고 무엇이 앞인지는 비서가 도구 인자로 정한다. Control Plane 은 그 목록을 저장해 차례와 앞 결과만 다룬다. 실패한 하위 작업을 다시 시도하거나, 순서를 바꾸거나, 에이전트를 고르지 않는다. 이 범위는 [ADR-20261204 / agent-boundary](../../../adr/ADR-20261204-agent-boundary.md) 의 "Control Plane 은 workflow engine 이 되지 않는다" 를 부분 대체한다(아래 "결정").

## 인터페이스와 데이터

### 하위 작업 줄

새 테이블 `delegated_subtask` 하나에 하위 작업 하나가 한 줄이다(DECISION1). 일(카드)의 값은 같은 일의 줄마다 적는다. 일의 줄 수는 8개 안팎이고 일마다 1:N, 실행 기록과 수명이 달라 [테이블을 추가하는 기준](../../../../backend/docs/data-schema.md#테이블을-추가하는-기준)에 든다.

| 칸 | 뜻 |
| --- | --- |
| `id` | 하위 작업 번호 |
| `work_id` | 일 번호. 그 일의 첫 줄 `id` 이고 같은 트랜잭션에서 적는다. API 와 카드가 쓰는 일의 번호다 |
| `seq` | 일 안의 순번. 첫 줄은 저장한 직후 `work_id` 를 적으므로 `(work_id, seq)` 는 유일 제약이 아니라 색인이다. 같은 요청의 중복은 `create_key` 가 막는다 |
| `create_key` | 만든 요청의 키와 순번. 유일하다. 도구 호출이면 위임 키, `/` 스킬이면 질문 메시지다. 같은 요청이 다시 오면 같은 일을 돌려준다 |
| `user_id`, `conversation_id` | 일의 주인과 대화 |
| `origin_execution_id`, `question_message_id` | 맡긴 답의 실행. `/` 스킬 맡기기는 실행이 비고 사람이 보낸 질문 메시지를 적는다. 카드 자리와 첫 실행을 질문에 연결하는 일(`executionQuestions.link`)이 쓴다 |
| `agent_id` | 맡은 에이전트. 시작할 때마다 `requireStartable` 로 다시 확인한다 |
| `name_text`, `task_text`, `text_key_id` | 줄 이름과 지시. 모델이 쓴 글이라 사용자 데이터 key 로 암호화한다([ADR-20261008 / data-encryption](../../../../backend/docs/adr/ADR-20261008-data-encryption.md)). AAD 는 `delegated_subtask:<id>:<칸>:user:<user_id>` 다 |
| `depends_on` | 앞 하위 작업의 `id` 목록(JSON 배열). 같은 일 안만 가리킨다 |
| `status` | 아래 "하위 작업의 상태" |
| `queued_at`, `resumed_at` | 줄 선 시각과 다시 줄 선 시각. 차례는 `resumed_at` 이 있는 줄 먼저, 그다음 `queued_at` 순이다. `replaces` 로 다시 하는 줄은 `queued_at` 을 새로 적고, 그 앞의 실행은 옛 지시의 것이라 이어 가기의 기준으로 보지 않는다 |
| `paused_at` | `PAUSED` 나 `BROWSER_WAIT` 가 된 시각. 카드와 브라우저 줄을 다시 세우는 순서에 쓴다. 다시 실행할 입력은 이 시각이 아니라 마지막 실행이 만든 기다림으로 만든다 |
| `current_execution_id`, `result_execution_id` | 지금(마지막) 실행과 결과로 쓰는 실행 |
| `runtime_session_id`, `correlation_session_id` | 이 하위 작업이 쓰는 Hermes session 두 칸. `RunSession` 의 두 칸과 같은 뜻이다. 처음 실행 때 같은 새 값으로 정하고, 압축으로 보낼 session 이 바뀌면 앞 칸만 바꾼다. 뒤 칸은 MCP 호출의 서명한 루트 session 으로 부모 실행을 찾는 값이라 바꾸지 않는다([ADR-031](../../../../backend/docs/adr/ADR-031-mcp-호출의-부모-실행은-profile-플러그인이-서명한-루트-session-으로-찾는다.md)) |
| `work_stopped_at` | 카드 머리 그만두기나 맡긴 답의 중지로 일 전체를 그만둔 시각. 같은 일의 모든 줄에 조건부 update 한 번으로 적는다. 있으면 결과 답이 없다 |
| `work_finished_at` | 일의 모든 줄이 끝 상태가 되어 마무리한 시각. 같은 일의 모든 줄에 `work_finished_at is null` 조건부 update 한 번으로 적는다. 바꾼 쪽만 마무리한다 |
| `created_at`, `updated_at`, `ended_at` | |

색인은 차례 조회용 `(user_id, status, resumed_at, queued_at)`, 카드 조회용 `(conversation_id, work_id)`, 일 조회용 `(work_id, seq)` 다. 외래 키는 두지 않는다. 지우는 길은 대화와 사용자 정리에 더하고 [지울 때](../../../../backend/docs/data-schema.md#지울-때) 의 분류 검사에 넣는다. 운영 조회 권한은 처음부터 `name_text`, `task_text` 를 뺀다(운영 저장소가 갖는다).

함께 더하는 칸은 둘이다.

| 칸 | 뜻 |
| --- | --- |
| `agent_execution.subtask_id` | 그 실행이 어느 하위 작업의 것인지. 하위 작업의 실행과 그 아래에서 맡긴 실행(손자)에 모두 적는다. 시작할 때 적고 바꾸지 않는다. 색인이 있다 |
| `result_delivery.work_id` | 그 전달 묶음이 어느 일의 결과 답인지. 일이 아닌 묶음은 비어 있다. 색인이 있다 |

하위 작업의 실행 줄도 지금처럼 `delegation_key` 를 채운다. 키는 64자리 16진수만 받으므로 `subtask:<id>:<그 시도를 시작한 시각>` 의 SHA-256 이다. 시작한 시각은 줄을 `RUNNING` 으로 바꾼 `updated_at` 이라 시도마다 다르고, 실행 줄을 적기 전에 서버가 내려가도 다음 시도의 키가 겹치지 않는다. `agent_status`, `agent_stop`, 실행 기록 화면, 카드의 진행 한 줄이 지금 조회를 그대로 쓴다. 대신 루트당 위임 한도(`TOO_MANY_CHILDREN`)를 셀 때는 하위 작업 자신의 실행 줄을 빼고, 손자는 같은 `subtask_id` 안에서 센다.

### 하위 작업의 상태

저장하는 상태는 아래 여덟 가지다. 화면의 줄 상태(스펙의 "하위 작업 줄의 상태" 표)는 이 값과 `SubtaskWaits` 의 답으로 카드 조회가 계산한다.

```mermaid
---
config:
  look: handDrawn
---
stateDiagram-v2
    [*] --> WAITING: 일을 저장함
    WAITING --> RUNNING: 앞 하위 작업이 모두 SUCCEEDED, 4자리 안, 서버 자리 얻음
    RUNNING --> WAITING: 사용자 한도나 Hermes 가 바빠 시작 못 함(앞에 다시 줄 섬)
    RUNNING --> WAITING: 실행 중 사람이 기다림을 먼저 끝냄(앞에 다시 줄 섬)
    RUNNING --> SUCCEEDED: 실행이 끝나고 기다릴 것이 없음
    RUNNING --> PAUSED: 실행이 끝났는데 사람 손을 기다림
    RUNNING --> BROWSER_WAIT: 브라우저 차례 때문에 멈춤(PR3)
    RUNNING --> FAILED: 실행 실패
    PAUSED --> WAITING: 기다림이 모두 끝남
    RUNNING --> WAITING: 사람의 고침(옛 실행이 멈춘 뒤 시작)
    PAUSED --> WAITING: 사람의 고침
    SUCCEEDED --> WAITING: 사람의 고침, 고친 줄의 뒤 줄
    FAILED --> WAITING: 사람의 고침, 고친 줄의 뒤 줄
    SKIPPED --> WAITING: 고친 줄의 뒤 줄
    BROWSER_WAIT --> WAITING: 브라우저 차례가 옴(PR3)
    WAITING --> SKIPPED: 앞 하위 작업이 FAILED 나 SKIPPED
    WAITING --> STOPPED: 그만두기, 앞 하위 작업이 STOPPED
    RUNNING --> STOPPED: 그만두기
    PAUSED --> STOPPED: 그만두기, 넘기기를 그만할래요로 닫음
    BROWSER_WAIT --> STOPPED: 그만두기
    SUCCEEDED --> [*]
    FAILED --> [*]
    SKIPPED --> [*]
    STOPPED --> [*]
```

| 줄 상태(화면) | 계산 |
| --- | --- |
| 진행 중 | `RUNNING`. `PAUSED` 인데 남은 기다림이 승인한 실행(`EXECUTING`)뿐인 것도 진행 중이다 |
| 차례 대기 | `WAITING` 이고 앞 하위 작업이 모두 `SUCCEEDED` |
| 앞 작업 대기 | `WAITING` 이고 끝나지 않은 앞 하위 작업이 있다. 앞 하위 작업이 `FAILED`, `SKIPPED`, `STOPPED` 인 `WAITING` 줄은 전이가 바로 바꾸므로 생기지 않는다. 사건을 놓쳐 남았으면 훑기 전까지 그 앞 하위 작업에 맞춰 못 함이나 그만둠으로 보인다. 2026-12-07 개정: 로그인 카드의 "그만할래요" 로 그만둔 앞 하위 작업(`continue_dependents` 가 참인 `STOPPED`)은 끝난 앞 작업으로 보아, 뒤 줄은 그만둠으로 바뀌지 않고 차례 대기가 되어 시작한다([대화 안 로그인 설계](../../browser/in-chat-login/design.md) 의 "PR8 로그인에서 기다리던 작업만 그만두기") |
| 브라우저 대기 | `BROWSER_WAIT`. 앞에 선 수는 차례 줄에서 읽는다(PR3) |
| 시간 지남(2026-12-07) | `PAUSED` 이고 사람 손을 기다리는 것은 없는데 시간 지남 기다림(`timedOut`)이 있다. 아래 "플러그인 카드 기다림과 단계 보기(2026-12-07)" |
| 확인 필요 | `PAUSED` 이고 사람 손을 기다리는 것이 있다. 열린 넘기기, `PENDING` 승인, 주인이 확인하지 않은 `UNKNOWN` 승인, 수명 안의 열린 플러그인 고르기 카드와 구매 승인 카드(2026-12-07), 하위 작업의 실행(자신과 손자) 가운데 열린 질문이다. 질문은 [맡은 에이전트의 질문 카드 설계](../delegated-ask/design.md) 의 "멈춤과 이어 가기" 가 더한다 |
| 끝남, 실패, 못 함, 그만둠 | `SUCCEEDED`, `FAILED`, `SKIPPED`, `STOPPED` |

끝 상태는 사람의 고침(`replaces`, 스펙 DECISION32)으로만 다시 `WAITING` 이 된다. 이 전이는 지금 상태 하나가 아니라 `STOPPED` 가 아닌 줄을 조건으로 건다. 그만둔 줄은 고치지 않는다. 그 밖의 모든 전이는 `where id = ? and status = ?` 조건부 update 다(rule-68). 한 사용자의 전이와 차례 고르기는 사용자마다의 JVM 잠금 안에서 하고, Hermes 를 부르거나 결과를 기다리는 일은 잠금 밖에서 한다. 서버 한 대 전제는 사용자 실행 한도([ADR-069](../../../adr/ADR-069-사용자별-동시-실행-한도는-열린-turn-과-도는-실행을-합쳐-사용자-잠금-하나-안에서-센다.md))와 같다.

**일의 마무리는 어느 전이에서든 한 번이다.** 하위 작업을 끝 상태로 바꾼 쪽(실행 끝, 차례 정하기의 `SKIPPED`, 그만두기)은 같은 잠금 안에서 그 일의 모든 줄이 끝 상태인지 보고, 그렇다면 `work_finished_at` 조건부 update 를 한다. 1분 훑기도 모든 줄이 끝 상태인데 `work_finished_at` 이 빈 일을 마무리한다.

### 맡기는 도구

| 도구 | 받는 것 | 하는 일 |
| --- | --- | --- |
| `agent_delegate`(지금 것) | `agent_code`, `task` | 하위 작업이 하나인 일을 만든다. 돌려주는 값에 `work_id`, `subtask_id`, 상태를 더한다. 시작했으면 `execution_id` 도 준다 |
| `agent_delegate_steps`(새것) | `steps`(1~8개, 각각 `key`, `name`, `agent_code`, `task`, `after`, 선택 `replaces`), 선택으로 `work_id` | 일 하나를 만든다. `work_id` 가 있으면 그 일에 더한다. `replaces` 가 있는 단계는 새 줄을 더하지 않고 그 하위 작업을 새 지시로 같은 자리에서 다시 하고, 그 뒤에 이어지는 하위 작업도 끝났어도 함께 다시 한다(스펙 DECISION32). 다시 하는 줄은 줄 선 시각을 새로 적어 그 앞의 실행을 옛 지시의 것으로 보고, 결과 답에는 새 결과만 쓰인다 |
| `agent_status`(지금 것) | `execution_id` 나 `work_id`, 또는 아무것도 없이 | `work_id` 면 줄마다 번호, 이름, 상태, 끝난 줄의 결과 앞부분을 준다. 인자가 없으면 이 대화에서 마무리하지 않은 일과 그 줄 목록을 준다. 뒤 turn 의 비서가 고칠 일의 번호를 여기서 얻는다 |
| `agent_stop`(지금 것) | `execution_id` 나 `subtask_id` | `subtask_id` 면 그 하위 작업과 그 뒤에 이어지는 하위 작업을 그만둔다 |

- 사람의 turn 과 결과 답 자동 turn 의 루트 실행, `/` 스킬 맡기기는 처음부터 일을 만든다. 예약 작업 turn, 예약 작업의 스킬, 아침 브리핑이 맡긴 실행은 질문을 올릴 때 부모 없는 일이 된다(DECISION14). 손자는 부모의 `subtask_id` 를 물려받아 같은 줄로 보인다(스펙 DECISION18)
- 검사는 지금 순서(대화, 에이전트)에 더해 `key` 가 겹치지 않는지, `after` 가 같은 요청의 `key` 나 같은 일의 그만둠이 아닌 하위 작업만 가리키는지, 순환이 없는지, 그만둠이 아닌 줄이 8개를 넘지 않는지 본다. 하나라도 어기면 아무것도 저장하지 않고 고칠 방법을 담은 글로 거절한다. 8개를 넘으면 "하위 작업을 더 크게 묶어 다시 나눈다" 이다
- `work_id`, `replaces`, `subtask_id` 와 `after` 의 하위 작업 번호는 요청자의 같은 대화의 일만 받는다. 다른 사용자나 다른 대화의 번호는 없는 번호와 같은 답이다(rule-49). 줄 결과 API 와 그만두기 API 도 같다
- 하위 작업의 실행이나 그 아래 실행이 `agent_delegate_steps` 를 부르면 거절하고 "하위 작업 안에서는 `agent_delegate` 로 맡긴다" 고 안내한다. 하위 작업 안의 `agent_delegate` 는 손자 위임이다
- 뒤에 더한 줄의 `origin_execution_id` 와 `question_message_id` 는 그 일의 첫 줄 값을 그대로 쓴다. 카드 자리와 실행의 부모가 바뀌지 않는다
- `work_id` 에 더하기는 `work_finished_at` 이 빈 일만 받는다. 마무리한 일은 새 일로 맡기라고 거절한다(스펙 DECISION21). `replaces` 의 다시 하기와 더하기는 한 사용자 잠금, 한 트랜잭션이라 그 사이 일이 마무리되는 경합이 없다. 다시 줄 선 줄은 옛 넘기기와 승인을 정리하고 옛 실행이 멈출 때까지 시작하지 않는다. 같은 고침 요청이 다시 오면 고친 줄의 `edit_keys`(고친 요청의 키 목록)로 알아보고 다시 줄 세우지 않는다
- 루트당 위임 한도, 서버 전체 위임 한도, 사용자 실행 한도로 거절하지 않는다. 저장한 뒤 차례를 기다린다(스펙 DECISION23)
- 도구 설명은 스펙 DECISION4, DECISION6 의 기준(결과가 하나로 모이는 일이 일 하나, 따로 보면 되는 일은 도구를 따로 부른다)과 `after` 쓰는 법을 담는다. 맡길 에이전트가 하나여도 따로 할 부분들의 결과를 합치는 일은 `agent_delegate_steps` 로 나누고, `agent_delegate` 는 나눌 부분이 없는 일 하나에 쓴다. 대화 지시문의 "맡길 수 있는 에이전트" 구역도 같은 기준을 담아, 사용자가 에이전트 이름을 말하며 맡기라고 한 일도 이 기준으로 도구를 고른다(2026-12-07 품질 묶음에서 이름을 말한 합치는 일이 `agent_delegate` 하나로 맡겨져 고쳤다)

**`/` 스킬 맡기기**(`SkillDelegations`)는 지금 자리가 없으면 `USER_BUSY` 로 거절하지만, 바꾼 뒤에는 하위 작업 하나인 일을 저장하고 줄을 선다. 질문 메시지를 `question_message_id` 와 `create_key` 에 적고, 실행은 지금처럼 부모 없는 실행(`DelegationRuns.runUnparented`)으로 시작한다. 첫 실행이 생기면 지금처럼 그 실행을 질문에 연결한다. 응답의 실행 번호는 시작한 뒤에만 있다.

**맡긴 답 안의 기다림**([ADR-20261121 / delegate-wait](../../../../backend/docs/adr/ADR-20261121-delegate-wait.md))은 일 단위로 바뀐다. `DelegationWaiter` 가 그 일의 모든 하위 작업이 끝 상태가 되거나, 어느 하나가 `PAUSED` 나 `BROWSER_WAIT` 가 되거나, 남은 예산을 다 쓸 때까지 기다린다. 맡은 에이전트 가운데 맡긴 답과 같은 profile 이 있으면 지금처럼 기다리지 않는다(`sameProfile`, 같은 profile 의 MCP 호출이 하나씩 나가기 때문이다). 모두 끝났으면 도구 응답이 하위 작업마다의 결과를 주고 일을 마무리하며 결과를 전했다고 적는다. 그러면 자동 turn 이 열리지 않는다(스펙 DECISION25). 사람 손이나 브라우저 차례를 기다리면 도구 응답의 `waiting_for` 가 무엇을 기다리는지(카드 제목과 맡은 에이전트가 카드에 쓴 글, `SubtaskWaits.waitingOn`) 주고, 비서는 사용자가 무엇을 하면 이어지는지 알린다.

### 차례 정하기

`SubtaskScheduler`(이름은 plan 이 정한다)가 사용자마다 차례를 정한다. 부르는 때는 일을 저장한 뒤, 하위 작업의 실행이 끝난 뒤(`DelegationFinished`), 다시 실행을 청한 뒤, 그만둔 뒤, 대화 turn 과 자동 turn 이 닫힌 뒤(사용자 자리가 빈다), 그리고 1분마다의 훑기와 기동 직후다.

1. 사용자 잠금을 잡는다. 그 사용자의 `subtask_id` 가 있는 `RUNNING` 실행 줄(하위 작업 자신과 손자)과 아직 실행 줄이 없는 `RUNNING` 하위 작업을 더한 수가 `assistant.delegation.max-running-subtasks`(4) 이상이면 끝낸다
2. 그 사용자의 `WAITING` 줄을 `resumed_at` 이 있는 것 먼저, 그다음 `queued_at` 순으로 읽는다. 앞 하위 작업이 끝나지 않은 줄은 건너뛴다. 뒤 줄을 `SKIPPED` 나 `STOPPED` 로 바꾸는 일은 실패와 그만두기 전이가 같은 잠금 안에서 바로 한다. 여기서는 그 전이가 놓친 줄(앞 하위 작업이 `FAILED`, `SKIPPED`, `STOPPED` 인 `WAITING` 줄)을 같은 규칙으로 바꾸고 넘어간다. 1분 훑기도 같은 정리를 4자리와 상관없이 한다
3. 고른 줄을 `RUNNING` 으로 바꾸고 서버 전체 자리(`DelegationRuns.tryAcquire`)를 얻는다. 못 얻으면 `WAITING` 으로 되돌리고 끝낸다
4. 자리가 남으면 2로 돌아간다. 잠금을 놓은 뒤 고른 줄마다 가상 스레드에서 실행을 시작한다(`ChildExecutionRunner`, 부모는 `origin_execution_id`, session 은 줄의 두 칸)

시작한 스레드 안에서 사용자 한도 판정(`UserExecutionLimiter.admit`)이 실행 줄을 만들기 전에 돈다. 거절되면 그 스레드가 줄을 `WAITING`(`resumed_at` 적음)으로 되돌린다. 실행이 Hermes 의 동시 실행 상한으로 `HERMES_BUSY` 로 끝나도 실패로 보지 않고 같게 되돌린다. 되돌린 스레드는 차례 정하기를 다시 부르지 않는다. 다음 실행 끝이나 1분 훑기가 부른다. 그래서 바쁜 동안 같은 줄을 쉬지 않고 다시 시작하지 않는다.

**사용자 실행 한도는 4에서 5로 올린다**(스펙 DECISION5). 판정 계산은 그대로다. 하위 작업 4개와 대화 한 자리가 함께 들어간다.

| 실행 | 한도 판정 |
| --- | --- |
| 하위 작업의 실행 | 지금 위임 자식과 같다(`CHILD`, 쥔 자리가 5보다 작다). 4자리 셈이 손자까지 세므로 하위 작업 쪽 실행은 함께 4를 넘지 않고, 대화 자리 하나가 남는다 |
| 하위 작업 안의 위임(손자) | 지금 `BACKGROUND_CHILD` 판정을 다시 쓴다. 만든 뒤에도 `max(1, background-reserve)` 자리가 남아야 한다. 허용 판정은 차례 정하기와 같은 사용자 잠금 아래에서 4자리 셈(실행 줄이 아직 없는 `RUNNING` 하위 작업 포함)을 함께 본다. 따로 보면 그 사이 하위 작업 시작과 겹쳐 5자리가 찬다. 4자리 셈에 들고, 4자리가 찼거나 판정에 닿으면 지금처럼 `BUSY` 로 거절된다. 손자는 하위 작업이 아니라 줄을 서지 않는다 |
| 그 밖 | 지금 그대로다. 자동 turn 이나 다른 대화가 그 자리를 먼저 쓰면 사람 turn 은 지금처럼 `USER_BUSY` 다(스펙 DECISION23) |

한도를 5로 올리면 일이 아닌 위임과 백그라운드 실행도 한 사용자 안에서 한 자리 더 쓸 수 있다. Hermes listener 의 동시 실행 상한이 모든 사용자의 한도 합보다 작으면 `HERMES_BUSY` 가 늘어난다. 위 되돌리기가 하위 작업을 지키지만, 운영 값이 맞는지는 PR1 배포 전에 운영 저장소의 값으로 확인한다.

2026-12-04 에 확인한 결과는 아래와 같고 값을 바꾸지 않아도 된다. listener 의 동시 실행 상한은 32, 실행 스레드는 64 다. 사용자 4명이 한도 5를 모두 써도 20이고, 서버 전체 위임 한도는 16이라 둘 다 32 안이다. 측정한 최근 7일의 429 는 0건, 최근 14일의 동시 실행 최대는 5였다. 서버 전체 위임 한도를 32 가까이 올리면 listener 의 동시 실행 상한과 실행 스레드 수를 함께 올려야 한다.

### 앞 결과 넘기기

하위 작업을 처음 시작할 때 요청자가 소유한 비공개 에이전트에게만 대화에 보낸 문서 참조를 붙인다. 대화와 같은 순번과 보관 기한을 쓰며 사진과 전송 전 문서는 제외한다. 같은 세션을 이어 갈 때는 다시 붙이지 않는다.

시작할 때의 입력은 `task_text` 와, 앞 하위 작업마다 이름과 결과다. 결과는 `result_execution_id` 실행의 `output_text`(`ExecutionOutputs.open`)이고, 그 실행이 끝난 뒤 끝난 손자의 답이 있으면 함께 넣는다. 앞 결과는 다른 에이전트가 외부 글을 읽어 쓴 것이라 `ExternalData` 로 감싸고, 하나마다 `assistant.delegation.step-input-max-chars` 에서 자르고 잘렸다고 적는다. 이 입력은 저장하지 않고 시작할 때마다 만든다.

### 멈춤과 조용한 이어 가기

**실행이 끝나면** 같은 사용자 잠금 안에서 그 하위 작업을 옮긴다. `current_execution_id` 가 끝난 실행이고 `RUNNING` 인 줄만 옮긴다. 그 하위 작업의 손자가 아직 돌면 기다렸다가 마지막 손자가 끝날 때 옮긴다. 기다림은 `SubtaskWaits.of(executionId)` 로 묻는다. 그 실행과 그 아래 실행이 만든 넘기기와 승인 줄이고, 아직 남은 것과 이미 끝난 것을 함께 준다. 실행이 끝나기 전에 사람이 로그인이나 승인을 먼저 마쳐도 그 줄은 이 실행이 만든 끝난 기다림으로 남으므로 놓치지 않는다.

| 끝난 실행 | 하위 작업 |
| --- | --- |
| `SUCCEEDED` 이고 남은 기다림이 있다(열린 넘기기, `PENDING`, `EXECUTING`, `WAITING`, 확인하지 않은 `UNKNOWN` 승인) | `PAUSED`. 그 실행의 답은 결과로 쓰지 않는다 |
| `SUCCEEDED` 이고 이 실행에서 브라우저 차례 때문에 막힌 뒤 브라우저 호출이 통과한 적이 없다(PR3) | `BROWSER_WAIT` |
| `SUCCEEDED` 이고 남은 기다림은 없는데, 이 실행이 만든 기다림 가운데 사람이나 Control Plane 이 끝낸 것이 있다(사람이 닫은 넘기기, 다시 로그인, 끝난 승인) | `WAITING`(`resumed_at` 적음). 그 실행은 끝난 결과를 모르므로 바로 다시 실행한다 |
| `SUCCEEDED` 이고 기다림과 이어 갈 일이 없으며 이번 실행이 마지막 보고에 `achieved: false` 를 남겼다 | `FAILED`. 뒤에 이어지는 줄은 못 함으로 끝난다 |
| `SUCCEEDED` 이고 위 조건에 들지 않는다 | `SUCCEEDED`, `result_execution_id` 는 그 실행. 같은 플러그인의 다음 호출이 닫은 넘기기(`PLUGIN_SUCCEEDED`, `SUPERSEDED`)는 그 실행 안에서 이어 간 것이라 다시 실행하지 않는다 |
| `FAILED` 이고 오류가 `HERMES_BUSY` | `WAITING`(`resumed_at` 적음) |
| `FAILED` | `FAILED`. 같은 잠금 안에서 그 뒤에 이어지는 끝나지 않은 하위 작업을 모두 `SKIPPED` 로 바꾸고 일의 마무리를 본다. 4자리가 차 있어도 일이 끝난다 |
| `CANCELLED` | `STOPPED`. 그만두기가 먼저 바꿨으면 이미 `STOPPED` 다 |

**손자의 질문.** 하위 작업 안에서 맡긴 실행(손자)이 질문으로 멈춘 뒤 사람이 답하면, 다음 시도는 하위 작업 자신이 아니라 그 손자 session 으로 손자 에이전트를 돌린다(손자 이어 가기). 손자 이어 가기가 `SUCCEEDED` 나 Hermes 바쁨이 아닌 `FAILED` 로 끝나면 하위 작업을 끝내지 않고 `WAITING` 으로 다시 줄 세우고, 다음 시도에서 하위 작업 자신이 그 결과를 받는다. 자신의 실행이 `SUCCEEDED` 인데 답을 받고 아직 이어 가지 않은 손자 질문이 있어도 `WAITING` 이다. 손자 이어 가기는 자기 실행(기준 실행)으로 세지 않는다. 대상 고르기와 입력, 전이의 자세한 규칙은 [맡은 에이전트의 질문 카드 설계](../delegated-ask/design.md) 의 "손자의 질문" 이 갖는다.

넘기기 알림은 도구 결과를 바꾸는 hook 안에서 실행이 끝나기 전에 오고, 승인 줄은 판정 때 생기므로 실행이 끝날 때 이미 있다.

기다림은 그 하위 작업의 모든 실행(`subtask_id`)이 만든 줄로 본다. 앞 실행이 남긴 `WAITING` 승인을 다음 실행이 `approval_resume` 으로 이어 가도 그 결과를 놓치지 않는다. 한 기다림의 결과를 한 번만 넘기려고, 입력이 되는 끝난 기다림은 기준 실행(하위 작업 자신의 실행 가운데 마지막 `SUCCEEDED`)이 시작한 뒤에 끝난 것만이다. Hermes 가 바빠 실패한 시도는 기준이 아니다. 끝난 시각은 줄 종류마다 아래 칸이다.

| 줄 | 끝난 시각 |
| --- | --- |
| 넘기기 | `handoff_closed_at` |
| 실행한 승인(`SUCCEEDED`, `FAILED`, `UNKNOWN`) | `executed_at`. 확인한 `UNKNOWN` 은 `acknowledged_at` |
| 거절, 만료 | `decided_at` |
| 이어 갈 수 있게 된 `WAITING` 승인 | 비서 단계면 다시 멈출 때마다 바뀌는 `executed_at`, 그 밖은 `handoff_closed_at` |
| 답한 질문 | `ask_answered_at`. 질문은 `connector` 의 기다림이 아니라 `orchestration` 의 `DelegatedAsks` 가 합친다 |

이어 간 실행이 `approval_resume` 으로 `WAITING` 승인을 풀지 못하고 끝나면(사람이 브라우저를 쥐고 있는 등) 그 승인은 기준 실행 전의 것이라 다시 넘기지 않고, 하위 작업은 사람 손을 기다리는 것으로 보아 `PAUSED` 로 둔다. 같은 글로 실행을 되풀이하지 않는다. 수명이 승인을 끝내거나 사람이 다시 닫으면 이어 간다. 승인 줄에 붙은 넘기기(결제 등)를 사람이 마치면 승인 결과와 함께 그 넘기기의 끝 글도 넘긴다. 수명이 끝나 실패한 승인은 넘기기가 열린 채 남아도 사람을 기다리는 것으로 보지 않고 실패 결과로 이어 간다.

**다시 실행을 청하는 곳**은 `orchestration` 의 `SubtaskResume`(이름은 plan 이 정한다) 하나다. `PAUSED` 인 줄만 다룬다. `RUNNING` 인 동안 온 사건은 버리고, 위 실행 끝의 전이가 그 실행이 만든 끝난 기다림으로 판정한다. `PAUSED` 인 줄의 남은 기다림을 다시 묻고, 사람 손을 기다리는 것이 없으면 `WAITING` 으로 바꾸고 `resumed_at` 을 적은 뒤 차례 정하기를 부른다. 넘기기가 닫힌 `WAITING` 승인은 기다림으로 보지 않는다. 그 승인은 이어 간 실행이 `approval_resume` 으로 끝낸다. `EXECUTING` 승인은 끝날 때까지 기다린다.

| 부르는 곳(`connector`) | 언제 | 대화에 |
| --- | --- | --- |
| 넘기기 닫기 API(`ConnectorHandoffs.close`) | 하위 작업의 넘기기를 "다 했어요" 나 대화 안 로그인 카드의 로그인 끝으로 닫았다 | 답은 지금 있는 `RESUMED` 다. 웹은 글을 보내지 않는다 |
| 같은 API 의 "그만할래요" | 하위 작업의 넘기기를 그만뒀다 | 로그인 넘기기는 2026-12-05 개정으로 그 하위 작업 번호만 멈추고 뒤 줄은 `WAITING` 으로 남긴다. 2026-12-07 사용자 개정으로 뒤 줄은 그 줄을 결과 없는 끝난 앞 작업으로 보고 곧바로 시작한다. 답은 `RESUMED` 다. 범위는 [대화 안 로그인 설계](../../browser/in-chat-login/design.md) 의 "PR8 로그인에서 기다리던 작업만 그만두기" 다. 그 밖 넘기기는 넘기기를 먼저 닫지 않고 그 하위 작업의 줄 그만두기를 하며, 그만두기의 정리가 넘기기를 닫고 남긴 탭을 놓는다. 답은 `RESUMED` 다(DECISION5). `STOPPED` 를 주면 서버가 대화에 그만뒀다는 알림 줄을 남긴다. 승인한 실행이 돌면 아무것도 바꾸지 않고 `CONNECTOR_ACTION_EXECUTING` 이다 |
| 읽기 전용 대화의 로그인 끝(`HandoffLoginContinuation`) | 지금은 서버가 이어 가는 turn 을 직접 연다 | 하위 작업이면 turn 을 열지 않고 `SubtaskResume` 을 부른다 |
| 저장한 로그인으로 다시 로그인(`HandoffRelogins`) | 지금은 대기 메시지 `RELOGGED_MESSAGE` 를 대화에 넣는다 | 하위 작업이면 넣지 않고 `SubtaskResume` 을 부른다. 다시 로그인했다는 알림 줄은 지금처럼 남는다 |
| 승인한 주문서의 다시 로그인 이어 가기(`ConnectorApprovalResume.resumeRelogged`) | 지금은 결과를 자동 turn 으로 전한다 | 하위 작업이면 결과를 그 하위 작업의 다시 실행 입력으로 넘긴다 |
| 승인 줄이 끝나는 곳(`ConnectorActionListener`) | 하위 작업의 승인이 실행을 마쳤다(`SUCCEEDED`), 거절됐다, 만료됐다, 주인이 `UNKNOWN` 을 확인했다 | 승인 줄의 알림 줄("거절됐어요" 등)은 지금처럼 남는다 |
| 질문 카드의 답 API(`DelegatedAskAnswers`) | 맡은 에이전트의 질문에 사람이 답했다 | 대화에 메시지를 남기지 않는다. 범위는 [맡은 에이전트의 질문 카드 설계](../delegated-ask/design.md) 의 "답하기" 다 |
| 1분 훑기(`orchestration`) | 위 사건을 놓쳤어도 `PAUSED` 인데 사람 손을 기다리는 것이 없으면 청한다 | |

다시 실행할 때의 입력은 `SubtaskWaits.resumeInput(executionId)` 가 시작할 때 만든다. 그 하위 작업의 마지막 실행(`current_execution_id`)과 그 아래 실행이 만든 기다림 가운데 끝난 것이 입력이 된다. 다음 실행이 새 기다림을 만들면 그다음 입력은 그 실행의 것이라, 한 기다림의 결과는 한 번만 넘어간다.

| 끝난 것 | 입력 |
| --- | --- |
| "다 했어요" 나 로그인 끝으로 닫은 넘기기 | 웹이 보내던 정해 둔 글(`HandoffButtons`, `HandoffLoginContinuation` 의 글)과 같은 글 |
| 저장한 로그인으로 다시 로그인 | 로그인 끝 글과 같은 글. 뒤에서 마친 다시 로그인은 지금처럼 `DONE` 으로 닫혀 사람의 로그인 끝과 구분하지 않는다 |
| 넘기기가 닫힌 `WAITING` 승인 | "멈춘 승인한 작업을 이어 간다. `approval_resume` 도구를 한 번 부른다" |
| 승인한 실행의 결과(`SUCCEEDED`, `FAILED`, 확인한 `UNKNOWN`) | 지금 자동 turn 이 받던 글과 같은 글(`ConnectorActionResultSource` 의 글 만들기를 함께 쓴다). 실패와 모르는 결과는 "같은 동작을 새 승인으로 바로 다시 시도하지 않는다. 결과를 모르면 먼저 결과를 확인한다. 다른 방법이나 다시 할지를 사람이 정해야 하면 ask_user 로 묻는다" 를 붙인다. 다시 하면 그때도 새 승인 카드를 거친다(DECISION6 을 실패에도 쓰고, [맡은 에이전트의 질문 카드 스펙](../delegated-ask/spec.md) DECISION17 이 묻는 길을 더했다) |
| 거절, 만료 | "사용자가 그 동작을 거절했다(또는 답이 없어 만료됐다). 같은 동작을 다시 시도하지 말고 지금까지 한 것으로 마무리한다" (DECISION6) |
| 브라우저 차례(PR3) | "브라우저 차례가 왔다. 멈춘 단계부터 이어 간다" |

하위 작업의 승인 결과는 비서의 자동 turn 으로 내지 않는다. `ConnectorActionResultSource` 는 실행의 `subtask_id` 가 있는 승인 줄을 뺀다. `approval_resume` 은 부른 실행이 하위 작업이면 같은 `subtask_id` 의 `WAITING` 줄만 고르고, 하위 작업이 아닌 실행(비서의 대화 turn)이면 `subtask_id` 가 있는 줄을 고르지 않는다. 한 대화에 하위 작업 여럿이 기다려도 남의 승인을 이어 가지 않고, 비서가 그만둔 일의 결제를 이어 가지 않는다.

### 일 하나의 결과 답

일을 마무리한 쪽(`work_finished_at` 을 바꾼 쪽)이 아래를 한다.

| 일 | 하는 일 |
| --- | --- |
| `work_stopped_at` 이 있다 | 결과 답 없음. 하위 작업의 실행 줄에 전했다고 적는다 |
| `SUCCEEDED` 가 없다 | 결과 답 없음. 같다(스펙 DECISION30) |
| 맡긴 답의 기다림이 마무리했다 | 그 도구 응답이 결과를 준다. 같다 |
| 그 밖 | 결과 출처(`WorkResultSource`, `AutoTurnResultSource` 구현)가 이 일을 낼 결과로 보이고 `DelegationWakeService.tryWake` 를 부른다 |

자동 turn 은 지금처럼 대화 잠금을 잡아 연다. **일 하나는 혼자 한 turn 이다.** 결과 출처가 일을 내면 자동 turn 은 그 일만 넣고, 다른 일과 다른 결과는 그 turn 이 닫힌 뒤 다음 turn 으로 연다(스펙 DECISION25). 그래서 `AutoTurnResultSource` 에 "이 묶음은 따로 전한다" 를 뜻하는 값을 더한다.

**자동 turn 을 열 수 없는 일**(깨우기가 꺼졌다, 대화의 에이전트가 꺼지거나 지워졌다, 자동 turn 횟수 상한에 닿았다)은 지금처럼 기다리게 두지 않는다. `tryWake` 가 그 까닭을 확인한 자리에서 그 일의 묶음을 실행 없는 `FAILED`(까닭 코드를 적음)로 만든다. 카드는 끝남이 되고 다시 전달로 받는다. 다시 전달도 지금처럼 같은 까닭이면 다시 실패한다.

| 항목 | 값 |
| --- | --- |
| 모델 입력 | 일의 줄마다 이름, 맡은 에이전트, 상태, 결과(끝남) 또는 무엇을 못 했는지(실패, 못 함, 그만둠). 결과는 "앞 결과 넘기기" 와 같은 규칙으로 결과 실행의 답과, 그 실행이 끝난 뒤 끝난 손자의 답을 함께 넣는다. 결과는 지금 `ChatDeliveryInput.delegationInput` 처럼 연결이 붙은 에이전트의 것이면 `ExternalData` 로 감싼다([ADR-20261008 / read-data-flow](../../../adr/ADR-20261008-read-data-flow.md)). "결과를 합친 답 하나를 쓴다. 끝났다는 안내 문장 없이 결과부터 쓰고 못 한 것을 말한다" 를 지시에 넣는다 |
| 알림 줄 | 만들지 않는다(스펙 DECISION24). 결과 도착 줄(`DelegationLines`)도 만들지 않는다 |
| 전달 묶음 | 지금처럼 `result_delivery` 한 줄을 만들고 `work_id` 를 적는다. 항목은 `("WORK", <일 번호>)` 하나다. 다시 전달은 일의 줄에서 같은 입력을 다시 만든다. 결과 실행을 `DELEGATION` 항목으로 두면 다시 전달이 위임 결과 입력으로 읽는다. 같은 트랜잭션에서 그 일의 모든 실행 줄에 전했다고 적는다 |
| 다시 전달 | 결과 답이 실패하거나 중지되면 묶음이 `FAILED`, `STOPPED` 로 남고 지금 다시 전달 API 로 다시 받는다(스펙 DECISION19). 단추는 알림 줄이 아니라 카드에 둔다. PR1 의 마지막 단계가 단추를 카드에 두어 PR2 전에도 다시 받을 수 있다 |

`chat` 이 위임 실행 줄을 직접 읽는 지금 길(`findConversationsWithUndeliveredResults`, `ChatDeliveryInput`)은 `subtask_id` 가 빈 줄만 본다. 먼저 살펴보기 트리와 예약 작업의 위임은 일이 아니어서 이 길로 전하지만, 스펙 DECISION17, DECISION24 대로 위임 결과의 알림 줄("결과가 도착했어요")과 결과 도착 줄은 이 길에서도 만들지 않는다(DECISION16). 그 묶음의 다시 전달 단추는 알림 줄 대신 결과 답 아래(`last_attempt_execution_id`)에, 실행 없이 실패한 묶음은 대화 끝에 그린다. Hermes 내장 위임의 결과는 맡긴 일 카드가 없는 결과라 지금 그대로다.

### 카드 응답

`GET /api/v1/chat/conversations/{conversationId}/tasks` 의 카드에 일 카드가 들어간다. 일이 아닌 카드(비서가 바로 부른 플러그인의 넘기기 카드, 예약 작업의 위임)는 지금 그대로다.

| 칸 | 일 카드의 값 |
| --- | --- |
| `taskId` | 비어 있다. 일 카드는 `workId` 를 쓴다 |
| `workId` | 일 번호(새 칸) |
| `answerExecutionId`, `anchorMessageId` | 맡긴 답의 실행 번호(`origin_execution_id`) 또는 `/` 스킬을 맡긴 질문 메시지 번호다. 예약 작업과 아침 브리핑의 질문으로 생긴 일은 둘 다 비어 있다 |
| `state` | 확인 필요인 줄이 있으면 확인 필요. 아니면 진행 중, 차례 대기, 앞 작업 대기, 브라우저 대기인 줄이 있거나 결과 답을 쓰는 중이면 진행 중. 모두 끝났으면 `SUCCEEDED` 가 있을 때 끝남, `FAILED` 나 `SKIPPED` 가 있을 때 실패, 아니면 그만둠. `work_stopped_at` 이 있으면 그만둠(스펙 REQ5, DECISION20, DECISION27) |
| `summarizing` | 마무리했고 결과 답을 기다리거나 쓰는 중(새 칸). 화면의 "결과를 정리하고 있어요". 묶음이 끝나면(성공이든 `FAILED` 든) 거짓이다 |
| `resultExecutionId`, `resultMessageId` | 결과 답의 실행. 맡긴 답이 결과를 받았으면 맡긴 답, 아니면 그 일 묶음의 마지막 시도 실행이다. `resultMessageId` 는 일 카드에서 비어 있다 |
| `resultDelivery` | 묶음 번호와 상태(새 칸). 다시 전달 단추가 쓴다 |
| `agent`, `progress` | 하위 작업이 하나면 지금과 같다. 둘 이상이면 `agent` 는 첫 줄의 것, `progress` 는 가장 늦게 시작한 진행 중 줄의 것이다 |
| `handoffIds`, `approvalIds` | 줄마다 나눈 것을 모은 것(지금 웹이 그린다) |
| `subtasks` | 줄마다 `subtaskId`, 이름, 맡은 에이전트, 줄 상태, `progress`, `handoffIds`, `approvalIds`(새 칸). 브라우저 대기 줄의 `progress.text` 는 `브라우저 차례를 기다려요 · 앞에 N건` 이다(PR3). 앞에 선 수를 칸으로 따로 두지 않아 PR2 의 줄 모양과 겹치지 않는다 |

**카드가 되는 때**는 하위 작업이 둘 이상인 일은 저장한 즉시, 하나인 일은 넘기기나 승인 줄이 있거나 열린 질문이 있거나 일을 만든 뒤 `card-after`(30초)를 넘겼을 때다. 카드와 줄의 `asks` 는 그 일의 질문 목록이다([맡은 에이전트의 질문 카드 설계](../delegated-ask/design.md) 의 "카드 응답"). 하나인 일의 `recheckAt` 도 일을 만든 시각으로 센다(스펙 DECISION12).
30초 안에 끝난 하나인 일은 성공했고 결과 전달이 실패하지 않았을 때만 카드가 없다. 실패한 일과 다시 전달할 결과는 30초 안에 끝나도 카드다. `/` 스킬로 맡긴 일은 실패를 알릴 답이 따로 없고, 일 묶음의 다시 전달 단추는 카드에만 있어서다.

**"다 했어요" 뒤 turn 묶기(`DelegatedTaskCards.bind`)는 하위 작업의 넘기기에 쓰지 않는다.** 그 넘기기는 글 없이 닫히므로 다음에 오는 상관없는 turn 이 묶여 그만두기에 함께 멈출 수 있다. 일 카드의 이어 감은 `subtask_id` 로 안다.

**웹 파서(`web/src/lib/task-card.ts` 의 `safeTaskCard`)는 `taskId` 또는 `workId` 로 카드를 읽는다.** `taskId` 가 있는 카드는 `answerExecutionId` 또는 `anchorMessageId` 도 있어야 한다. 카드 열쇠는 `task:<번호>` 와 `work:<번호>` 이고 일 카드의 그만두기는 일 그만두기 경로를 부른다. `/` 스킬로 맡긴 일은 질문 메시지 아래에 붙고, 진행 중인데 질문이 화면 밖이면 대화 끝에 보인다(스펙 DECISION31). 예약 작업과 아침 브리핑에서 질문으로 생긴 일은 대화 끝에 표시한다.

### 그만두기

| API | 하는 일 |
| --- | --- |
| `POST .../works/{workId}/subtasks/{subtaskId}/stop`(PR1) | 그 하위 작업과 그 뒤에 이어지는 끝나지 않은 하위 작업을 `STOPPED` 로 바꾼다. 도는 실행은 `AgentDelegationService.stopSubtree` 로 멈추고, `SubtaskWaits.close` 가 열린 넘기기를 그만둠으로 닫고 `PENDING` 승인을 `task_stopped` 로 거절하며, 이미 승인했지만 사람 화면에서 멈춘 `WAITING` 승인도 승인 줄 잠금 아래에서 끝낸다. 끝내는 자리는 지금 `ConnectorApprovalResume` 안의 private `endLocked` 이고, `SubtaskWaits` 구현이 부를 수 있게 그 자리를 연다. 지금 `DelegatedTaskStop` 의 정리는 `PENDING` 만 거절하므로 그 정리를 옮기며 넓힌다 |
| `POST .../works/{workId}/stop`(PR1) | `work_stopped_at` 을 적고 끝나지 않은 모든 하위 작업에 위와 같이 한다 |

줄을 그만두는 트랜잭션은 승인과 이어 가기와 같은 순서(사용자 행, 승인 줄)로 잠근 뒤 승인한 실행이 있는지 보고 `PENDING` 을 거절한다. 그래서 확인과 그만두기 사이에 결제가 시작하지 않는다. 사람 화면에서 멈춘 `WAITING` 승인은 그 뒤 따로 끝내고, 그 틈에는 이어 가기가 그만둔 하위 작업의 줄을 시작하지 않는다. 실행 취소로 먼저 그만둠이 된 줄(맡긴 답의 중지, `agent_stop`)도 실행이 끝난 뒤 같은 정리를 한다.

답은 지금 카드 그만두기와 같은 셋이다. 이미 모두 끝났으면 "이미 끝났어요", 그만둘 줄에 승인한 실행(`EXECUTING`)이 돌면 아무것도 바꾸지 않고 "승인한 작업을 마무리하는 중이에요" 다. 요청자의 대화와 일이 아니면 지금처럼 `CONVERSATION_NOT_FOUND` 다(rule-49).

**그만두는 입구는 셋이고 모두 `orchestration` 의 같은 그만두기를 거친다.** 카드 API, `agent_stop` 의 `subtask_id`, 맡긴 답의 중지다. `agent_delegate_steps` 의 `replaces` 로 다시 하는 줄도 같은 정리(`SubtaskWaits`)로 남은 넘기기와 승인을 끝낸다. 그래서 어느 입구로 그만둬도 남은 승인(`PENDING` 과 `WAITING`)이 끝나, 그만둔 일의 외부 동작이 나중에 승인이나 `approval_resume` 으로 실행되지 않는다. 사용자가 맡긴 답을 그 답이 도는 동안 멈추면(지금 위임 실행도 함께 멈춘다) 그 답이 만든 일을 카드 머리 그만두기처럼 그만둔다.

### 맡은 에이전트의 결과 보고(PR2)

**카드의 결과 보기는 맡은 에이전트가 남긴 보고로만 그린다**(스펙 DECISION40). Control Plane 은 보고를 검사하고 가리고 저장할 뿐, 조작 기록이나 사이트 이름에서 칸을 만들지 않는다.

| 도구 | 받는 것 | 하는 일 |
| --- | --- | --- |
| `agent_report`(새것) | `kind`(일 종류 코드 여섯 가운데 하나, 선택), `basis`(무엇을 기준으로 했는지 한 줄, 선택), `summary`(결과 한 줄), `achieved`(목표 달성 여부, 선택), `fields`(칸마다 `name`, `before`, `after`, `state`, `wait_label`, `sensitive`), `next_action`(`label`, `url`), `view`(`site`, `url`) | 부른 실행이 하위 작업 자신의 실행이고 그 실행의 루트 session 에서 부른 호출이면 그 하위 작업의 마지막 보고로 저장한다. 손자, 일이 아닌 실행, 하위 작업 실행에 묶인 Hermes 내장 하위 에이전트(자식 session)가 부르면 저장하지 않고 "결과는 답 글로 돌려준다" 로 거절한다(스펙 DECISION51, 아래 DECISION25) |

- `state` 는 `applied`, `waiting`, `not_yet` 셋이다. 화면의 반영함, 기다림, 아직이고 색과 칸 아이콘은 이 값이 정한다. `wait_label` 은 기다림 알약의 글이다(스펙 DECISION47, DECISION48). 모르는 값은 검사에서 거절하고 고칠 방법을 알려 다시 부르게 한다
- `kind` 의 모르는 값과 빈 값은 저장하지 않아 화면이 기본 아이콘을 쓴다. 사이트 이름으로 종류를 고르는 코드는 두지 않는다(스펙 DECISION39)
- 글 칸마다 길이 상한(`assistant.delegation.report.*`, 값은 plan 이 정한다)을 두고 넘으면 자른다. 칸은 12개까지이고 넘으면 저장하지 않고 "칸을 묶어 12개 안으로 다시 부른다" 로 거절한다. 칸을 잘라 버리면 사람이 빠진 칸을 모른다
- 주소는 `https` 만 받는다. 그 밖이거나, 주소에 개인 식별 값 형식이나 비밀 이름의 값(`token=` 같은 질의)이 있거나, 길이 상한을 넘으면 그 단추 값만 버린다(스펙 DECISION50). 퍼센트 인코딩을 푼 주소도 같게 보고, 풀 수 없는 주소는 버린다. 주소는 고쳐 쓸 수 없어 부분 가림 대신 버린다. 긴 글자 규칙은 쓰지 않는다. 문서 주소의 긴 id 가 걸려 정상 단추가 사라진다(아래 DECISION26)
- 도구 설명과 하위 작업을 시작할 때의 입력에 "일을 끝내기 직전과, 승인, 질문, 로그인으로 멈추기 직전에 `agent_report` 를 한 번 부른다. 바꾼 것이 없는 찾아보기나 정리 일도 끝내기 직전에 결과 한 줄과 목표 달성 여부를 넣어 부른다. 진행 중이거나 사람을 기다리면 달성 여부는 생략한다. 비밀값이나 개인 식별 값이 든 칸은 `sensitive` 를 참으로 두고 전과 후를 비운다" 를 넣는다. 조회와 비교가 목표인 일은 확인한 사실과 근거를 넘기고 확인하지 못한 항목을 분명하게 밝히면 조사를 마친 것으로 보고 달성 여부를 참으로 보고한다. 조회 자체가 막혀 전달할 자료가 전혀 없거나 등록, 신청, 구매 등 목표 동작을 수행하지 못한 경우에는 달성 여부를 거짓으로 보고한다. 입력에는 전체 도구 이름(`mcp__fos_assistant__agent_report`)도 함께 적는다. 일 종류는 모델이 고른다. 2026-12-07 품질 묶음에서 "무엇을 바꿨는지 남긴다" 만 적은 안내로는 목록을 뽑는 일의 맡은 에이전트가 보고를 부르지 않아 고쳤다

**저장.** `delegated_subtask` 에 칸 둘을 더한다. 테이블은 늘리지 않는다.

| 칸 | 뜻 |
| --- | --- |
| `report_text`, `report_key_id` | 마지막 보고 JSON 과 그 key. 일을 만든 뒤 여러 번 다시 쓰므로 `text_key_id` 를 함께 쓰지 않고 쓸 때의 사용자 데이터 key 를 옆 칸에 적는다. AAD 는 `delegated_subtask:<id>:report:user:<user_id>` 다. KEK 가 없는 설치는 평문이다. 엔티티 저장에서 빼고 `where id = ? and current_execution_id = ? and status = 'RUNNING'` 조건의 전용 update 로만 바꾼다. 그래서 멈춘 뒤나 이어 간 뒤에 옛 실행이 부른 보고는 저장되지 않는다(rule-68, [`data-schema.md`](../../../../backend/docs/data-schema.md) 의 처음 저장 뒤 규칙). 새 보고가 앞 보고를 덮는다(스펙 DECISION40). 보고를 부른 실행 번호와 시각을 JSON 안에 함께 적는다 |
| `work_title_text` | 일 이름. `agent_delegate_steps` 의 선택 인자 `title` 이고 처음 저장할 때 같은 일의 줄마다 적는다. `name_text` 와 같은 `text_key_id` 로 암호화하고 AAD 는 `delegated_subtask:<id>:title:user:<user_id>` 다. 하위 작업이 하나인 일은 비고 화면이 줄 이름을 쓴다 |

보고 하나만 덮어 두는 까닭은 카드가 마지막 보고만 보이고 하위 작업과 1:1 이기 때문이다. 보고의 이력은 남기지 않는다. `agent_report` 는 실행 기록에 내용을 남기지 않는 도구(`WithheldToolContent`)에 넣어 인자와 결과가 관리자에게도 원문으로 남지 않게 한다. 지금 가림(`ToolDetailRedactor`)은 비밀 key 와 토큰만 가려 이메일, 전화번호 같은 칸 값이 실행 기록에 남기 때문이다(스펙 DECISION44).

**대화로 고친 줄은 보고를 비운다.** `agent_delegate_steps` 의 `replaces` 로 끝난 줄을 같은 자리에서 다시 줄 세우면(스펙 DECISION32) 같은 전이에서 `report_text` 를 비운다. 옛 지시의 칸과 "반영함" 이 새 지시의 카드에 보이지 않고 `partial` 도 옛 보고로 셈하지 않는다. 스펙 DECISION32 의 "옛 결과는 펼쳐 볼 수 있다" 는 옛 실행의 결과 글로 지키고, 옛 보고의 칸은 다시 보이지 않는다. 사람 손을 마치고 이어 갈 때(`PAUSED` 에서 다시 줄 섬)와 브라우저 차례로 이어 갈 때는 비우지 않는다. 같은 지시를 이어 가는 것이라 멈출 때의 보고가 이어 간 뒤 새 보고가 올 때까지 맞다.

**가림은 두 겹이다**(스펙 DECISION44). 첫째는 모델이 `sensitive` 를 표시하는 것이다. 둘째로 서버가 저장하기 전에 `before`, `after` 를 `ToolDetailRedactor` 의 비밀값 규칙과 개인 식별 값 형식(이메일, 전화번호, 카드 번호, 계좌번호, 주민등록번호)으로 본다. 금액과 날짜가 걸리지 않게 카드 번호와 계좌번호는 자리 수와 묶음 모양으로 좁힌다. 붙여 쓴 계좌번호는 바코드, 주문 번호와 구분할 수 없어 형식으로 잡지 않고 칸 이름으로 막는다. 형식으로 알 수 없는 주소와 이름은 모델 표시에만 맡긴다(스펙 DECISION57). 하나라도 걸리거나 `sensitive` 가 참이거나 칸 이름에 "계좌", "카드" 가 들었으면 그 칸의 전과 후를 버리고 `sensitive` 를 참으로 저장한다. `summary`, `basis`, `wait_label`, 단추 글도 같은 형식에 걸리면 그 부분을 `[가림]` 으로 바꾼다. 이 형식 목록은 사이트별 분기가 아니라 안전 경계라 코드에 둔다.

**작업 과정과 조작 수**(스펙 DECISION38). 조작 수는 그 하위 작업의 모든 실행(손자 포함, `subtask_id`)의 도구 완료 줄 수이고 카드 응답이 준다(PR2-1). 카드 응답마다 대화의 모든 줄 번호로 한 번만 센다. Control Plane 브라우저 도구(`McpBrowserTabTools` 의 열기, 읽기, 누르기, 조작)에 선택 인자 `purpose`(무엇을 위한 조작인지 한 줄)를 더하고 줄의 작업 과정에 보인다(PR2-1b). Hermes 의 `tool.started` 사건은 도구 인자 가운데 주요 인자 하나만 미리보기로 보내므로 사건 스트림은 `purpose` 를 받지 못한다. 그래서 MCP 도구가 받은 값을 사이트 이름 기록(`BrowserToolSites`)과 같은 길로 그 도구의 끝 사건 줄에 적는다. 적는 값은 `ToolDetailRedactor` 와 위 개인 식별 값 형식으로 가린 뒤 평문 80자에서 자르고, 새 칸 `execution_event.purpose_text` 에 사용자 데이터 key 로 암호화한다(옆 칸 `purpose_key_id`, AAD 는 `execution_event:<id>:purpose:user:<user_id>`, KEK 가 없는 설치는 평문). `progress_line` 과 같은 방식이다. 인자 원문은 지금처럼 남지 않는다. 플러그인 도구는 인자를 우리가 정하지 않으므로 지금 문구를 쓴다. 펼치면 `GET .../works/{workId}/subtasks/{subtaskId}/steps` 가 그 줄들을 차례대로 준다. 요청자의 대화와 일이 아니면 없는 번호와 같은 답이다(rule-49).

**줄 읽기 API**(PR2-1b). 둘 다 `connector` 의 `WorkSubtaskReads` 가 요청자의 그 대화의 그 일의 줄인지 확인한 뒤 답하고, 아니면 `CONVERSATION_NOT_FOUND` 다.

| API | 응답 |
| --- | --- |
| `GET .../works/{workId}/subtasks/{subtaskId}/result` | `subtaskId`, `status`(하위 작업의 저장 상태), `text`. `text` 는 결과 답과 앞 결과 넘기기가 쓰는 같은 결과 글(`WorkViews.resultOf`)이고 결과 실행이 없으면 비어 있다. 결과 보기의 서버 가림처럼 비밀값 규칙과 개인 식별 값 형식에 걸린 부분만 `[가림]` 으로 바꾼다(스펙 DECISION57). 맡은 에이전트가 쓴 글이라 웹은 바깥 글로 그린다 |
| `GET .../works/{workId}/subtasks/{subtaskId}/steps` | `steps` 와 `truncated`. 줄마다 `toolName`(다리 도구면 실제 이름), `connector`(플러그인 도구의 이름), `purpose`, `detail`(실행 기록 화면과 같은 `ToolDetailPolicy` 로 싣고 개인 식별 값 형식을 가림), `failed`, `blocked` 다. 카드의 조작 수와 같은 도구 완료 줄을 일어난 순서로 300줄까지 주고, 넘으면 `truncated` 가 참이다. 시각은 싣지 않는다 |

목적을 맡겨 두는 표(`ToolPurposes`)는 사이트 이름 기록처럼 프로세스 안의 최근 1000건이다. 그 사이 Control Plane 이 다시 뜨면 그 호출의 목적은 남지 않고 줄은 지금 문구로 보인다. 목적은 끝 줄을 저장한 뒤 따로 적으므로, 지운 대화의 실행 줄에는 적지 않고 대화를 지우면 `detail` 과 함께 비운다.

**카드 응답에 더하는 칸.**

| 칸 | 값 |
| --- | --- |
| `workTitle` | `work_title_text`. 하위 작업이 하나면 비고 웹이 줄 이름을 쓴다. 여럿인데 비면 웹이 "맡긴 일" 을 쓴다(스펙 DECISION53) |
| `startedAt` | 일을 만든 시각. 진행 중 머리의 지난 시간을 웹이 센다(스펙 DECISION56) |
| `partial` | 카드가 끝남이고, 상태가 끝남인 줄의 보고에 `applied` 가 아닌 칸이 남았다(스펙 DECISION49) |
| `subtasks[].report` | 줄의 마지막 보고. `kind`, `basis`, `summary`, `fields`(가린 칸은 전과 후 없이 `sensitive`), `nextAction`, `view`. 반영한 칸 셈("3칸 가운데 1칸 반영")은 웹이 `fields` 로 센다. 보고가 없으면 비어 웹이 지금처럼 결과 글을 쓴다(스펙 DECISION45) |
| `subtasks[].stepCount` | 조작 수 |

**멈춘 줄**(스펙 DECISION42). 멈추기 직전의 보고가 저장돼 있으므로 웹은 그 보고 아래에 줄의 넘기기, 승인, 질문 카드를 그린다. 이어 간 실행이 새 보고를 부르면 다음 카드 조회에서 바뀐다. 확인 필요인 줄은 펼친 채로 그린다(스펙 REQ13).

**계획 문서(작업.md)는 이 보고를 읽지 않는다**(스펙 DECISION43). 그 기능이 생기면 `report_text` 를 완료 확인 재료로 읽는다.

### 브라우저 차례(PR3)

2026-12-08 개정: 로그인 카드가 차례를 5분 쥐던 규칙은 없어지고 열린 카드가 사람 차지가 된다. 사람 차지 동안 줄은 차례를 주지 않고 쥐던 일을 맡아 둔 자리로 옮기며, 승인한 실행도 같은 줄에 서고, 기다림은 10분에 포기한다. 지금 규칙은 [브라우저 잠금 설계](../../browser/browser-lock/design.md) 의 "차례 줄의 바뀜", "승인한 실행의 줄 서기", "기다림과 포기" 가 갖는다. 아래 본문은 그 전의 기록이다.

`browser.BrowserTurns` 가 사용자마다 차례를 쥔 쪽 하나와 기다리는 줄 하나를 JVM 메모리에 둔다. 쥔 쪽과 기다리는 쪽은 열쇠 글이다. 하위 작업은 `subtask:<id>`, 그 밖의 실행은 트리 루트 실행 `turn:<id>` 다.

| 청하는 곳 | 차례가 아닐 때 |
| --- | --- |
| 플러그인 도구 호출 판정. 그 플러그인의 선언에 `owner_browser_env` 가 있을 때 | 하위 작업의 실행이면 줄에 세우고 이 실행이 막혔다고 기록한 뒤, 정해 둔 글로 막는다("브라우저 차례가 아니다. 지금 단계에서 멈추고 짧게 끝낸다. 차례가 오면 이어 간다"). 실행이 끝나면 하위 작업이 `BROWSER_WAIT` 가 된다. 그 밖(사람의 turn, 예약 작업, 먼저 살펴보기)이면 줄에 세우고 기다리는 도구를 부르라는 글로 막는다 |
| Control Plane 브라우저 도구(`McpBrowserTabTools` 등) | 같다 |
| 기다리는 도구 `browser_turn_wait`(새 MCP 도구) | 차례가 오거나 `assistant.browser-turn.wait-max` 가 지날 때까지 기다린다. 상한은 `agent_status` 의 기다림 상한처럼 짧게 둔다(20초 안팎). 그 답의 작업 과정에는 기다리는 동안 `브라우저 차례를 기다리고 있어요` 가, 상한이 지나 끝난 호출 줄마다 `브라우저 차례를 기다렸어요 · 앞에 N건` 이 보인다. 모델이 되풀이해 부르므로 건수는 20초마다 새로 보인다. 도구 줄의 덧붙임 글은 끝난 줄에만 붙어서, 기다리는 줄에는 건수가 없다. 차례가 오면 그 열쇠에 맡겨 두어 다음 호출이 받게 한다. 시간이 지나면 "아직 차례가 아니다. 다시 부른다" 를 답한다 |

`browser_turn_wait` 이 기다리는 동안은 같은 profile 의 다른 Control Plane MCP 호출이 뒤에 선다(fos-ctx 의 "호출은 profile 마다 하나씩 나간다"). profile 을 여럿이 함께 쓰면 다른 사용자의 실행도 그만큼 늦는다. 상한을 짧게 두어 한 번에 막는 시간을 줄이고, 이 위험과 대안은 [ADR-20261205 / browser-turn](../../../../backend/docs/adr/ADR-20261205-browser-turn.md)이 갖는다(DECISION12).

| 차례를 놓는 때 | |
| --- | --- |
| 하위 작업이 끝 상태가 되거나 `PAUSED` 가 됐다 | 놓는다. 단 남은 기다림이 로그인 넘기기면 쥔다(스펙 DECISION8, DECISION33). 열쇠가 아직 쓰는 중인지, 로그인을 기다리는지는 `browser` 의 포트 `BrowserTurnHolders` 를 `connector` 의 `ConnectorBrowserTurnHolders` 가 하위 작업 상태, 실행, 넘기기 저장소만 읽어 답한다. 실행 끝, turn 닫힘, 그만두기 뒤와 `assistant.browser-turn.sweep-delay`(15초)마다 묻는다 |
| 로그인 넘기기를 쥔 채 `assistant.browser-turn.login-hold`(5분) 동안 넘기기를 만든 때나 사람이 카드에서 마지막으로 보낸 요청 뒤로 아무 일이 없다. 마지막 요청은 로그인 카드의 보내기, 화면 보기, 조작, 다시 시도, 방법 고르기, 다 했어요다(`HandoffLogins`). 보기만 하는 요청은 세지 않는다 | 놓는다. 하위 작업은 `PAUSED` 로 남는다. 넘기기 카드의 닫기(`HandoffButtons`)는 손댄 것으로 세지 않는다. "다 했어요" 로 닫으면 넘기기가 닫혀 열쇠가 로그인 대기에서 벗어나므로, 다음 훑기가 차례를 넘기기 전에 그 열쇠를 줄 맨 앞에 세운다. 그 뒤 사람이 그 카드에서 로그인을 마치거나 탭이 닫힌 뒤 다시 "로그인하기" 를 누르면 그 열쇠가 기다리는 줄의 맨 앞에 선다. 카드 요청은 그 자리에서, 원격 화면에서 직접 마친 로그인은 다음 훑기에서 그 열쇠가 로그인 대기에서 벗어난 것을 보고 세운다. 차례를 쥔 쪽을 밀어내지 않는다(스펙 DECISION22, DECISION36) |
| 차례를 받은 `BROWSER_WAIT` 하위 작업이 4자리가 차서 `login-hold` 안에 시작하지 못했다 | 놓고 줄의 맨 앞에 다시 선다 |
| 사람의 turn, 예약 작업, 먼저 살펴보기의 turn 이 닫혔다 | 놓는다. 그 turn 의 로그인 넘기기가 열려 있으면 위와 같이 쥔다. 비서 답의 로그인(PR4)에서 그 넘기기가 닫혀 이어 가는 turn 이 열리면, 그 turn 의 새 열쇠가 옛 turn 열쇠의 자리를 물려받는다(아래 "비서의 먼저 로그인(PR4)") |
| 같은 대화의 뒤 turn 이나 그 turn 이 맡긴 일이 로그인 카드와 같은 사이트를 쓰기 시작했다 | 그 카드를 이어 가지 않고 닫아 카드를 띄운 turn 열쇠의 차례와 로그인 탭, 로그인 잠금을 바로 놓는다. 아래 "대화가 넘어간 로그인 카드" |

**로그인 탭은 차례와 따로 10분까지 남는다**(스펙 DECISION36). 로그인 탭과 잠금을 닫는 때(`BrowserLogins` 의 10분)는 바꾸지 않는다. 그래서 5분에 차례를 넘겨받은 쪽의 플러그인 중계는 로그인 탭이 닫히거나 로그인이 끝날 때까지 409 `BROWSER_LOGIN_BUSY` 를 받는다. 차례 청하기는 차례를 쥔 열쇠라도 그 브라우저에 로그인 잠금이 있으면 "차례가 아니다" 와 같게 답한다. 하위 작업은 `BROWSER_WAIT` 로, 그 밖의 실행은 `browser_turn_wait` 로 기다린다. 앞에 선 일이 없으므로 줄과 작업 과정에는 건수 없이 `브라우저 차례를 기다려요` 를 보인다(스펙 REQ8). 로그인 잠금이 풀리면 `BrowserTurns` 가 차례를 쥔 쪽에 `BrowserTurnGranted` 를 다시 낸다. 로그인 잠금이 차례를 쥔 쪽의 것(그 로그인 넘기기)이면 지금처럼 그 쪽이 쓴다.

**사람의 원격 화면은 줄 밖이다**(스펙 DECISION28). 사람 잠금([ADR-20261116 / browser-lock](../../../adr/ADR-20261116-browser-lock.md))은 지금처럼 차례와 상관없이 바로 잡히고, 그동안 차례를 쥔 쪽의 플러그인 중계는 지금처럼 사람이 쓰는 중으로 막힌다. 차례는 사람 잠금 때문에 넘어가지 않는다.

기다리는 줄에서 빼는 때도 정한다. turn 이 닫히면 그 turn 열쇠를, 하위 작업을 그만두면 그 하위 작업 열쇠를 줄에서 뺀다. 차례를 넘겨받은 turn 열쇠가 `assistant.browser-turn.grant-hold`(1분 안팎) 안에 브라우저 호출을 하지 않으면 놓는다.

놓으면 줄의 맨 앞에 차례를 넘기고 `BrowserTurnGranted` 사건을 낸다. 받은 쪽이 `BROWSER_WAIT` 하위 작업이면 `orchestration` 이 그 사건을 듣고 다시 실행을 청한다. 브라우저 대기는 `RUNNING` 이 아니라 4자리에 세지 않는다(스펙 DECISION23). 서버가 다시 뜨면 줄과 막힘 기록이 사라지므로 기동 직후 훑기가 `BROWSER_WAIT` 줄을 `paused_at` 순으로 다시 세운다.

막힘 기록은 차례 줄이 열쇠마다 둔다. 하위 작업이 막힌 뒤 차례를 받아 브라우저 호출이 통과하면 지우고, 브라우저 대기에서 이어 가는 실행이 시작할 때도 지운다(`BrowserTurns.takeBlocked`). 이어 간 실행이 브라우저를 다시 부르지 않고 끝나도 또 브라우저 대기로 멈추지 않게 하려는 것이다. 막힘 기록도 JVM 메모리에만 있다. 서버가 다시 뜨면 `BROWSER_WAIT` 줄은 위 훑기가 막힘 기록과 함께 다시 세우지만, 막힌 뒤 실행이 끝나기 전에 서버가 다시 뜬 하위 작업은 기록을 잃는다. 그 실행은 기동 정리가 끝내고 지금 하위 작업 규칙대로 처리되며 브라우저 대기로 가지 않는다. 서버 한 대와 드문 재기동을 전제로 받아들인 한계다(DECISION13). Control Plane 브라우저 도구는 모두 `McpBrowserTabTools` 의 켜짐 확인을 거치므로 그 자리에서 차례를 청한다(`BrowserToolAccess.turn`). 플러그인 판정은 허용된 호출에서만 청하고, 막으면 `connector_action` 줄 없이 작업 과정에 막은 줄을 남긴다. 승인이 필요한 호출은 승인 카드만 만들어 브라우저를 아직 쓰지 않고, 사람이 승인해 도는 실행은 사람이 누른 것이라 청하지 않는다.

`browser_turn_wait` 은 상한까지 차례가 오지 않으면 도구 줄의 `detail` 에 `앞에 N건` 을 적는다(`BrowserToolSites`). 웹은 이 도구를 "내 브라우저" 도구처럼 `detail` 을 보이는 도구로 두어 줄이 `브라우저 차례를 기다렸어요 · 앞에 N건` 이 된다. 맡긴 하위 작업이 이 도구를 부르면 기다리지 않고 멈추라는 실패를 답한다.

### 비서의 먼저 로그인(PR4)

> 개정(2026-12-18, 사용자): 도구 설명과 지시문에서 "맡기기 전에 로그인 상태를 본다" 를 뺐다. 비서는 바로 맡기고, 하위 작업이 로그인 화면을 만나면 스펙 DECISION33 대로 일 카드에서 로그인을 받고 이어 간다. 먼저 볼지는 비서가 정한다. 아래는 비서가 먼저 보기로 했을 때의 길이다.

**로그인이 필요한지는 비서가 판단한다**(스펙 DECISION26, DECISION34). `agent_delegate_steps` 와 `agent_delegate` 의 도구 설명은 "로그인이 필요할 수 있는 사이트를 쓰는 일은 맡기기 전에 그 사이트를 쓰는 플러그인이나 브라우저 도구로 한 번 읽어 로그인 상태를 본다" 를 담고, 사이트마다의 순서는 작업 지식이 갖는다. 읽은 화면이 로그인 화면이면 로그인 카드가 뜨는 길은 지금 그대로다. 플러그인이 로그인에서 멈추면 넘기기가 생기고, 에이전트 브라우저 도구는 비서가 로그인 알림 도구(`browser_login_needed`, 포트 `BrowserLoginRequests`)로 알리면 카드를 띄운다(2026-12-08 개정, [대화 안 로그인 설계](../../browser/in-chat-login/design.md) 의 "PR9 비서의 로그인 알림"). Control Plane 에 사이트 목록이나 사이트 이름 조건을 더하지 않는다. 비서는 로그인 카드가 뜨면 맡기지 않고 짧게 끝낸다.

읽는 화면은 사이트 첫 화면이 아니라 그 일이 볼 내 계정 화면(주문 내역, 결제 내역 같은)이다. 첫 화면은 로그인하지 않아도 열려 로그인 상태를 알 수 없다. 그 화면을 읽을 도구가 비서에게 있는데 읽지 못해 로그인 상태를 확인하지 못하면 맡기지 않고 까닭과 함께 로그인이 필요하다고 알린다. 읽을 수 있는 일을 확인 없이 맡기면 하위 작업이 로그인 화면에서 멈춰 스펙 REQ10 의 "맡기기 전에 로그인을 먼저 받는다" 를 어기기 때문이다. 사이트를 특정할 수 없거나 그 화면을 읽을 도구가 비서에게 없는 일(그 서비스가 다른 에이전트의 플러그인에만 있는 일 같은)과 맡을 에이전트가 플러그인 연결(API 키, 토큰)로 하는 일은 브라우저 로그인과 상관없으니 확인 없이 지금처럼 맡기고, 도중의 로그인은 스펙 DECISION33 대로 일 카드에서 받는다. 사용자가 에이전트 이름을 말하며 맡기라고 해도 이 확인이 먼저다. 같은 기준을 대화 지시문의 "맡길 수 있는 에이전트" 구역에도 넣는다. 도구 설명에만 두었을 때 2026-12-07 품질 묶음에서 에이전트 이름을 말한 11번가 주문 내역 정리가 그대로 맡겨졌다.

**비서 답의 넘기기가 닫히면 Control Plane 이 이어 간다**(스펙 DECISION35). 하위 작업이 아닌 실행(`subtask_id` 가 빈 비서 turn)이 만든 로그인과 연결 넘기기에 같다.

| 닫힌 길 | 지금 | 바꾼 뒤 |
| --- | --- | --- |
| 카드의 로그인 끝, "다 했어요"(`ConnectorHandoffs.close`) | 쓸 수 있는 대화는 웹이 정해 둔 글을 사용자 메시지로 보낸다. 읽기 전용 대화만 서버가 이어 가는 turn 을 연다(`HandoffLoginContinuation`) | 대화 종류와 상관없이 서버가 이어 가는 turn 을 열고 닫기 답은 `RESUMED` 다. 웹은 글을 보내지 않는다 |
| 저장한 로그인으로 다시 로그인(`HandoffRelogins`) | 대기 메시지 `RELOGGED_MESSAGE` 를 대화에 넣는다 | 넣지 않고 같은 이어 가는 turn 을 연다. "저장한 로그인으로 다시 로그인했어요" 알림 줄은 지금처럼 남는다 |
| "그만할래요" | 그만두는 글을 비서에게 보낸다 | 바꾸지 않는다. 사람이 그만둔다고 말한 것이라 대화에 남는다 |

이어 가는 turn 은 지금 읽기 전용 대화의 길(`ChatService.runContinuation`)을 넓혀, 정해 둔 글(`HandoffLoginContinuation.doneText`)을 Hermes 입력으로만 보내고 사용자 메시지로 저장하지 않는다. 같은 대화 잠금과 같은 Hermes session 을 쓴다. 그 turn 의 답 메시지는 로그인 카드가 있던 답의 이어짐으로 표시해, 웹이 두 답을 사이에 사용자 메시지 없이 한 답으로 이어 그린다. 표시는 메시지 줄의 칸 `chat_message.continues_message_id`(그 넘기기를 낸 실행의 답 메시지 번호)다. 웹은 메시지 응답만 보고 그리고, 실행 줄에 종류 칸을 더하지 않으려고 이렇게 정했다. 웹은 알림 줄을 건너뛴 바로 앞 줄이 그 앞 답일 때만 붙여 그린다(`visible-turns.ts`). 흐르는 동안에도 같은 모양이게 이어 가는 turn 의 `started` 사건이 같은 번호(`continuesMessageId`)를 보내고, 웹은 기다림 줄과 흐르는 답에 그 번호를 붙인다. 이어 가는 turn 의 실행은 원래 turn 의 질문(`question_message_id`)을 이어받아, 그 turn 이 남긴 기억에 사람 없는 실행의 출처 표시(`UNATTENDED`)가 붙지 않는다([ADR-20261204 / memory-auto-save](../../../adr/ADR-20261204-memory-auto-save.md)). 이 turn 이 일을 만들면 `origin_execution_id` 가 이 turn 의 실행이라 카드는 이어진 답 아래에 붙는다.

이어 가는 turn 을 열 수 없으면(대화 잠금이 다른 turn 에 있음, 배포 중) 지금 읽기 전용 대화처럼 카드를 남기고 거절 답을 준다. 이어 가는 turn 이 실패하면 지금처럼 "로그인 뒤 작업을 이어 가지 못했어요" 알림 줄을 남긴다. 저장한 로그인으로 다시 로그인이 뒤에서 끝났는데 그 대화의 turn 이 돌고 있거나 배포 중이면 넘기기를 열어 둔 채 미뤄 둔다. 같은 대화에서 다른 사이트의 카드가 함께 미뤄질 수 있어 대화마다 미룬 순서대로 둔다. turn 이 닫히거나 받지 않기가 풀리면 다음 turn 을 정하는 `NextTurnDispatcher` 가 포트 `HeldContinuations` 로 미룬 것 하나를 대기 메시지보다 먼저 열고, 남은 것은 그 turn 이 닫힌 뒤 차례마다 하나씩 연다. 그 사이 사람이 카드를 닫았으면 건너뛴다. 서버가 다시 뜨면 미룬 것은 사라지고 카드가 남는다.

로그인 카드가 떠 있는 동안 비서 turn 의 열쇠(`turn:<id>`)가 브라우저 차례를 쥐는 것은 "브라우저 차례(PR3)" 의 표 그대로다. 넘기기가 닫혀 이어 가는 turn 이 열리면 그 turn 은 루트 실행이 새로 생겨 열쇠가 다르다. 그래서 이어 가는 turn 의 `started` 사건에서 Hermes 로 보내기 전에 옛 turn 열쇠의 자리를 새 열쇠가 물려받는다(`HandoffLoginTurns.continued`, `BrowserTurns.handOver`). 옛 열쇠가 차례를 쥐었으면 새 열쇠가 받은 차례처럼 쥐고, 기다리는 줄에 섰으면 그 자리에 서고, 5분이 지나 차례를 놓았던 열쇠면 줄 맨 앞에 선다(스펙 DECISION36). 물려받지 않으면 옛 열쇠는 turn 이 끝나고 로그인 넘기기도 닫혀 놓이고, 이어 가는 turn 은 그사이 줄에 선 하위 작업 뒤에 서게 된다. 카드를 닫은 뒤 새 루트 실행이 생기기 전에 줄을 다시 보면 옛 열쇠가 끝난 것으로 보이므로, 카드를 닫기 전에 옛 열쇠의 자리를 붙잡고(`HandoffLoginTurns.hold`, `BrowserTurns.holdForHandOver`) 물려준 뒤나 이어 가기가 물려주기 전에 끝나면 놓는다.

### 대화가 넘어간 로그인 카드

비서 turn 이 로그인 카드를 띄운 뒤 사람이 카드를 마치지 않고 대화로 넘어가면, 카드는 열린 채 남아 그 turn 열쇠로 브라우저 차례를 5분, 로그인 탭과 잠금을 10분 쥔다. 그 사이 뒤 turn 이 맡긴 하위 작업은 브라우저 대기로 멈췄다 다시 돌고, 나중에 그 카드의 "다 했어요" 는 탭이 닫혀 실패로 남는다(2026-12-07 운영). 그래서 이렇게 닫는다.

| 때 | 하는 일 |
| --- | --- |
| 같은 대화에서 다른 turn 트리의 실행이 같은 사이트를 쓰기 시작한다. 브라우저 탭 열기와 읽기(`McpBrowserTabTools`. 읽기, 사진, 조작, 누르기는 차례를 청하기 전에 앞 카드가 남긴 탭 번호와 같은지만 보고, 읽은 뒤 사이트로 한 번 더 본다), 사용자 브라우저를 쓰는 플러그인 호출의 판정(`ConnectorPolicyService` 가 부르는 `BrowserTurnRequests`), 맡기기(`agent_delegate`, `agent_delegate_steps`)다 | 비서 turn 이 띄운 열린 로그인 카드 가운데 사이트 키가 같은 것을 `MOVED_ON` 으로 닫고, 로그인 기록을 끝내 로그인 탭과 잠금을 놓고, 차례 줄을 다시 본다(`connector.handoff.HandoffLoginTurns`, 포트 `mcp.application.port.EarlierLoginCards`). 이어 가는 turn 은 열지 않는다 |
| 탭이 닫힌 로그인 카드의 "다 했어요"(`HandoffButtons`) | 서버가 로그인 마침을 확인했으면(`CardLoginFinish.loggedIn`) 탭이 없어도 지금 "다 했어요" 처럼 이어 간다. 비서 turn 의 카드이고 카드를 띄운 뒤 주인이 대화에 메시지를 보냈으면 알림 줄 없이 `MOVED_ON` 으로 닫고 `ALREADY_CLOSED` 를 답한다. 둘 다 아니면 지금처럼 `UNAVAILABLE` 이다 |

사이트 키는 로그인 화면의 등록 도메인(`LoginSites.site`)이다. 카드의 사이트는 사이트 연결 카드면 인자의 사이트, 에이전트 브라우저 도구의 카드면 카드 로그인 기록의 사이트나 남긴 탭의 지금 주소, 플러그인 카드면 그 플러그인 선언의 `owner_browser_login_url` 에서 읽는다. 맡기기는 맡을 에이전트에 붙은 플러그인의 `owner_browser_login_url` 로 사이트를 정한다. 사이트 이름이나 사이트 목록으로 나누지 않는다.

닫지 않는 카드도 정한다. 하위 작업이 띄운 카드는 그 하위 작업이 같은 줄 안에서 로그인을 기다리므로 닫지 않는다. 승인한 주문서 채우기가 로그인에서 멈춘 줄(`WAITING`)은 닫히면 그 승인이 "다 했어요" 없이 이어 가므로 닫지 않는다. 닫을 때 남긴 탭은 뒤 turn 이 읽고 있을 수 있어 닫지 않고, 로그인 탭과 잠금만 로그인 기록을 끝내며 놓는다. 카드를 띄운 turn 트리가 아직 돌거나 같은 트리의 실행이 쓰면 닫지 않는다. 뒤 turn 이 같은 사이트의 로그인 화면을 만나면 앞 카드를 이어받지 않고 그 turn 의 카드를 새로 띄운다. 읽기 도구는 읽은 사이트로 앞 카드를 닫는다. 로그인 알림 도구는 그 뒤에 부르므로 이 turn 의 카드를 새로 띄운다.

`MOVED_ON` 은 실패가 아니다. 맡긴 일 카드의 끝 상태는 카드를 낸 turn 의 상태가 정하고, 뒤 turn 을 그 카드에 묶지 않는다.

### 다시 돈 하위 작업의 맡긴 줄

하위 작업이 브라우저 차례나 사람 손 때문에 멈췄다 다시 돌면 실행 줄이 하나 늘어난다. 대화의 맡긴 줄(`DelegationLines`)은 답이 맡긴 하위 작업마다 한 줄이고, 줄 번호는 그 답이 맡긴 첫 실행 번호다. 줄 상태는 일 카드가 읽는 하위 작업 줄과 같은 규칙으로 계산한다. 실행이 끝나면 서버가 하위 작업의 전이를 저장한 뒤 별도 사건으로 맡긴 줄을 갱신한다. 결과를 기다리는 도구에 영향을 주지 않도록 실행 종료 사건과 맡긴 줄 갱신 사건을 따로 처리한다. 웹은 사건과 이력을 첫 실행 번호로 합치고, 상태를 확인한 실행 번호를 비교해 이어서 실행하거나 끝난 상태가 이전 실행의 상태로 돌아가지 않게 한다.

### 플러그인 카드 기다림과 단계 보기(2026-12-07)

**고르기 카드는 기다림이다**(스펙 REQ5 개정, DECISION59). 플러그인이 선언한 카드 도구(`execution_guard.offer_tool`)로 하위 작업의 실행이 띄운 카드(`product_offer`)를 `connector` 의 `ConnectorSubtaskWaits` 가 그 하위 작업의 기다림으로 읽는다. 카드 상태마다 사람 손, 끝난 기다림, 시간 지남, 기다림 아님 가운데 무엇인지와 다시 실행 입력은 [쇼핑 구매 설계](../../connectors/purchase-flow/design.md) 의 "PR6 카드 한 장(서버)" 표가 갖는다. 카드 도구는 선언으로 정하는 일반 장치라 사이트 이름을 보지 않는다. 사람이 고르거나 다시 찾기를 누르면 커밋 뒤 사건으로 `SubtaskScheduler.requestResume` 을 부른다. 지금 넘기기와 승인의 변경 사건을 받는 자리(`ConnectorSubtaskResumeListener`)와 같은 길이다. 카드의 "취소" 와 구매 승인의 "그만두기" 는 줄 그만두기(`POST .../works/{workId}/subtasks/{subtaskId}/stop` 과 같은 서비스)를 부른다(스펙 DECISION59). 거꾸로 줄을 그만두거나 `replaces` 로 다시 할 때는 `SubtaskWaits.close` 가 넘기기와 승인에 더해 그 하위 작업의 열린 카드, 시간이 지난 카드, 결제 승인 전에 고른 카드를 끝낸다(구매 설계의 "그만두기와 다시 하기의 카드 정리"). 옛 카드가 다시 하는 줄을 기다림으로 막지 않는다.

**시간 지남**(스펙 DECISION60). `SubtaskWaitState` 에 `timedOut` 을 더한다. 시간 지남 기다림이 하나라도 있으면 참이다. `blocked()` 는 `human`, `executing`, `timedOut` 가운데 하나라도 참이면 참이라 실행 끝의 전이와 1분 훑기가 그 하위 작업을 `PAUSED` 에 두고 다시 실행하지 않는다. 저장 상태는 늘리지 않는다.

| 화면 값 | 계산 |
| --- | --- |
| 줄 상태 `TIMED_OUT` | `PAUSED` 이고 `human` 이 거짓이고 `timedOut` 이 참이다. 사람 손이 함께 있으면 확인 필요가 먼저다 |
| 카드 상태 `TIMED_OUT` | 확인 필요인 줄이 없고, 진행 중이나 기다리는 줄이 없고 결과 답을 쓰는 중도 아니며, `TIMED_OUT` 인 줄이 있다. 머리 글은 "시간이 지났어요" 다 |
| 위 막대 셈 | `TIMED_OUT` 인 줄은 "확인할 일" 에, `TIMED_OUT` 카드는 "맡긴 일" 에 세지 않는다(스펙 REQ9 개정) |

시간이 지나는 순간에 사건은 없다. 카드의 수명은 읽을 때 `expires_at` 으로 계산하므로(지금 `ProductOffer.statusAt`) 카드 응답이 읽을 때 정한다. 알림은 다시 보내지 않는다. 지금 승인 줄(`connector_action`)의 거절과 만료는 DECISION6 대로 끝난 기다림이고 이 규칙을 쓰지 않는다. 시간 지남은 고르기 카드와 구매 승인 카드에만 쓴다. 시간 지남인 줄의 "다시 찾기" 는 그 카드의 API(구매 설계의 다시 찾기)가 카드를 바꾸고 다시 실행을 청한다. 일 전체를 그만두는 길은 지금 카드 머리 그만두기 그대로다.

**단계 보기**(스펙 REQ14, DECISION61). `agent_report` 에 선택 칸 `steps`(불리언)를 더한다. 보고 JSON 에 함께 저장하고 카드 응답의 `subtasks[].report.steps` 로 보낸다. 모르는 값은 거짓이다. 도구 설명에 "칸이 차례로 하는 단계면 `steps` 를 참으로 두고, 일을 시작할 때 모든 칸을 `not_yet` 으로 한 번 남기고 단계가 끝날 때마다 다시 남긴다" 를 더한다. 어떤 일이 단계인지는 작업 지식과 모델이 정한다.

웹은 `steps` 가 참인 보고를 아래처럼 그린다. 거짓이면 지금 REQ11 의 칸 목록이다.

| 칸 | 그리는 모양 |
| --- | --- |
| `applied` 인 칸 | 체크와 칸 이름, 후 값 한 줄로 접는다. 누르면 전 값(취소선)과 후 값을 펼친다. 가린 칸은 이름과 상태만이다 |
| 반영하지 않은 첫 칸(지금 단계) | 줄이 진행 중이면 돌아가는 표시와 줄의 `progress.text`. 확인 필요나 시간 지남이면 펼친 채로 그 줄의 로그인, 넘기기, 승인, 질문 카드와 줄의 고르기 카드(`subtasks[].offerIds`)를 그 안에 그린다. 시간 지남이면 "다시 찾기" 와 "그만두기" 를 둔다. 줄이 실패면 빨간 표시와 실패 글이다 |
| 나머지 칸 | 빈 원과 흐린 이름 한 줄 |
| 카드 | 줄이 끝남이고 모든 칸이 `applied` 면 카드를 한 줄로 접고 "단계 보기" 로 펼친다. 반영하지 않은 칸이 남은 끝난 카드는 지금처럼 접지 않는다(DECISION46) |

보고의 칸에 선택 칸 `stage`(단계 종류 코드)를 더한다. 값의 목록과 뜻은 [쇼핑 구매 설계](../../connectors/purchase-flow/design.md) 의 "구매 단계 계약" 이 갖고, 웹은 플러그인 카드를 놓을 단계를 고르는 데만 쓴다. 종류가 맞는 단계가 없으면 위 표대로 지금 단계에 놓는다.

카드 응답의 줄에 `offerIds`(그 하위 작업의 실행이 띄운 고르기 카드 번호, 만든 차례)를 더한다. 웹의 고르기 카드 목록은 이 번호의 카드를 답 아래에 그리지 않고 그 줄 안에 그린다. 단계 보기가 아닌 줄은 지금 기다림 카드 자리(보고 아래, DECISION42)에 그린다.

### 함께 고치는 문서

스펙의 "범위" 가 적은 다른 기능의 규칙 변경은 그 규칙을 바꾸는 PR 이 함께 고친다.

| 고칠 문서 | 무엇을 | PR |
| --- | --- | --- |
| [휴대폰 기본 대화 스펙](../../chat/mobile-default-chat/spec.md) DECISION1, DECISION18, DECISION24, REQ3, DECISION21 와 [설계](../../chat/mobile-default-chat/design.md) 의 "맡긴 일 카드의 상태 모델" | 개정 줄로 이 스펙을 가리킨다. 30초 기준은 하위 작업이 하나인 일에만, 카드 하나는 일 하나, 하위 작업의 "다 했어요" 는 글 없이 이어 간다 | PR1 |
| [맡긴 일의 계획과 진행 스펙](../delegated-work/spec.md) DECISION6 | 같은 개정 줄. 질문 답이 이 설계의 다시 실행 자리를 쓴다는 것도 적는다 | PR1 |
| [대화 안 로그인](../../browser/in-chat-login/README.md) | 하위 작업의 로그인 끝과 다시 로그인은 글이나 대기 메시지 없이 이어 간다 | PR1 |
| [에이전트 팀 스펙](../agent-team/spec.md) REQ4, DECISION33 와 [README](../agent-team/README.md) 의 결과 도착 줄 | 위임 결과에는 결과 도착 줄과 "결과가 도착했어요" 알림 줄이 없다. 일이 아닌 예약 작업과 먼저 살펴보기의 위임도 같다(DECISION16) | PR1 |
| [비서 중심 대화 스펙](../../chat/assistant-hub/spec.md) REQ2, REQ10, DECISION26 | 결과는 일마다 결과 답 하나, `/` 스킬 맡기기도 하위 작업이 하나인 일이고 바쁠 때 줄을 선다. 예약 작업과 먼저 살펴보기의 위임 결과도 알림 줄 없이 전한다(DECISION16) | PR1 |
| [실행 기록과 한도](../execution/flow.md) "한도끼리의 관계" 와 [ADR-069](../../../adr/ADR-069-사용자별-동시-실행-한도는-열린-turn-과-도는-실행을-합쳐-사용자-잠금-하나-안에서-센다.md) 의 기본값 | 사용자 한도 5, 하위 작업 4자리, 하위 작업은 거절 대신 줄을 선다, 손자의 판정, 루트당 한도에서 하위 작업을 뺀다. ADR-069 는 값만 개정 줄로 적는다(rule-53) | PR1 |
| [에이전트 스킬](../agent-skill/flow.md) "다른 에이전트에게 맡기기" | 도구 표와 일 하나에 결과 답 하나 | PR1 |
| [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) | 새 테이블과 두 칸 | PR1 |
| [채팅 README](../../chat/chat/flow.md) 의 "맡긴 일 카드" | 큰 작업 카드와 줄, 결과 보기, 보고가 있는 끝난 카드는 접지 않음 | PR2-2, PR2-3 |
| [맡긴 일의 계획과 진행 스펙](../delegated-work/spec.md) REQ4, DECISION7 | 개정 줄로 이 스펙을 가리킨다. 일 카드의 작업 과정은 결과 아래 접히고 조작 줄은 목적으로 보인다 | PR2-3 |
| [질문 카드 스펙](../delegated-ask/spec.md) 의 범위 | 질문 카드가 일 카드 안에서 그때까지의 보고 아래에 뜬다 | PR2-3 |
| [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) | `report_text`, `report_key_id`, `work_title_text` 와 암호화 표, `agent_report` 가 실행 기록에 내용을 남기지 않는 도구라는 것 | PR2-1 |
| [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) | `execution_event.purpose_text`, `purpose_key_id` 와 암호화 표 | PR2-1b |
| [에이전트 스킬](../agent-skill/flow.md) "다른 에이전트에게 맡기기" | `agent_report` 도구와 `agent_delegate_steps` 의 `title` | PR2-1 |
| [사용자 브라우저](../../browser/user-browser/flow.md) 의 "대화 위 화면" | 위 막대 셈 | PR2 |
| [플러그인 도구 정책](../../connectors/connector-policy/flow.md) 의 "도구 호출 판정" | 브라우저 차례로 막는 단계 | PR3 |
| [대화 안 로그인 설계](../../browser/in-chat-login/design.md) 의 "PR1 로그인 탭과 잠금" | 로그인 탭과 잠금은 10분 그대로이고, 차례는 5분에 넘어가며 넘겨받은 쪽은 탭이 닫힐 때까지 기다린다. 사람의 원격 화면은 차례 줄 밖이다 | PR3 |
| [대화 안 로그인](../../browser/in-chat-login/flow.md) 의 "요구" 와 다시 로그인 | 비서 답의 로그인을 마치면 정해 둔 글이 사용자 메시지로 가지 않고 같은 답이 이어진다. 다시 로그인의 대기 메시지가 없어진다. [대화 안 로그인 스펙](../../browser/in-chat-login/spec.md) 의 해당 결정에 개정 줄을 단다 | PR4 |
| [에이전트 스킬](../agent-skill/flow.md) "다른 에이전트에게 맡기기" | 맡기기 전에 로그인 상태를 보는 도구 설명 | PR4 |
| 이 기능의 [흐름 문서](flow.md) 와 README | 고르기 카드 기다림, 시간 지남, 단계 보기 | 구매 PR6, PR7 |
| [채팅 README](../../chat/chat/flow.md) 의 "맡긴 일 카드" | 단계 보기와 시간이 지났어요 카드, 하위 작업이 띄운 상품 카드의 자리 | 구매 PR7 |
| [사용자 브라우저](../../browser/user-browser/flow.md) 의 "대화 위 화면" | 위 막대 셈에서 시간 지남을 뺀다 | 구매 PR7 |

## 실패와 일관성

- **같은 요청이 다시 온다.** `create_key` 유일 제약으로 일은 하나다. 걸린 쪽은 먼저 저장된 일을 다시 읽어 돌려준다. 트랜잭션 밖에서 다시 읽는다(지금 `agent_delegate` 와 같은 까닭, MySQL REPEATABLE READ).
- **넷이 함께 끝난다.** 전이는 사용자 잠금 안의 조건부 update 다. 마무리는 `work_finished_at` 조건부 update 를 바꾼 쪽 하나만 한다. 결과 출처는 전했다는 표시를 바꾼 줄 수로 한 번만 묶음을 연다(지금 [ADR-075](../../../adr/ADR-075-자동-turn-이-넘기는-결과는-전달-묶음-한-행과-마지막-시도로-남기고-사용자는-저장된-결과만-다시-전달한다.md) 규칙).
- **맡긴 답의 기다림과 자동 turn 이 겹친다.** 둘 다 전했다는 표시의 조건부 update 로 결과를 가져간다. 먼저 바꾼 쪽만 전하고 다른 쪽은 지금처럼 `ResultAlreadyDeliveredException` 으로 접는다. 자동 turn 이 접히면 묶음과 알림이 모두 되돌아가 일에는 맡긴 답 쪽 결과만 남고, 결과 출처는 그 일을 다시 내지 않는다(전할 실행 줄이 0줄이다).
- **시작했는데 실행 줄이 생기지 않는다.** `RUNNING` 으로 바꾼 뒤 서버가 내려가면 `current_execution_id` 가 새 실행을 가리키지 않는다. 훑기가 `RUNNING` 인데 `updated_at` 이 `submit-timeout` 보다 오래됐고 그 뒤 만든 실행이 없는 줄을 `WAITING`(`resumed_at` 적음)으로 되돌린다.
- **서버가 다시 뜬다.** 도는 실행은 지금 기동 정리([ADR-061](../../../../backend/docs/adr/ADR-061-control-plane-이-다시-뜨면-남은-실행의-상태를-hermes-에-물어-정하고-아직-도는-실행에는-다시-붙는다.md))가 끝을 정하고, 기동 직후 훑기가 끝난 실행의 하위 작업을 옮긴다. 차례 대기 줄은 DB 에 남아 다시 시작한다. 브라우저 차례는 위 "브라우저 차례(PR3)" 대로 다시 세운다.
- **사건을 놓친다.** `DelegationFinished`, 넘기기 닫기, 승인 끝의 사건을 받는 쪽이 실패해도 1분 훑기가 같은 판정(실행 끝의 전이, 다시 실행, 마무리)을 다시 한다. 판정은 DB 상태와 `SubtaskWaits` 의 답만 본다.
- **그만두기와 끝나기가 겹친다.** 그만두기가 먼저 `STOPPED` 로 바꾸면 실행 끝의 전이는 0줄을 바꾸고 끝난다. 실행이 먼저 끝나 `SUCCEEDED` 가 됐으면 그만두기는 그 줄을 건너뛰고 뒤의 줄만 그만둔다. `STOPPED` 로 바꾼 순간 4자리가 비지만 그 실행은 몇 초 더 돌 수 있다. Hermes 쪽 동시 수는 사용자 실행 한도가 실행 줄로 세므로 넘치지 않는다.
- **하위 작업이 승인과 넘기기를 함께 기다린다.** 둘 다 끝나야 다시 실행한다. 넘기기가 닫힌 `WAITING` 승인만 남았으면 다시 실행해 `approval_resume` 을 부르게 한다.
- **다시 실행할 session 이 Hermes 에서 사라졌다.** 실행이 실패로 끝나 하위 작업이 `FAILED` 다. 결과 답이 무엇을 못 했는지 말한다.
- **넘기기 알림을 잃었다.** 기다릴 것이 없어 `SUCCEEDED` 가 되고 "로그인이 필요해요" 같은 답이 결과로 간다. 결과 답이 사람에게 알린다. 지금 [넘기기 알림을 잃는 경우](../../chat/mobile-default-chat/design.md) 와 같은 한계다.
- **PR3 의 막힌 하위 작업이 끝나기 전에 차례를 받는다.** 막는 글을 받은 모델이 마무리하는 몇 초 사이 앞 차례가 풀려도, 이 실행에서 막힌 뒤 통과한 브라우저 호출이 없으므로 `BROWSER_WAIT` 로 옮기고 받은 차례로 곧 다시 실행한다. 막는 글이 결과로 넘어가지 않는다.
- **배포 순서.** 각 PR 은 Control Plane 과 웹을 함께 배포한다. 닫기 답 `RESUMED` 는 지금 웹이 이미 받는다. 마이그레이션은 테이블과 칸을 더하기만 해서 직전 이미지로 되돌려도 옛 코드가 돈다. 다만 되돌린 동안 저장된 일의 차례 대기 줄은 시작하지 않고, 다시 올리면 훑기가 이어서 시작한다. 되돌린 동안 옛 웹은 일 카드를 버린다.

## 검증 전략

| ID | 경계와 환경 |
| --- | --- |
| REQ1 | 통합 테스트(실제 HTTP MCP): `agent_delegate_steps` 로 셋을 맡기면 줄 셋과 `after` 가 저장되고, 같은 호출이 다시 오면 같은 일이다. 9개, 순환, 없는 `key`, 다른 일이나 그만둔 하위 작업을 가리키는 `after` 는 저장하지 않고 거절한다. `agent_delegate` 와 `/` 스킬 맡기기는 하위 작업 하나인 일이다. 인자 없는 `agent_status` 가 이 대화의 마무리하지 않은 일을 준다. 나누는 판단은 배포 뒤 품질 묶음 `multi-task-card`(스펙 REQ1 의 세 문장)로 본다 |
| REQ2 | 통합 테스트(`DelegatedTaskCardsTest` 확장): 하위 작업 둘 이상인 일은 저장 직후 카드이고 `subtasks` 가 셋이다. 하나인 일은 30초 전에는 카드가 아니고 `recheckAt` 이 일을 만든 시각 뒤 30초다. 브라우저 테스트(넓은 화면, 360px, PR2): 맡긴 답 아래에 카드와 세 줄이 보이고 상태가 바뀌어도 대화의 메시지 수가 그대로다 |
| REQ3 | 통합 테스트: 카드 둘에 여섯을 맡기면 `RUNNING` 넷, `WAITING` 둘이고 하나가 끝나면 먼저 맡긴 것이 시작한다. 넷이 도는 동안 사람 turn 이 받아들여지고, 하위 작업의 손자가 돌아도 받아들여진다. `PAUSED` 가 되면 기다리던 줄이 시작한다. 사용자 한도에 닿거나 가짜 Hermes 가 429 를 주면 실패 없이 `WAITING` 으로 돌아가고 다음 훑기에 시작한다. 하위 작업 셋과 손자 하나가 돌면 넷째 하위 작업은 차례 대기로 남고 사람 turn 은 받아들여진다. 하위 작업 넷이 돌 때 손자는 `BUSY` 로 거절되고 사람 turn 은 받아들여진다. 하위 작업 둘이 돌 때 손자는 `TOO_MANY_CHILDREN` 을 받지 않는다. 앞 줄이 실패하면 4자리가 차 있어도 뒤 줄이 바로 `SKIPPED` 가 되고 일이 마무리된다. 단위 테스트: 차례 순서(다시 줄 선 것 먼저) |
| REQ4 | 통합 테스트(가짜 Hermes): 두 조회가 끝나기 전 가계부 줄은 앞 작업 대기이고, 끝나면 시작하며 가짜 Hermes 가 받은 입력에 두 결과가 `<external-data>` 안에 있다. 그 사이 대화 메시지가 늘지 않는다. 앞 줄 실패면 뒤 줄은 `SKIPPED` 이고 일이 마무리된다 |
| REQ5 | 통합 테스트: 하위 작업 실행이 로그인 넘기기를 남기고 끝나면 `PAUSED`, 카드는 확인 필요, 알림이 하나 생긴다. 닫기 API 가 `RESUMED` 를 주고 같은 session 두 칸으로 새 실행이 생기며 대화 메시지가 늘지 않는다. "그만할래요" 도 `RESUMED` 이고 그 줄이 `STOPPED` 다. 저장한 로그인으로 다시 로그인하면 대기 메시지 없이 이어 간다. 승인한 실행이 끝나면 그 결과 글로 이어 가고 자동 turn 이 열리지 않는다. 넘기기가 닫힌 `WAITING` 승인이면 이어 간 실행의 `approval_resume` 이 같은 하위 작업의 줄만 고른다. 넘기기를 닫은 뒤 보낸 상관없는 사람 turn 이 일 카드에 묶이지 않는다. 하위 작업 실행이 끝나기 전에 사람이 로그인을 마치거나 승인한 실행이 끝나면, 실행 끝에 `SUCCEEDED` 가 아니라 다시 실행되고 그 입력에 끝난 기다림이 들어 있다. 같은 기다림의 결과가 두 번 넘어가지 않는다. 카드 상태 계산 단위 테스트(줄 상태 조합마다) |
| REQ6 | 통합 테스트: 셋이 차례로 끝나도 자동 turn 은 마지막에 하나이고 알림 줄이 없다. 일부 실패여도 하나다. 끝남이 없는 일은 자동 turn 이 없다. 기다리는 줄만 그만둬 일이 끝나도 마무리된다. 맡긴 답의 기다림 안에 끝나면 자동 turn 이 없다. 독립된 일 둘이 함께 끝나면 자동 turn 이 둘이다. 하위 작업 실행이 끝난 뒤 끝난 손자의 답이 결과 답 입력과 묶음 항목에 들어간다. 예약 작업 turn 이 맡긴 위임의 결과도 알림 줄 없이 전한다. 결과 답이 실패하거나 자동 turn 상한에 닿으면 묶음이 `FAILED` 이고 카드가 끝남이며 다시 전달로 받는다. 브라우저 테스트(PR1 마지막 단계): 일 카드가 지금 카드 모양으로 보이고 다시 전달 단추가 카드에 있다. 브라우저 테스트(PR2): 끝난 줄을 펼치면 결과가 보이고 "결과 보기" 가 결과 답으로 간다 |
| REQ7 | 통합 테스트: 줄 그만두기가 그 줄과 뒤의 줄만 `STOPPED` 로 바꾸고 나머지는 돈다. 카드 머리 그만두기 뒤 결과 답이 없다. `agent_stop` 의 `subtask_id` 로 그만둔 줄과 `replaces` 로 다시 하는 줄의 `PENDING` 승인도 거절되고 `WAITING` 승인도 끝난다. 비서의 대화 turn 이 부른 `approval_resume` 은 하위 작업의 `WAITING` 줄을 고르지 않는다. 다른 대화의 `work_id`, `subtask_id` 는 없는 번호와 같은 답이다. `replaces` 가 끝난 줄도 같은 자리에서 다시 하고 뒤 줄도 새 결과로 다시 하며, 그 사이 일이 마무리되지 않는다. 마무리한 일에 더하기는 거절된다. 승인한 실행이 도는 줄은 바꾸지 않는다. 브라우저 테스트(PR2): 단추와 확인 창 |
| REQ8 | 단위 테스트(`BrowserTurnsTest`): 먼저 청한 순서, 로그인 쥐기와 5분 뒤 놓기, 놓은 뒤 로그인을 마치거나 다시 "로그인하기" 를 누르면 기다리는 줄의 맨 앞(쥔 쪽 뒤), 로그인 잠금이 남은 동안 넘겨받은 쪽이 기다리고 풀리면 다시 받기, 사람 잠금은 차례를 넘기지 않기, 질문 대기는 놓기, 받은 차례를 시작하지 못하면 놓기, turn 이 닫히거나 하위 작업을 그만두면 줄에서 빠지기, 넘겨받고 쓰지 않은 turn 열쇠를 놓기. 통합 테스트: 브라우저 플러그인을 쓰는 하위 작업 둘이면 하나가 막히고 `BROWSER_WAIT` 가 됐다가 앞이 끝나면 이어 간다. 막힌 실행이 끝나기 전에 차례가 풀려도 `BROWSER_WAIT` 를 거쳐 이어 간다. 사람의 turn 은 `browser_turn_wait` 로 기다리고 작업 과정에 앞에 선 수가 보인다. 예약 작업 turn 도 같은 줄에 선다 |
| REQ9 | Node 테스트(`task-card.test.ts`): 카드 응답으로 "맡긴 일 N건" 과 "확인할 일 N건" 을 센다. 브라우저 테스트: 하위 작업 셋인 카드가 돌면 "맡긴 일 1건 진행 중", 둘이 로그인과 승인을 기다리면 "확인할 일 2건" |
| REQ11 | 통합 테스트(실제 HTTP MCP, PR2-1): 하위 작업의 실행이 `agent_report` 를 부르면 카드 응답의 그 줄에 보고가 보이고, 다시 부르면 바뀐다. 손자와 일이 아닌 실행의 호출은 거절되고 저장되지 않는다. 모르는 `kind` 는 빈 값, `https` 가 아닌 주소는 버려진다. 반영하지 않은 칸이 남은 끝난 일은 `partial` 이 참이다. Node 테스트(PR2-3): 보고로 칸 셈, 알약 색, 기본 아이콘을 정한다. 브라우저 테스트(넓은 화면, 360px, PR2-3): 시안의 LinkedIn 예시 보고로 머리, 맨 앞, 칸 목록(취소선 전 값), 두 단추가 보이고, 보고가 없는 일은 결과 글만 보인다 |
| REQ12 | 통합 테스트(PR2-1): `sensitive` 칸과 이메일, 전화번호, 카드 번호, 계좌번호, 주민등록번호 형식이 든 전후 값은 저장된 보고와 카드 응답에 남지 않는다. 금액("12,800원")과 날짜("2026-12-05")가 든 전후 값은 그대로 남는다. `agent_report` 의 인자와 결과는 실행 사건에 남지 않는다. `replaces` 로 끝난 줄을 다시 하면 그 줄의 보고가 비고, 사람 손을 마치고 이어 갈 때는 멈출 때의 보고가 남는다. 보고 없이 도구만 부르고 끝난 하위 작업은 보고가 비고 조작 수만 있다. 통합 테스트(PR2-1b): `purpose` 를 준 조작의 줄 API 응답에 목적이 보이고, 가림 규칙에 걸린 글은 가려진다. 다른 대화의 줄 API 는 없는 번호와 같은 답이다. 브라우저 테스트(PR2-3): 승인을 기다리는 줄에서 보고 아래에 승인 카드가 보이고, `작업 과정 보기(조작 N번)` 를 펼치면 목적 문장이 보인다. 보고를 부르는지는 배포 뒤 품질 묶음 `multi-task-card` 문항으로 본다 |
| REQ13 | 브라우저 테스트(PR2-3): 하위 작업 셋인 카드의 맨 위에 일 이름과 셈, 줄마다 아이콘과 결과 한 줄이 보이고, 줄을 펼치면 그 줄의 칸 목록이 보인다. 확인 필요인 줄은 펼쳐져 있다 |
| REQ14 | 단위 테스트(카드 상태 계산): 시간 지남 줄과 다른 줄의 조합마다 줄 상태와 카드 상태. 통합 테스트: 그만두거나 `replaces` 로 다시 한 줄의 열린 카드와 시간이 지난 카드가 끝나 다시 하는 줄이 그 카드로 멈추지 않고, 그만둔 줄의 카드를 고르면 거절된다. 통합 테스트(가짜 Hermes, 구매 PR6): 하위 작업이 고르기 카드를 띄우고 끝나면 `PAUSED` 이고 줄이 확인 필요다. 카드 수명이 지나면 같은 `PAUSED` 로 남고 1분 훑기가 다시 실행하지 않으며 줄이 `TIMED_OUT` 이다. 다시 찾기 뒤 다시 실행된다. `steps` 가 참인 보고가 카드 응답에 온다. Node 테스트(구매 PR7): 위 막대 셈에서 시간 지남을 뺀다. 브라우저 테스트(넓은 화면, 360px, 구매 PR7): 단계 보기의 접힘과 펼침, 지금 단계 안의 고르기 카드, 끝난 카드의 접힘 |
| REQ10 | 통합 테스트(가짜 Hermes, PR4): 비서 turn 이 만든 로그인 넘기기를 닫기 API 로 닫으면 `RESUMED` 이고, 사용자 메시지가 늘지 않으며 같은 session 으로 이어 가는 turn 이 열리고 그 답이 앞 답의 이어짐으로 표시된다. 저장한 로그인으로 다시 로그인해도 대기 메시지 없이 같다. 이어 가는 turn 이 일을 만들면 카드의 `answerExecutionId` 가 그 turn 이다. 브라우저 테스트(넓은 화면, 360px): 로그인 카드를 마치면 내 메시지 없이 같은 답 아래에 카드가 생긴다. 맡기기 전에 로그인 상태를 보는지는 배포 뒤 품질 묶음 `multi-task-card` 문항으로 본다 |

실제 Hermes 에서 같은 session 으로 다시 실행했을 때 맡은 에이전트가 앞의 읽은 것과 로그인 상태를 이어 가는지는 묶음 문항으로 볼 수 없어 PR1 배포 뒤 사람 계정으로 한 번 왕복해 본다(AGENTS.md "배포 뒤 기능 묶음을 돌려 보고, 묶음으로 못 보는 것만 왕복시켜 본다").

## PR 나눔

스펙 DECISION13 의 세 PR 순서를 따른다. PR1 은 운영 코드 상한(1,500줄, `scripts/pr/pr-size.mjs`)을 넘을 것으로 어림해 plan 이 아래 경계로 단계별 PR 로 나눈다(DECISION7). 일을 만드는 길(도구와 `/` 스킬)은 마지막 단계가 켜고, 그 전 단계는 테스트로만 일을 만든다. 그래서 단계마다 배포해도 지금 동작이 깨지지 않는다.

| PR | 범위 | 선행 | 검증 | 운영 코드 어림 |
| --- | --- | --- | --- | --- |
| PR1-1 저장과 차례 | 마이그레이션(테이블, 두 칸), 하위 작업 줄과 상태, 차례 정하기와 4자리, 사용자 한도 5, 손자를 4자리에 세기와 `BACKGROUND_CHILD` 판정, 루트당 한도에서 하위 작업 빼기, 앞 결과 넘기기, 실행 끝의 전이(`SUCCEEDED`, `FAILED` 와 뒤 줄 `SKIPPED`, `HERMES_BUSY`, `STOPPED`), 일의 마무리 표시, 훑기, 위임 결과 직접 조회에서 `subtask_id` 가 있는 줄 빼기 | 이 설계 | REQ3, REQ4 의 통합 테스트 | 1,300줄 |
| PR1-2 멈춤과 이어 가기, 그만두기 | `SubtaskWaits` port 와 `connector` 구현, `PAUSED` 전이, 다시 실행 청하기(`SubtaskScheduler.requestResume`)와 부르는 곳 전부(넘기기와 승인의 변경 사건 하나로 받음), 승인 결과와 `approval_resume` 의 하위 작업 구분, 줄과 일 그만두기 API, 넘기기의 그만할래요와 맡긴 답의 중지(`WAITING` 승인 끝내기 포함). `agent_stop` 의 `subtask_id` 와 `replaces` 는 PR1-3 이 같은 그만두기로 부른다 | PR1-1 | REQ5 의 이어 가기, REQ7 의 처리 | 1,300줄 |
| PR1-3 결과 답과 카드 | `WorkResultSource` 와 따로 전하는 자동 turn, 열 수 없는 일의 `FAILED` 묶음, 늦게 끝난 손자의 결과 넣기, 카드 응답의 일 카드와 상태 계산, 카드가 되는 때, `bind` 제외, 일 그만두기 답의 카드 | PR1-2 | REQ2 의 서버 판정, REQ5 의 카드 상태, REQ6 의 결과 답 | 1,276줄(실측) |
| PR1-4 알림 줄과 웹 | 일과 일이 아닌 위임의 알림 줄 없애기와 다시 전달 단추 자리(결과 답 아래, 대화 끝), 웹 파서와 카드 열쇠, 그만두기 경로, 카드의 다시 전달 단추, 그 동작의 함께 고치는 문서 | PR1-3 | REQ2, REQ6 의 브라우저 테스트 | 600줄 |
| PR1-5 일 만들기 서비스 | 하위 작업 목록 검사와 저장(`WorkDelegations`), 열린 일에 더하기, `replaces` 의 같은 자리 다시 하기, 압축 때 하위 작업의 `runtime_session_id` 바꾸기, 맡긴 답이 없는 하위 작업의 부모 없는 실행. 일을 만드는 길은 아직 켜지 않는다 | PR1-4 | REQ1, REQ7 의 서비스 판정 | 1,200줄(실측) |
| PR1-6 켜기 | `agent_delegate_steps`, `agent_delegate` 와 `/` 스킬이 일을 만들기, `agent_status` 와 `agent_stop` 의 새 인자, 맡긴 답의 일 단위 기다림과 [ADR-20261121 / delegate-wait](../../../../backend/docs/adr/ADR-20261121-delegate-wait.md) 부분 대체, `/` 스킬 일 카드를 질문 아래에 두기, 나머지 함께 고치는 문서, 품질 묶음 `multi-task-card` | PR1-5 | REQ1, REQ2 의 `/` 스킬 카드, REQ6 의 맡긴 답 안 결과 | 800줄 |
| PR2-1 결과 보고 서버 | `agent_report` 도구와 검사, 가림과 저장(`report_text`), `agent_delegate_steps` 의 `title`(`work_title_text`), 카드 응답의 보고와 머리 값, 조작 수, 품질 묶음 문항 | PR1 전부 | REQ11, REQ12 의 통합 테스트 | 1,050줄(실측) |
| PR2-1b 조작 목적과 줄 읽기 API | 브라우저 도구의 `purpose` 와 저장(`execution_event.purpose_text`), 줄 결과 읽기 API(`GET .../works/{workId}/subtasks/{subtaskId}/result`)와 작업 과정 API(`.../steps`) | PR2-1 | REQ12 의 목적과 줄 API 통합 테스트 | 600줄 |
| PR2-2 큰 작업 카드 화면 | 큰 작업 카드와 줄, 줄 상태 문구와 머리 셈, 줄 펼치기와 결과 글, 줄과 머리의 그만두기 단추, 위 막대 셈 | PR2-1b | REQ2, REQ5 의 줄 상태, REQ6 의 줄 결과, REQ7 의 단추, REQ9 의 브라우저 테스트 | 800줄 |
| PR2-3 결과 보기 화면 | 머리의 일부 끝남과 지난 분, 맨 앞, 바뀐 칸 목록, 행동 단추, 접힌 작업 과정, 일 이름과 줄의 결과 한 줄, 멈춘 줄의 보고 아래 카드, 함께 고치는 문서 | PR2-2 | REQ11, REQ12, REQ13 의 브라우저 테스트 | 700줄 |
| PR3 브라우저 차례 | `BrowserTurns` 와 사건, 판정과 브라우저 도구의 차례 청하기, 막힘 기록과 `BROWSER_WAIT`, `browser_turn_wait`, 로그인 쥐기와 5분 뒤 놓기, 로그인 잠금이 남은 동안 넘겨받은 쪽 기다리기 | PR1 전부(PR2 와 순서 무관) | REQ8 | 1,000줄 |
| PR4 비서의 먼저 로그인 | 비서 답의 넘기기가 닫히면 사용자 메시지 없이 이어 가는 turn, 다시 로그인의 대기 메시지 없애기, 이어진 답 표시와 웹이 글을 보내지 않기, 맡기기 전에 로그인 상태를 보는 도구 설명과 품질 묶음 문항, 대화 안 로그인 문서 | PR1 전부(PR2, PR3 와 순서 무관) | REQ10 | 600줄 |

### 2026-12-05 개정의 영향

| PR | 영향 |
| --- | --- |
| PR1-1 부터 PR1-4(머지함) | 없다. 하위 작업 도중의 로그인을 카드 안에서 받고 조용히 이어 가는 것(스펙 DECISION33)은 PR1-2 가 만든 그대로다 |
| PR1-5(머지함) | 코드 영향은 없다. 일 만들기 서비스는 로그인을 다루지 않는다. 스펙의 REQ2, REQ7, DECISION31, DECISION32 는 PR1-5 가, REQ5, REQ8, REQ10, DECISION33 부터 DECISION36 은 이 개정이 고쳤고 둘 다 머지됐다. PR1-5 는 켜기를 PR1-6 으로 뗐다 |
| PR1-6 켜기 | `agent_delegate_steps` 와 `agent_delegate` 의 도구 설명에 "맡기기 전에 로그인 상태를 본다" 를 PR4 가 더한다. PR1-6 만 배포된 동안 비서가 먼저 로그인을 받으면 지금처럼 "다 했어요" 메시지와 새 답이 생긴다 |
| PR2 화면 | 없다. 줄의 확인 필요와 로그인 카드는 하위 작업 도중의 로그인(드문 예외)에만 보인다 |
| PR2 결과 보기(시안 개정) | PR2 를 PR2-1 부터 PR2-3 으로 나눈다. 결과 보고 서버가 늘어 한 PR 이 운영 코드 상한을 넘는다. `agent_delegate_steps` 의 `title` 은 PR1-6 이 그 도구를 켠 뒤 PR2-1 이 더한다 |
| PR3 브라우저 차례 | 로그인을 쥐는 기한이 10분에서 5분으로 줄고, 로그인 잠금이 남은 동안 넘겨받은 쪽을 기다리게 하는 단계와 사람 잠금은 차례를 넘기지 않는다는 판정이 더해진다. 비서가 먼저 받는 로그인도 지금 표의 "사람의 turn" 줄로 차례를 쥔다 |
| PR4(새것) | 비서의 먼저 로그인과 그 뒤 조용히 이어 가기 |

### 2026-12-07 개정의 영향

| PR | 영향 |
| --- | --- |
| 이미 머지한 PR | 코드 영향은 없다. 지금은 상품 카드를 기다림으로 보지 않아 카드가 열린 동안 하위 작업이 끝남이 된다. 구매 PR6 이 이 절의 일반 규칙과 함께 고친다 |
| 구매 PR6 서버 | `ConnectorSubtaskWaits` 의 고르기 카드 읽기, `SubtaskWaitState.timedOut`, 줄과 카드 상태 `TIMED_OUT`, 카드 응답의 `offerIds`, `agent_report` 의 `steps` |
| 구매 PR7 웹 | 단계 보기, 줄 안의 고르기 카드, 시간이 지났어요 카드와 위 막대 셈 |

PR1-3 이 상한에 가까워 plan 이 도구 켜기와 문서를 뗐고, 구현 중 실측이 상한의 80% 를 넘어 알림 줄 없애기와 웹도 뗐다(PR1-4, PR1-5). PR1-5 도 실측이 상한의 80% 에 닿아 일 만들기 서비스까지만 하고 켜기를 PR1-6 으로 뗐다. PR1-3, PR1-4 는 일을 테스트로만 만들어 배포해도 지금 동작이 깨지지 않는다. 일을 만드는 길은 웹이 일 카드를 그린 뒤 마지막 단계가 켠다.

## 결정

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| Control Plane 이 비서가 정한 하위 작업 목록과 앞뒤를 저장해 차례대로 시작한다 | architecture | PR1-1 이 backend ADR 을 새로 쓰고 [ADR-20261204 / agent-boundary](../../../adr/ADR-20261204-agent-boundary.md)(옛 ADR-017)의 "workflow engine 이 되지 않는다" 를 부분 대체로 적는다. 스펙 DECISION10 이 비서를 다시 부르지 않고 저절로 시작하기를 골라 생긴 결정이다 | 이 설계의 "차례 정하기", 코드 |
| 맡긴 일의 결과는 일 하나가 모두 끝났을 때 결과 답 하나로 전한다 | architecture | PR1-3 이 [ADR-20261204 / work-result-answer](../../../../backend/docs/adr/ADR-20261204-work-result-answer.md) 를 쓰고 [ADR-040](../../../../backend/docs/adr/ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md) 과 ADR-075 를 부분 대체로 적었다. 맡긴 답의 기다림을 일 단위로 바꾼 PR1-6 이 [ADR-20261121 / delegate-wait](../../../../backend/docs/adr/ADR-20261121-delegate-wait.md) 에 부분 대체 개정 줄을 적었다 | 이 설계의 "일 하나의 결과 답" |
| 브라우저를 쓰는 실행은 사용자마다 한 줄에 서서 한 건씩 쓴다 | architecture | [ADR-20261205 / browser-turn](../../../../backend/docs/adr/ADR-20261205-browser-turn.md). 판정 자리와 메모리 줄, 짧게 기다리는 도구를 고른 까닭과 같은 profile 호출이 뒤에 서는 위험, 차례(5분)와 로그인 탭(10분)이 따로인 까닭을 남긴다. [ADR-20261116 / browser-lock](../../../adr/ADR-20261116-browser-lock.md) 의 사람 잠금은 그대로이고 차례 줄 밖이다 | 이 설계의 "브라우저 차례(PR3)" |
| 비서 답의 로그인을 마치면 사용자 메시지 없이 같은 답이 이어진다 | architecture | 필요 없음. 지금 읽기 전용 대화가 쓰는 서버 이어 가기 길을 모든 대화로 넓히는 것이고 새 경계나 계약을 만들지 않는다 | [대화 안 로그인](../../browser/in-chat-login/README.md) |
| 하위 작업을 새 테이블 한 줄로 둔다 | architecture | 필요 없음. 테이블을 더하는 기준과 DECISION1 의 근거로 충분하고 [`data-schema.md`](../../../../backend/docs/data-schema.md) 가 칸을 갖는다 | `data-schema.md` |

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 하위 작업의 저장 | 새 테이블 `delegated_subtask` 하나. 일의 값은 같은 일의 줄마다 적고, 결과 답은 `result_delivery.work_id`, 실행은 `agent_execution.subtask_id` 로 가리킨다 | 작성자(위임) | 코디네이터가 사용자 위임으로 정했다(2026-12-04 밤). 사용자가 다음 날 아침 다시 확인한다. 하위 작업은 시작 전 상태와 순서가 있고 실행 기록과 1:N 이며 수명이 달라 테이블을 더하는 기준에 든다. 실행 줄에 담으면 사용량, 비용 합계, 기동 정리가 시작하지 않은 일을 실행으로 센다. 일의 값은 대부분 처음 한 번 적고, 바뀌는 둘(`work_stopped_at`, `work_finished_at`)도 비었을 때 한 번 일의 모든 줄에 적어 테이블 둘(일과 하위 작업)로 나눌 만큼 따로 바뀌지 않는다. 맡긴 답의 실행 줄에 JSON 으로 두는 안은 넷이 함께 끝날 때 한 줄을 잠가야 하고 사용자의 기다리는 줄을 색인으로 찾지 못해 고르지 않았다 |
| DECISION2 | 하나를 맡기는 길 | `agent_delegate` 와 `/` 스킬 맡기기도 하위 작업이 하나인 일을 만든다. 여럿은 새 도구 `agent_delegate_steps` 다 | 작성자 | 스펙 DECISION12, DECISION24, DECISION26, DECISION30 이 하나인 카드에도 같은 규칙을 정했다. 한 도구에 두 모양의 인자를 받으면 모델이 틀린 조합을 보내기 쉽다 |
| DECISION3 | 대화로 하위 작업을 고칠 때 | `agent_delegate_steps` 의 단계마다 `replaces` 로 그 하위 작업을 같은 자리에서 다시 하고, 새 단계 더하기와 한 트랜잭션에서 한다. 끝난 줄도 다시 한다(스펙 DECISION32). 고칠 일의 번호는 인자 없는 `agent_status` 로 얻는다 | 사용자 2026-12-04 | 처음 안은 작성자가 정했고 2026-12-04 사용자가 개정했다. 고치기와 더하기를 도구 두 번으로 하면 그 사이 일이 마무리되어 결과 답이 먼저 열린다. session 이력은 압축되면 번호를 잃는다. 처음에는 그만두고 새 줄을 더하기로 했지만, 끝난 줄이면 옛 결과가 결과 답에 섞여 사용자가 같은 자리에서 다시 하기로 바꿨다 |
| DECISION4 | 사람 손을 마친 하위 작업을 이어 가는 방법 | 같은 맡은 에이전트로, 하위 작업이 쓰던 Hermes session 두 칸에 정해 둔 글을 보내 새 실행을 연다. 대화에 메시지를 남기지 않는다 | 작성자 | 지금 대화 turn 이 session 을 이어 가는 길(`RunSession`)과 같다. 맡은 에이전트가 앞에서 읽은 것을 이어 쓴다. 맡긴 일의 계획과 진행 스펙의 질문 답(REQ2)도 같은 자리를 쓴다 |
| DECISION5 | 넘기기의 "그만할래요" 를 하위 작업에서 눌렀을 때 | 로그인 넘기기는 그 하위 작업 줄만 그만두고 뒤에 이어지는 줄은 `WAITING` 으로 남긴다. 2026-12-07 사용자 개정: 뒤 줄은 그 줄을 결과 없는 끝난 앞 작업으로 보고 곧바로 시작하며, 입력에 로그인을 그만둬 결과가 없다는 안내를 받는다. 일은 다른 줄이 끝나는 대로 마무리되고 결과 답이 열린다. 그 밖 넘기기는 그 줄과 뒤에 이어지는 줄을 그만둔다. 닫기 답은 `RESUMED` 다. API 결과가 `STOPPED` 일 때만 서버가 알림 줄을 남기고, 웹은 `CONTINUE` 일 때만 글을 보낸다 | 사용자 2026-12-04 | 2026-12-05 개정. 그 밖 넘기기의 처리는 사용자가 작성자에게 맡겨(위임) 정했다. 로그인 범위는 [대화 안 로그인 설계](../../browser/in-chat-login/design.md) 의 "PR8 로그인에서 기다리던 작업만 그만두기" 와 스펙 DECISION91 이다. 옛 근거 "`STOPPED` 를 주면 웹이 글을 보낸다" 는 지금 `handoffCloseSends` 와 다르다. 웹은 `CONTINUE` 일 때만 글을 보낸다. `RESUMED` 인 이유는 서버 알림 줄을 남기지 않으려는 것이다. 그 밖 넘기기는 2026-12-04 위임 결정을 유지한다. 하위 작업의 넘기기는 대화에 글을 보내지 않는다(스펙 DECISION26) |
| DECISION6 | 하위 작업의 승인이 거절되거나 만료됐을 때 | 같은 하위 작업을 "다시 시도하지 말고 지금까지 한 것으로 마무리한다" 는 글로 이어 간다 | 작성자(위임) | 코디네이터가 사용자 위임으로 정했다(2026-12-04 밤). 사용자가 다음 날 아침 다시 확인한다. 이어 가지 않으면 그 줄이 끝나지 않는다. 그만둠으로 바로 접으면 그때까지 한 것이 결과에 남지 않는다. 다시 시도를 막는 글은 돈과 권한을 보수적으로 다루는 사용자 원칙을 따른다. 개정(2026-12-06): 승인한 동작의 실패와 모르는 결과 뒤에는 다른 방법이나 다시 할지를 질문 카드로 물을 수 있다. 거절과 만료는 그대로다([맡은 에이전트의 질문 카드 스펙](../delegated-ask/spec.md) DECISION17) |
| DECISION7 | PR1 의 단계 나눔 | 저장과 차례, 멈춤과 이어 가기와 그만두기, 결과 답과 카드와 켜기의 셋으로 나누고, 일을 만드는 길은 마지막 단계가 켠다 | 작성자 | 운영 코드 상한(AGENTS.md "머지는 PR 로 한다")을 넘는다. 결과 답과 웹 파서가 바뀌기 전에 일을 켜면 결과가 끝날 때까지 비서에게 가지 않고 카드도 사라지는 중간 상태가 생긴다 |
| DECISION8 | PR2 전의 카드 모양 | PR1 의 마지막 단계가 웹 파서만 고쳐 일 카드 하나가 지금 카드 모양으로 보이고 상태는 일의 상태다. 하위 작업마다 카드를 만들지 않는다 | 작성자 | 지금 웹 파서는 `taskId` 가 빈 카드를 버려 웹을 고치지 않고는 일 카드가 보이지 않는다. 하위 작업마다 카드를 만들면 PR2 에서 다시 합쳐야 한다 |
| DECISION9 | 카드 응답에서 일 카드를 가리키는 번호 | 새 칸 `workId` 와 새 경로 `/works/{workId}` 다. `taskId` 는 비운다 | 작성자 | 일 번호와 실행 번호는 다른 테이블의 번호라 같은 칸에 두면 그만두기가 엉뚱한 카드를 고를 수 있다 |
| DECISION10 | 사용자 실행 한도와 하위 작업 자리 | `user-execution.max-running` 을 5로, 새 값 `delegation.max-running-subtasks` 를 4로 둔다. 4자리는 하위 작업 자신과 손자의 도는 실행을 함께 센다. 손자는 `BACKGROUND_CHILD` 판정을 받고 닿으면 지금처럼 거절된다. 루트당 위임 한도는 하위 작업 자신의 실행을 세지 않고 손자를 하위 작업 안에서 센다 | 작성자 | 스펙 DECISION5 의 "대화 한 자리" 를 지금 계산을 바꾸지 않고 만든다. 손자를 4자리 밖에 두면 하위 작업 셋과 손자 하나 뒤에 넷째 하위 작업이 마지막 자리를 먹어 사람의 글이 거절된다. 하위 작업 실행이 대화 자리를 남기는 판정을 받게 하는 안은 맡긴 답이 도는 동안 하위 작업이 셋까지만 돌아 고르지 않았다. 하위 작업은 같은 루트의 자식이라 지금 루트당 한도를 두면 손자가 모두 막힌다. 손자까지 줄을 세우면 하위 작업 안의 기다림이 사람에게 보이지 않는 곳에 쌓인다 |
| DECISION11 | 브라우저 차례를 청하는 자리 | 플러그인 도구 호출 판정(선언에 `owner_browser_env` 가 있는 플러그인)과 Control Plane 브라우저 도구 | 작성자 | 모든 실행의 브라우저 호출이 이미 이 두 자리를 지나고 실행과 사용자를 안다. 중계 연결은 어느 실행인지 모른다 |
| DECISION12 | 차례를 기다리는 하위 작업 밖의 실행 | 막는 글로 새 MCP 도구 `browser_turn_wait` 를 부르게 하고, 그 도구가 짧은 상한(20초 안팎)까지 기다리며 작업 과정에 앞에 선 수를 보인다. 모델이 되풀이해 부른다 | 작성자 | 도구 판정은 hook 제한 시간(3초) 안에 답해야 해 그 안에서 기다릴 수 없다. fos-ctx 를 바꾸지 않는다(rule-66). 긴 상한은 같은 profile 의 다른 MCP 호출을 그만큼 세운다. 대화를 거절하거나 하위 작업으로 넘기는 안은 스펙 DECISION28 이 고르지 않았다 |
| DECISION13 | 브라우저 차례 줄을 두는 곳 | Control Plane 메모리. 다시 뜨면 `BROWSER_WAIT` 줄로 다시 세운다 | 작성자 | 사람 잠금과 로그인 잠금(`BrowserLoginHold`)이 이미 메모리에 있고 서버 한 대 전제다. 하위 작업 쪽 대기는 DB 상태라 잃지 않는다 |
| DECISION14 | 일을 만들지 않는 맡기기 | 하위 작업 안의 손자, 먼저 살펴보기 트리, 예약 작업 turn 과 예약 작업의 스킬은 시작할 때 기존 위임을 쓴다. 개정(2026-12-07) 예약 작업이나 아침 브리핑의 위임이 질문을 올리면 부모 없는 하위 작업 하나인 일이 된다 | 작성자 | 먼저 살펴보기는 끝날 때 질문 없는 자식을 멈추고 위임 수를 따로 센다([ADR-080](../../../adr/ADR-080-먼저-살펴보기는-점검-대화의-turn-하나로-돌고-읽기-경계를-control-plane-이-강제한다.md)). 예약 작업의 스킬 맡기기는 실행이 끝날 때까지 기다리며 질문으로 끝나면 발화를 닫는다. 질문은 일 카드에서 답을 기다린다. [질문 카드 설계의 일 올리기 절](../delegated-ask/design.md#일이-아닌-맡기기를-일로-올리기)이 이어 가기를 정한다 |
| DECISION15 | 시작을 막는 바쁨의 처리 | 사용자 한도 거절과 Hermes 의 `HERMES_BUSY` 는 하위 작업을 실패로 끝내지 않고 앞에 다시 줄 세운다. 되돌린 스레드는 차례 정하기를 다시 부르지 않는다 | 작성자 | 스펙 REQ3 의 "바쁘다는 까닭으로 거절되지 않고 줄을 선다". 사용자 잠금을 쥔 채 실행 줄 판정을 기다리면 그 사용자의 모든 전이가 최대 `submit-timeout` 동안 멈춘다. 바로 다시 부르면 바쁜 동안 같은 시작을 쉬지 않고 되풀이한다 |
| DECISION16 | 일이 아닌 위임 결과의 알림 줄 | 먼저 살펴보기 트리와 예약 작업의 위임 결과도 "결과가 도착했어요" 알림 줄과 결과 도착 줄을 만들지 않는다. 다시 전달 단추는 결과 답 아래에 그린다 | 작성자(위임) | 코디네이터가 독립 검증에서 정했다(2026-12-04 밤). 사용자가 다음 날 아침 다시 확인한다. 스펙 DECISION17 이 맡긴 일 카드가 생기는 모든 대화에 같은 규칙을, DECISION24 가 알림 줄을 남기지 않기를 정했다. 일로 만들지 않는 맡기기(DECISION14)도 사람에게는 같은 결과로 보인다 |
| DECISION17 | 비서 답의 로그인 뒤 이어 가는 방법 | 넘기기가 닫히면 서버가 같은 session 으로 이어 가는 turn 을 열고 정해 둔 글을 사용자 메시지로 저장하지 않는다. 그 답은 앞 답의 이어짐으로 표시한다 | 작성자 | 스펙 DECISION26, DECISION35. 읽기 전용 대화가 이미 서버 이어 가기(`HandoffLoginContinuation`)를 쓰고 있어 그 길을 넓힌다. 자동 turn 으로 여는 안은 결과 출처와 횟수 상한에 묶여 로그인 하나에 맞지 않는다. 웹이 숨긴 글을 보내는 안은 웹이 닫힌 뒤 마친 다시 로그인을 이어 가지 못한다 |
| DECISION18 | 차례(5분)와 로그인 탭(10분)이 어긋날 때 | 로그인 잠금이 남은 동안은 차례를 쥔 쪽도 "차례가 아니다" 와 같게 기다리고, 잠금이 풀리면 다시 받는다. 차례가 넘어간 뒤 로그인을 마친 하위 작업은 기다리는 줄의 맨 앞(쥔 쪽 뒤)에 선다 | 작성자 | 스펙 DECISION22, DECISION36. 로그인 잠금 중의 플러그인 중계는 409 `BROWSER_LOGIN_BUSY` 라, 기다리지 않으면 넘겨받은 쪽이 오류로 끝난다. 로그인을 마친 쪽이 쥔 쪽을 밀어내면 5분에 넘긴 뜻이 없어진다 |
| DECISION19 | 맡은 에이전트가 결과를 보고하는 길 | 새 MCP 도구 `agent_report` | 작성자 | 멈출 때의 실행 답은 결과로 쓰지 않고, 답 글 끝의 태그는 모델이 빠뜨리거나 깨진 형식을 고쳐 다시 보낼 기회가 없다. 도구는 인자를 검사해 고칠 방법으로 거절할 수 있다 |
| DECISION20 | 보고를 두는 곳 | `delegated_subtask.report_text` 에 마지막 보고 하나를 덮어 두고, `agent_report` 의 인자와 결과는 실행 기록에 남기지 않는다. 대화로 고쳐 다시 하는 줄은 보고를 비운다 | 작성자 | 카드가 마지막 보고만 보이고(스펙 DECISION40) 하위 작업과 1:1 이다. 테이블을 늘리지 않는다. 지금 실행 기록의 가림은 개인 식별 값을 가리지 않아 인자를 남기면 스펙 DECISION44 를 어긴다. 그 도구에도 같은 형식 가림을 넣는 안은 모델이 `sensitive` 로만 표시한 주소와 이름이 남아 고르지 않았다 |
| DECISION21 | 서버 가림의 범위 | 칸의 전후 값은 걸리면 통째로 버리고, 그 밖의 글은 걸린 부분만 가린다. 형식 목록은 코드에 둔다 | 작성자 | 스펙 DECISION44 가 칸은 이름과 상태만 남기기로 했다. 결과 한 줄은 지우면 뜻이 사라져 부분만 가린다. 안전 경계의 목록이라 사이트별 분기 금지의 예외다 |
| DECISION22 | 조작 줄의 목적 | Control Plane 브라우저 도구의 선택 인자 `purpose` 를 MCP 도구가 받아 가리고 그 도구의 끝 사건 줄 `execution_event.purpose_text` 에 암호화해 저장하며 사용자에게 보인다. 플러그인 도구는 지금 문구 | 작성자(위임) | 무엇을 위한 조작인지는 부르는 모델만 안다. 플러그인 도구의 인자는 플러그인이 정하고 대개 단계가 커서 지금 문구로도 뜻이 보인다. 처음에는 사건 스트림이 꺼내기로 했으나 Hermes `tool.started` 가 주요 인자 하나만 보내 받을 수 없어, PR2-1 계획 때 코디네이터가 MCP 쪽 기록으로 고쳤다(2026-12-05) |
| DECISION23 | 여러 줄 카드의 일 이름 | `agent_delegate_steps` 의 선택 인자 `title` 을 줄마다 `work_title_text` 로 적는다. 비면 웹이 "맡긴 일" 을 쓴다 | 작성자 | 일의 값은 같은 일의 줄마다 적는 지금 저장 방식(DECISION1)과 같다. 줄 이름을 일 이름으로 쓰면 첫 하위 작업의 이름이 일 전체처럼 보인다 |
| DECISION24 | PR2 나눔 | 결과 보고 서버(PR2-1), 조작 목적과 줄 읽기 API(PR2-1b), 큰 작업 카드 화면(PR2-2), 결과 보기 화면(PR2-3) | 작성자(위임) | 시안 개정으로 서버와 화면이 늘어 한 PR 이 운영 코드 상한을 넘는다. 서버가 먼저 배포돼도 웹이 보고를 쓰지 않을 뿐 지금 동작이 깨지지 않는다. PR2-1 계획의 어림(운영 코드 약 2,400줄)이 상한을 넘어 코디네이터가 목적과 읽기 API 를 PR2-2 전의 PR2-1b 로 나눴다(2026-12-05) |
| DECISION25 | 보고를 받는 호출 | 하위 작업 자신의 실행이 그 루트 session 에서 부른 호출만 받는다 | 작성자(위임) | Hermes 내장 하위 에이전트의 자식 session 은 호출자 해석에서 하위 작업 실행으로 풀려, 실행 번호만 보면 자식이 부모의 보고를 덮는다. 자식은 결과를 부모에게 답으로 돌려주므로 보고는 부모 하나가 남긴다. PR2-1 계획 때 코디네이터가 정했다(2026-12-05) |
| DECISION26 | 단추 주소의 가림 | `https` 가 아니거나, 개인 식별 값 형식이나 비밀 이름의 값이 들었거나, 길이 상한을 넘으면 단추를 버리고 긴 글자 규칙은 쓰지 않는다 | 작성자(위임) | 주소는 고쳐 쓰면 깨져 부분 가림을 할 수 없다. 실행 기록 가림의 긴 글자 규칙을 쓰면 문서 주소의 긴 id 가 걸려 정상 단추가 사라진다. PR2-1 계획 때 코디네이터가 정했다(2026-12-05) |
| DECISION27 | 시간이 지난 기다림을 두는 방법 | 저장 상태를 늘리지 않고 `SubtaskWaitState.timedOut` 으로 `PAUSED` 에 둔다. 줄과 카드 상태 `TIMED_OUT` 은 카드 응답이 계산한다 | 작성자 | 카드 수명은 이미 읽을 때 계산하고(`ProductOffer.statusAt`), 시간이 지나는 순간 사건이 없다. 저장 상태를 늘리면 시각마다 상태를 바꾸는 훑기가 필요하다 |
| DECISION28 | 단계로 그릴지 정하는 값 | `agent_report` 의 선택 칸 `steps` 다 | 작성자 | 일 종류(`kind`)로 정하면 쇼핑이어도 단계가 아닌 일(장바구니 담기)이 단계로 그려진다. 단계인지는 일을 하는 에이전트가 작업 지식을 따라 안다(스펙 DECISION61) |
| DECISION29 | 줄 안의 고르기 카드를 찾는 길 | 카드 응답의 줄에 `offerIds` 를 더한다 | 작성자 | 웹이 고르기 카드의 실행과 줄을 직접 맞추면 손자 실행까지 웹이 알아야 한다. 서버는 이미 `subtask_id` 로 안다 |
