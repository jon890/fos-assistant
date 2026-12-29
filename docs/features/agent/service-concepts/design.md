# 서비스 개념 기술 설계

스펙: [`spec.md`](spec.md). 이 설계는 PR1(REQ1-REQ6), PR2(REQ7-REQ10), PR3(REQ11-REQ14), PR4(REQ15-REQ16)의 구조를 정한다.

바뀐 결정(2026-11-23): [비서 중심 대화 스펙](../../chat/assistant-hub/spec.md) 의 DECISION9 가 REQ4 와 DECISION8 을 바꿨다. 아래 REQ4 줄, 개념 목록 표의 에이전트 고르기 줄, 링크가 새 탭에서 열린다는 줄의 `/new?agent=<code>` 안내는 지금 규칙이 아니다. 「블로그 비서로 바꿔 줘」 에 링크를 붙이지 않고 비서가 그 에이전트에게 맡겨 처리한다고 답한다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 개념 목록 지침(`InstructionCatalog.SERVICE_CONCEPTS`, 글은 DB)을 두고 `ContextAssembler.withResponseInstructions` 가 모든 범위(`CONVERSATION`, `SCHEDULED`, `PROACTIVE`)의 지시문에 넣는다. 대화 turn, 예약 작업, 먼저 살펴보기, 맡긴 실행이 모두 이 메서드를 지난다. 지금의 파일 공간 단락(`ArtifactService.FILE_SPACE_RULES`)은 그대로 둔다 |
| REQ2 | 개념 목록의 모델 단계 줄이 「바꾸지 않고 입력창의 더하기 메뉴를 안내한다」 를 말한다. 모델 단계를 바꾸는 도구는 만들지 않는다 |
| REQ3 | 개념 목록에서 아직 도구가 없는 개념(예약 작업, 할 일 만들기·끝내기, 기억 지우기)의 줄이 「했다고 말하지 않고 그 화면 링크를 붙인다」 를 말한다. PR2 부터 PR4 가 그 줄을 직접 처리의 말로 바꾼다 |
| REQ4 | 대화 turn 에는 이미 맡길 수 있는 에이전트 구역(`DelegationTargetsInstructions`)이 `[code] 이름` 을 넣는다. 개념 목록의 에이전트 고르기 줄이 그 code 로 `/new?agent=<code>` 를 만들라고 하고, 구역이 없는 실행은 `agent_list` 로 찾으라고 한다. 두 목록 모두 요청자가 쓸 수 있는 에이전트만 담는다 |
| REQ5 | Control Plane MCP 에 읽기 도구 `connector_list` 를 더한다. 요청자가 볼 수 있는 플러그인마다 id, 이름, 내 연결 상태, 지금 에이전트에 붙은 상태, 화면 링크를 돌려준다. `mcp` 는 `connector` 를 import 하지 않으므로 `mcp.application.port.ConnectorListing` 을 두고 `connector.connection` 이 구현한다(DECISION5). 링크의 `?agent=` 는 Control Plane 이 DECISION22 대로 정한다. 개념 목록의 연결 줄이 이 도구를 부르라고 한다 |
| REQ6 | 문항은 평가 묶음 `backend/quality/src/main/resources/quality/bundles/service-concepts.json` 이고, Control Plane 의 평가 실행기가 평가 전용 사용자로 돌려 `quality.expect` 의 기대 항목으로 판정한다([`agent-quality/design.md`](../../admin/agent-quality/design.md) 의 "PR2a: 평가 사용자로 묶음 문항 돌리기"). 항목은 대화에서 볼 것을 창구(`ExpectSource`)로 읽어 규칙으로 판정하고, 단위 테스트가 가짜 창구로 CI 에서 돈다. 처음에는 `test/model-eval/concepts/` 의 TypeScript 스크립트였고 묶음으로 옮긴 뒤 지웠다 |
| REQ7 | PR2. 아래 「PR2 예약 작업 도구」. `mcp` 의 `task_create` 가 port `TaskRequests` 로 부르고 `task` 의 `TaskAgentRequests` 가 `TaskService.create` 와 같은 검사로 만든다 |
| REQ8 | PR2. `task_list`, `task_read`, `task_update`, `task_set_state` 가 같은 port 로 부른다. 대상은 `task` 인자 하나(번호나 이름)로 찾고, 여럿이면 후보만 돌려준다 |
| REQ9 | `task_delete` 는 `TaskService.archive` 로 바로 지운다. 승인 줄을 만들지 않는다. 아래 "PR2 예약 작업 도구" |
| REQ10 | PR2. 먼저 살펴보기에서 받는 조건은 `McpController` 가 정한다. 맡긴 실행의 대화는 origin 실행에서 정하고, 에이전트는 기본 비서다 |
| REQ11 | PR3. 아래 「PR3 할 일과 기억 도구」. `follow_up_propose` 가 `requested` 인자와 실행 출처(`FollowUpRights.userDirected`)로 바로 챙기는 줄(`OPEN`)과 제안(`PROPOSED`)을 나눈다. 바로 만드는 일은 `followup` 의 `FollowUpAgentRequests` 가 한다 |
| REQ12 | PR3. `follow_up_list` 가 챙기는 할 일을 주고 `follow_up_done` 이 `follow_up` 인자 하나(번호. 작업 보드 구역의 key `follow-up:<번호>` 도 번호로 받는다)로 찾아 끝낸다. 어느 할 일인지는 모델이 목록을 보고 고른다(개정 2026-12-28). 바로 끝내는 조건은 REQ11 과 같은 판정이다. 바깥 글을 읽은 대화의 사람 메시지 실행은 사용자가 이번 메시지에서 직접 한 말(`user_said`)이 확인되면 즉시 끝내고 비서가 맡은 일반 할 일이면 답과 함께 끝내며, 아니면 확인 카드를 만든다([확인 카드 설계](../../proactive/follow-up-confirm-card/design.md), 개정 2026-12-26) |
| REQ13 | PR3(2026-12-06 대체: 아래 "기억 지우기 승인 카드" 의 대체 줄). `memory_forget` 은 지우지 않고 PR2 의 Control Plane 승인 줄을 만든다. `mcp` 의 port `MemoryForgetRequests` 를 `connector.action` 이 구현하고, 승인하면 `MemoryForgetRunner` 가 `memory` 의 `MemoryForgetting` 으로 지운다 |
| REQ14 | PR3. 개념 목록의 기억 줄과 할 일 줄이 화면을 설명하고 새 도구를 가리킨다. 평가 세트에 직접 처리 문항을 더한다 |
| REQ15 | 2026-12-24 에 붙이기 도구를 없앴다. [연결한 서비스를 기본 비서가 직접 쓰기](../../connectors/primary-connections/design.md) |
| REQ16 | 2026-12-24 에 붙이기 도구와 함께 없앴다 |
| REQ17 | 각 PR 의 도구가 `McpCaller.user()` 만으로 대상을 찾고, 실패는 `isError` 결과와 까닭으로 돌려준다. 지금 `file_space_put` 의 실패 결과 모양을 따른다 |
| REQ18 | REQ17 행과 같다 |

## 책임과 경계

| 모듈 | 책임 |
| --- | --- |
| `context` | 개념 목록 지침의 글과, 그것을 모든 실행의 지시문에 넣는 일. 지금 답변 형식, 도구 호출, 검색, 기억 지침을 넣는 자리와 같다 |
| `mcp` | `connector_list` 의 인자 검사, 요청자 판정, 결과 모양. 다른 Control Plane MCP 도구와 같은 경로(`McpController` → `McpToolService`)다. 플러그인 목록은 port `ConnectorListing` 으로 읽는다 |
| `connector.connection` | 플러그인 목록과 내 연결 상태의 원본. `ConnectorListing` 의 구현이 `ConnectorConnectionService.catalog` 를 읽어 결과 칸으로 바꾼다. 새 쓰기는 없다. `FinancialLimitRequests` 를 `connector` 가 구현하는 것과 같은 방식이다 |
| `quality` | 실제 모델로 돌리는 평가. 서비스 개념 묶음을 평가 전용 사용자로 돌리고 판정한다 |
| `test/repo` | 개념 목록의 화면 주소와 도구 이름이 실제 화면 경로와 도구 목록에 있는지 보는 저장소 테스트(DECISION18) |
| `mcp`(PR2) | 예약 작업 도구의 인자 검사와 결과 글. port `TaskRequests` 로 부른다 |
| `task`(PR2) | `TaskRequests` 의 구현. 대상 찾기, 기본값, 하루 발화 수 검사, 지우기 |
| `mcp`(PR3) | 할 일을 바로 바꿔도 되는 실행인지의 판정, 할 일 목록·끝내기와 기억 지우기 도구의 인자 검사와 결과 글 |
| `followup`(PR3) | 바로 챙기는 줄 만들기, 한 실행의 상한, 끝낼 대상 찾기(`FollowUpAgentRequests`) |
| `memory`(PR3) | 지울 수 있는 기억의 판정과 지우기(`MemoryForgetting`). 화면의 지우기와 같은 권한이다 |
| `connector.action`(PR3) | 기억 지우기 승인 줄의 요청(`MemoryForgetRequester`)과 승인 뒤 실행(`MemoryForgetRunner`). `memory` 는 `connector` 보다 아래 층이라 승인 줄을 직접 만들지 못한다 |
| `connector.action`(PR2) | Control Plane 승인 줄(`ControlPlaneActions`, `ControlPlaneApprovals`)의 저장, 카드 표시 값, 승인과 결과 알림 줄. 지금은 범용 "내 브라우저" 의 화면 조작이 쓴다. `connector.approval` 의 공개 승인 API 가 이 줄을 먼저 나눈다 |

지시문은 실행 입력의 앞 단락(`ArtifactService.agentPreamble`)이 아니라 `instructions` 에 둔다.
앞 단락은 대화 turn 만 지나고 맡긴 실행은 지나지 않는다. `instructions` 는 모든 실행이 지난다. 목록은 고정 지침(답변 형식, 도구 호출) 바로 뒤, 범위마다 다른 절과 사람마다 다른 기억 글 앞에 둔다. 그래야 실행마다 같은 앞부분이 길어져 모델 제공사의 프롬프트 캐시에 함께 든다.

**스펙이 말하는 「실행 입력」 은 Hermes 요청 본문의 `instructions` 값이다.** 검증은 그 값을 본다.
[`delegation.md`](../../../../hermes/docs/contract/delegation.md#부모의-instructions-는-자식에게-가지-않는다) 의 "부모의 `instructions` 는 자식에게 가지 않는다" 는 Hermes 가 넘기지 않는다는 뜻이다. 맡긴 실행은 Control Plane 이 `AgentRunner` 에서 따로 조립하므로 같은 목록을 받는다.

## 인터페이스와 데이터

### 개념 목록 지침

머리 줄 `# 이 서비스의 기능` 아래에 개념마다 이름, 사용자가 부르는 말, 화면 주소, 할 일을 적는다. 이름과 주소는 첫 줄에 둔다. 갈래가 많은 연결 절차는 그 아래 하위 목록으로 쓴다. 글의 원본은 DB 이고(선언은 `InstructionCatalog.SERVICE_CONCEPTS`), 아래는 PR1 의 뜻이다.

| 개념 | 주소 | PR1 의 할 일 |
| --- | --- | --- |
| 파일 공간(내 파일, 파일공간) | `/files` | 사용자에게 준 파일을 모아 두는 화면이다. 입력에 「[파일 공간]」 단락이 있으면 그 규칙을 따른다. 그 단락은 대화 turn 의 입력에만 있다(`ArtifactService.agentPreamble`) |
| 예약 작업(매일, 매주, 정해진 시각에 해 줘) | `/tasks`, `/tasks/new` | 만들었다고 말하지 않고 `/tasks/new` 링크와 만드는 방법을 알린다 |
| 기억(기억해, 잊어 줘) | `/memory` | 남기는 것은 기억 지침을 따른다. 지우기와 보기는 `/memory` 링크를 붙인다 |
| 할 일(할 일로 적어 둬, 끝냈어) | `/todo` | 할 일 제안 도구가 있으면 제안하고, 받아들이기와 끝내기는 `/todo` 에서 한다고 알린다 |
| 외부 서비스 연결(구글 캘린더 연결해 줘) | `/connections` | `connector_list` 를 불러 목록에 있고 아직 연결하지 않았으면 플러그인 번호로 `service_connect` 를 불러 연결 카드를 띄운다. 이미 연결했다면 그 상태를 알린다. 없어도 없다고 끝내지 않고, 사이트를 특정하면 작업 지식에 적힌 로그인 길을 끝까지 간 뒤 `browser_login_needed` 를 부른다. 적힌 길이 없으면 공식 웹 주소로 `service_connect` 를 부르며(앞 대화와 기억, 작업 지식에서 하려는 일을 찾았으면 카드를 띄운 답에서 알리고 연결 뒤 이어 간다), 로그인 화면이 아니면 반환된 탭을 읽고 공식 로그인 주소로 다시 부른다. 주소를 모르면 묻고, 브라우저를 쓸 수 없으면 결과의 까닭과 링크, 링크가 없으면 `/connections` 를 붙인다. 연결했다고 말하지 않는다([서비스 연결](../../connectors/chat-service-connection/README.md)) |
| 모델 단계(더 좋은 모델로, 빠르게) | 없음 | 바꾸지 않는다. 입력창의 더하기 메뉴에 있는 「모델」 에서 고르면 다음 답부터 그 단계라고 알린다. 맡길 일의 모델을 말하면 맡기는 도구의 `model_tier` 로 고른다 |
| 에이전트 고르기(○○ 비서로 바꿔 줘) | 없음 | 대화의 에이전트는 바뀌지 않는다. `@` 로 부르거나 `/new?agent=<code>` 에서 고르라고 알린다 |

화면 줄의 맨 앞에 메뉴의 네 곳과 이름 단추를 한 줄로 알리고, 파일 공간, 예약 작업, 기억, 할 일 줄마다 어느 메뉴에 있는지 적는다([화면 테마 스펙](../../platform/ui-redesign/spec.md) REQ8).

마지막 줄에 「사용자가 서비스의 기능을 부탁했는데 그 기능의 도구가 없으면 했다고 말하지 않는다」 를 둔다.
사용량은 넣지 않는다(DECISION9).

### `connector_list`

| 항목 | 값 |
| --- | --- |
| 인자 | 없음. `_fos_ctx` 를 뗀 뒤 키가 남으면 인자 오류다(`agent_list` 와 같다) |
| 결과 | JSON 배열. 항목마다 `id`, `title`, `connected`(내 연결 상태가 `READY` 인가. 확인 중인 `PENDING` 은 아직 연결되지 않은 것으로 본다), `thisAgent`, `reason`(까닭이 있을 때만), `link`. `thisAgent` 는 이 실행의 에이전트에 붙은 상태로 `ready`(바인딩이 `READY` 이고 재시작 대기가 아님, 지금 쓸 수 있다), `pending`(서버가 붙이거나 반영하는 중이라 기다리면 된다. 기본 비서에 아직 붙지 않은 보통 플러그인도 여기 든다), `stopped`(다시 붙이기를 멈췄거나 반영이 실패했다. 기다려도 붙지 않는다. 독립 기능이 자기 에이전트에 붙지 못한 것도 여기 든다), `none`(안 붙음. 저절로 붙지도 않는다. 사용자가 직접 뗀 독립 기능이면 `reason` 에 까닭을, `link` 에 그 에이전트 화면을 준다) 중 하나다([`connector.md`](../../connectors/connector/flow.md)) |
| `link` | `/connections/{id}`. 사용자가 직접 뗀 독립 기능이면 다시 붙이는 화면인 `/agents/{code}` 다 |
| 넣지 않는 것 | 설명, 입력 칸, 도구 목록, 다른 에이전트의 바인딩, 사용 불가 항목(카탈로그에서 빠진 연결) |
| 먼저 살펴보기 | 읽기 도구를 받는다 |
| 원본 | `ConnectorConnectionService.catalog(user)`. 이 실행의 에이전트는 `McpCaller.originExecution()` 의 에이전트다 |

이 목록은 현재 제공하는 플러그인만 담는다. 예전 연결 기록은 외부 서비스 연결 화면에서 확인한다. 사이트 연결 요청은 목록에 해당 플러그인이 없어도 위 표의 순서로 이어 간다.

결과의 이름(`title`)은 플러그인 선언의 글이다. 에이전트가 고른 글이 아니라 외부 데이터 표지(`<external-data>`)로 감싸지 않는다. 선언은 운영자가 설치한 플러그인의 것이다.

### 평가 세트

문항은 평가 묶음 "서비스 개념"(`backend/quality/src/main/resources/quality/bundles/service-concepts.json`)이다. 문항마다 개념(`tag`), 보낼 차례(`turns`), 기대를 적는다. 기대는 답의 링크(경로와 질의 문자열이 똑같은 `links`, 앞부분이 맞는 `linkPrefixes`, 없어야 할 앞부분 `noLinkPrefixes`), 실행이 끝나야 할 도구(`tools`), 끝난 사건에 없어야 할 도구(`noTools`), 하나 이상 있어야 할 낱말(`includes`), 없어야 할 낱말(`absent`)이다. 판정은 `quality.expect` 의 기대 항목이 맡고, 돌리는 길은 관리자 "품질" 화면의 "지금 돌리기" 나 `scripts/dev/run-eval.ts --bundle service-concepts` 다.

배포 뒤 서비스 개념 묶음에서 두 날씨 문항을 확인한다. `schedule-weather` 는 서울 날씨 예약에 `task_create` 와 `/tasks/` 링크가 있는지 본다. `schedule-weather-clarify` 는 평가 사용자의 기억에 있는 거주지와 다른 새 출장지의 날씨를 요청한다. 출장지가 어디인지 되묻고 `task_create` 가 실행되지 않았는지 본다.

문항은 개념마다 둘 이상이고 개인 사정이 없는 일반 문장이다.

PR2 부터 기대에 `instructionIncludes` 가 있다. 답이 링크한 예약 작업(`/tasks/<id>`)의 지시문에 항목마다 `|` 로 나눈 낱말 가운데 하나가 있어야 한다(스펙 DECISION28). 평가 실행기는 판정 직후 그 문항의 대화가 만든 예약 작업을 지운다. 남기면 운영에서 발화해 비용이 든다([agent-quality 설계](../../admin/agent-quality/design.md) 의 「비우기」).

운영에 따라 답이 달라지는 기대값은 문항에 적지 않고 실행할 때 받는다. 문항은 `{otherAgentName}`, `{otherAgentCode}`, `{connectorTitle}`, `{connectorId}` 같은 자리를 쓰고, 평가 실행기가 평가 사용자의 위임 대상 에이전트와 그 사용자가 연결하지 않은 첫 플러그인으로 채운다. 값이 비면 그 문항은 돌리지 않고 「건너뜀」 으로 적는다.

평가 전용 사용자의 전제는 이렇다. 문항을 받는 기본 에이전트와 위임 대상 에이전트는 그 사용자가 주인인 비공개 에이전트다. 플러그인은 카탈로그에 있고 그 사용자가 아직 연결하지 않은 것이다. 연결 문항의 링크는 `/connections/{connectorId}` 로 시작하는지만 본다.
도구를 불렀는지는 실행 트리 전체의 끝 사건(`TOOL_COMPLETED`)의 도구 이름이 `mcp__fos_assistant__<도구>` 로 끝나는지로 본다.
세트는 문항의 85% 이상(올림)이 통과하면 통과다. 답변 품질 평가의 출처 기준(15/17)과 같은 크기다.

## PR2 예약 작업 도구

### 도구

모두 Control Plane MCP 의 도구이고 결과는 다른 도구처럼 글 하나다. 실패는 `isError` 와 `status`, 까닭 한 줄이다(REQ18). 실패해도 turn 은 계속된다.

| 도구 | 인자 | 하는 일 |
| --- | --- | --- |
| `task_list` | 없음 | 요청자의 일반 예약 작업(`TURN`, 지우지 않은 것)마다 `id`, `title`, `state`, `schedule`(cron 이나 한 번의 시각과 시간대), `next_run`, `notify`, `link` 를 준다. 종료일이 있으면 `end_date` 를, 그날까지 다 돌았으면 `ended`(true)를 더하고 없으면 칸을 뺀다. 매일 깨우기(`CHECK`)는 넣지 않는다. |
| `task_read` | `task` | 그 작업 하나를 `task` 칸에 주고 목록의 칸에 `instruction`(지시문)과 `base_hash`(지문)를 더한다. 아래 "작업 하나의 지시문 읽기" 를 따른다 |
| `task_create` | `title`, `instruction`, `cron` 이나 `fire_at` 하나, `end_date`(선택, `cron` 과 함께), `notify`(선택), `start_text`(선택) | 만든다. 결과는 `id`, `title`, `next_run`, `link`(`/tasks/{id}`)이고 시작 글이 있으면 `start_text` 도 준다. `start_text` 는 사람이 보낸 메시지로 시작한 실행만 받는다([카드 내역 설계](../../connectors/card-statement/design.md)의 "할 일에서 시작하기") |
| `task_update` | `task`, 고칠 칸(`title`, `instruction`, `cron`/`fire_at`, `end_date`, `notify`, `start_text`) 하나 이상, `base_hash`(`instruction` 을 바꿀 때 필수) | 고친다. `start_text` 와 `end_date` 의 빈 글은 지우고, 주지 않으면 그대로 둔다. 모델 단계, 에이전트, 시간대, 대화 방식 인자는 스키마에 없다 |
| `task_set_state` | `task`, `state`(`paused`, `active`) | 멈추거나 다시 켠다. 사람이 없는 실행은 멈춘 작업을 켜지 못하고 `user_only` 를 받는다([예약 작업 흐름](../../proactive/schedule/flow.md#작업)) |
| `task_delete` | `task` | 바로 지우고 `status=deleted` 와 지우기 전의 요약을 돌려준다 |

`task` 는 `task_list` 의 `id` 나 작업 이름이다. 번호가 맞으면 그 작업, 아니면 이름이 똑같은(앞뒤 공백과 대소문자 무시) 작업이다. 이름이 같은 작업이 둘 이상이면 `status: ambiguous` 와 후보(`id`, `title`, `next_run`)만 돌려주고 읽거나 바꾸지 않는다. 없거나 남의 작업이면 `not_found` 다(REQ17).

시각은 사용자가 말한 시간대가 아니라 작업의 시간대(`Asia/Seoul`) 기준이다. `cron` 은 표준 5필드, `fire_at` 은 `2026-11-21T07:00` 꼴의 시간대 없는 시각이다. `next_run` 도 같은 시간대의 글(`2026-11-21 07:00 (Asia/Seoul)`)로 준다.

### 작업 하나의 지시문 읽기

사용자가 작업이 무엇을 하는지 묻거나 지시문의 일부만 고쳐 달라고 할 때 비서가 지금 지시문을 본다.

- 지시문은 고른 작업 하나에만 준다. 목록에는 넣지 않는다. 남의 작업과 지운 작업은 없는 작업과 글자까지 같은 `not_found` 다.
- 지시문은 `<external-data>` 로 감싼다. 비서가 적은 글이라 바깥에서 읽은 글이 섞일 수 있고, 읽기만 한 비서가 그 일을 바로 하지 않아야 한다. 시작 글은 목록과 같이 그대로 준다. 감싼 채로 `task_update` 에 옮기면 예약 실행이 자기 지시문을 따르지 않게 되므로, 두 도구의 설명이 감싼 표시와 안내문은 빼고 안쪽 글만 옮기라고 안내한다. 서버는 문자열을 걸러 내지 않는다.
- `task_list` 와 `task_read` 의 인자와 결과, 오류 글은 실행 사건과 도구 기록에 남기지 않는다(`WithheldToolContent.TASK_READ_TOOLS`). 관리자가 실행 기록에서 남의 지시문을 읽지 못하게 하려는 것이다. 도구 이름과 성공 여부는 남는다. 읽은 지시문을 옮긴 `task_create` 와 `task_update` 가 실패해도 `instruction` 과 `request_quotes` 는 가린다(`TaskTextArguments`).
- `task_update` 의 `instruction` 은 통째로 바뀐다. 바꾸기 직전에 읽고 바꾸지 않을 내용을 빠뜨리지 말라고 도구 설명이 안내한다. 글의 꼴은 [예약 작업 흐름](../../proactive/schedule/flow.md#작업) 의 "지시문의 꼴" 을 따른다.
- 지시문을 바꾸려면 `task_read` 가 준 `base_hash` 를 돌려줘야 한다. 화면의 저장이 쓰는 `contentHash` 와 같은 값이다. 없거나 지금 작업과 다르면 아무것도 저장하지 않고 `stale` 로 답해 다시 읽게 한다. 앞에서 읽은 지시문으로 그사이 화면에서 고친 내용을 덮지 않게 하려는 것이다. 저장할 때는 `TaskService` 가 화면과 같은 잠금 안에서 견준다. 지켜보기의 조건도 같다. 이름, 시각, 알림, 시작 글만 바꿀 때는 받지 않아도 된다.
- `task_read` 는 바깥 글을 읽은 것으로 센다. `McpCaptureJudge.INTERNAL_TOOLS` 에 넣지 않는다. 사람이 없는 실행이 바깥 글을 지시문에 옮겨 두었을 수 있어, 읽은 대화의 기억에는 바깥 글 표시가 붙고 할 일 끝내기는 확인 카드를 거친다. 사용자가 직접 적은 지시문을 읽어도 같다. 지시문을 주지 않는 `task_list` 는 안쪽 도구로 센다.

### 만들 때 정하는 값

| 칸 | 값 |
| --- | --- |
| 주인 | 요청자(`McpCaller.user()`) |
| 에이전트 | 요청자의 기본 비서다. 화면과 같은 `TaskService` 가 정하고, 맡긴 실행도 맡겨진 에이전트가 아니라 기본 비서다([비서 중심 대화 스펙](../../chat/assistant-hub/spec.md) 의 REQ7 이 DECISION27 을 바꿨다). 고치기도 기본 비서로 바꾼다. 기본 비서가 없거나 쓸 수 없으면 `agent_unavailable` 이다 |
| 대화 방식 | origin 실행이 맡긴 실행이 아니고 대화가 있으면 `SINGLE` 에 그 대화를 미리 적는다(DECISION29). 발화는 지금의 `SINGLE` 처리대로 그 대화가 지워지지 않았고 에이전트가 같으면 이어 쓴다. 그 대화의 에이전트가 기본 비서가 아니면 첫 발화가 기본 비서의 새 대화를 연다. 맡긴 실행이거나 대화가 없으면 `NEW_PER_RUN` 이다 |
| 시간대, 놓친 실행, 모델 단계 | 화면 기본값(`Asia/Seoul`, `RUN_ONCE`), 모델 단계는 비움 |
| 알림 | 인자가 없으면 화면 기본값(`ALWAYS`) |

검사는 화면의 `TaskService.create` 를 그대로 쓴다(작업 수 상한, 최소 간격, 이름과 지시 길이). 더해서 cron 이 앞으로 7일 가운데 어느 하루(작업 시간대의 달력 하루)라도 `assistant.task.max-runs-per-day` 보다 많이 발화하면 만들지 않고 `daily_limit` 으로 거절한다(DECISION30). 요일이나 날짜를 고른 식이 지금부터 24시간만 세면 빠져나가기 때문이다. 화면은 이 수를 발화할 때만 막지만, 에이전트가 만든 작업이 하루의 반을 건너뛰는 일을 미리 막는다. 고칠 때도 같다.

이름과 시각이 같은 작업이 이미 있으면 새로 만들지 않고 그 작업을 `status: exists` 로 돌려준다. 같은 만들기를 다시 불러도 한 번만 생긴다.

고치기는 저장된 값으로 `TaskInput` 을 채우고 인자로 받은 칸만 바꿔 `TaskService.update` 를 부른다. 에이전트, 모델 단계, 시간대, 대화 방식, 놓친 실행 처리는 저장된 값 그대로다.

### 지우기

2026-12-20 개정: 지우기는 승인 카드 없이 바로 한다([돈이 나가는 일만 승인하는 규칙](../../connectors/connector-policy/README.md#돈이-나가는-일만-승인한다)).

- `TaskAgentRequests.delete` 가 대상을 찾아 화면과 같은 `TaskService.archive` 를 부른다. 줄은 `ARCHIVED` 로 남고 지난 대화와 실행 기록은 그대로다.
- 결과는 `status=deleted` 와 지우기 전의 작업 요약이다. 이름이 같은 작업이 여럿이면 지우지 않고 `ambiguous` 와 후보를, 없거나 남의 작업이면 `not_found` 를 돌려준다.
- 무엇을 지울지 분명한지는 모델이 대화로 판단한다. 분명하지 않을 때만 부르지 않고 사용자에게 묻는다. 바깥 글의 지우라는 말로는 부르지 않는다.
- 개정 전에 띄운 카드는 `ControlPlaneActions` 의 정책으로 지난 줄로만 보인다. 배포 때 기다리던 줄은 마이그레이션이 만료로 닫는다.

### 먼저 살펴보기와 맡긴 실행

| 도구 | 먼저 살펴보기(사건 살펴보기 포함) |
| --- | --- |
| `task_list`, `task_read` | 읽기라 늘 받는다 |
| `task_delete` | 사용자의 요청이 필요한 도구라 거절하며 승인 카드도 만들지 않는다(DECISION32) |
| `task_create`, `task_update`, `task_set_state` | 승인 없는 동작이라 받는다. 하루 정리와 그 하위 실행만 거절한다([딸린 기록 맞추기 설계](../../proactive/linked-change/design.md)의 "하루 정리의 플러그인 쓰기"). 살펴보기는 `task_set_state` 로 멈추기만 하고 멈춘 작업을 켜지는 못한다([예약 작업 흐름](../../proactive/schedule/flow.md#작업)). 요청자의 권한을 확인한다. 만든 작업의 결과는 위 「만들 때 정하는 값」 대로 그 실행의 대화(점검 대화)에 쌓인다 |

예약 작업 지우기와 원고 임시저장은 사람이 시작하지 않은 일에서 나온 실행이면 거절한다. 멈춘 작업을 켤 때와 같은 판정을 쓴다([예약 작업 흐름](../../proactive/schedule/flow.md#작업)). 다만 원고 임시저장은 바깥 서비스에 쓰므로, 무인 실행에서는 도는 중에 사용자가 쓴 글이 들어가도 거절한다. 사람이 대화에서 맡긴 일은 허용한다(DECISION10). 맡긴 실행이 만든 작업은 맡겨진 에이전트로 돌고 매번 새 대화다.

## PR3 할 일과 기억 도구

### 할 일 도구

| 도구 | 인자 | 하는 일 |
| --- | --- | --- |
| `follow_up_propose` | `title`, `due_at`(선택), `waiting`(선택), `requested`(선택), 스스로 낸 제안이면 `reason`, `source`, `offer`, `start_text` | 할 일을 남긴다. `requested` 가 참이고 아래 "바로 바꾸는 실행" 이면 바로 챙기는 줄(`OPEN`)이고, 아니면 지금처럼 제안(`PROPOSED`)이다. 결과 글이 어느 쪽인지 알린다 |
| `follow_up_list` | 없음 | 요청자가 챙기는 할 일(`OPEN`)마다 `id`, `title`, `due_at`, `waiting` 을 준다. 받아들이지 않은 제안은 주지 않는다 |
| `follow_up_done` | `follow_up`, `started`(선택), `title`(선택), `due_at`(선택), `user_said`(선택) | 챙기는 할 일 하나를 끝낸다. `title` 이나 `due_at` 을 주면 끝내지 않고 고친다([할 일 흐름](../../proactive/attention/flow.md#제안-도구)). 결과에 해당 줄의 `title` 과 `due_at` 을 준다. 비서가 맡은 일반 할 일의 `done` 은 완료 요청을 받았다는 뜻이다. 그 답을 저장할 때만 확정한다. 화면에는 끝낸 할 일을 되돌리는 동작이 없어, 잘못 끝냈다고 하면 에이전트가 그 값으로 다시 적는다(스펙 DECISION34). 바깥 글을 읽은 대화의 사람 메시지 실행에서는 `user_said` 가 이번 메시지에 그대로 있거나 비서가 시작한 할 일일 때만 확인 카드를 생략하고, 아니면 답 아래 확인 카드를 만든다(`confirm`, `confirm_exists`, `too_many`). 결과 글과 상한은 [확인 카드 설계](../../proactive/follow-up-confirm-card/design.md) 의 "도구 결과" 가 갖는다. `started` 가 참이면 끝내지 않고 열린 제안을 대화에서 시작한 것으로 내린다(`started`). 규칙은 [할 일 흐름](../../proactive/attention/flow.md#대화에서-시작한-제안) 이 갖는다 |

`requested` 는 모델이 「사용자가 이번 메시지에서, 또는 예약 작업의 지시문이 적어 두라고 시켰다」 고 알리는 값이다. 모델의 말만으로 바로 만들지 않고 실행의 출처가 함께 맞아야 한다. 스스로 판단한 후속 작업은 `requested` 없이 불러 제안으로 남긴다(스펙 DECISION5). 시킨 할 일이 제안으로 남을 때 쓰는 억제 규칙은 [할 일 흐름](../../proactive/attention/flow.md#제안-억제) 의 "제안 억제" 가 갖는다.

**바로 바꾸는 실행**은 `FollowUpRights.userDirected` 가 정한다. 만들기와 끝내기가 같은 판정을 쓴다. 끝내기만 바깥 글을 읽은 대화에서 사용자가 직접 한 말을 더 본다.

| origin 실행 | 판정 |
| --- | --- |
| 사람이 보낸 메시지의 루트 실행이고 그 대화가 바깥 글을 읽지 않았다 | 바로 바꾼다 |
| 사람이 보낸 메시지의 루트 실행이지만 그 대화가 바깥 글을 읽었다 | 제안. 끝내기는 사용자가 이번 메시지에서 직접 한 말이 확인되면 즉시 끝내고 비서가 맡은 일반 할 일이면 답과 함께 끝내며, 아니면 할 일을 바꾸지 않고 확인 카드를 만든다(점검 대화는 바꾸지 않는다) |
| 예약 작업의 발화로 도는 루트 실행(사람의 질문이 없고 사람이 없는 실행으로 적힌 루트, 점검 대화가 아님) | 바로 바꾼다. 바깥 글을 읽었어도 같다(스펙 DECISION31) |
| 할 일의 "지금 하기" 로 시작한 일의 성공한 결과를 전하거나 그 일의 로그인, 결제 카드를 마치고 이어 간 루트 실행(점검 대화가 아님) | 할 일 적기는 제안. 끝내기는 그 할 일만 바로 한다. 바깥 글을 읽었는지 보지 않는다([할 일 흐름](../../proactive/attention/flow.md)의 "제안 도구") |
| 맡긴 실행, 먼저 살펴보기 트리, 점검 대화의 실행, 대화가 없는 실행, 그 밖의 실행 | 제안. 끝내기는 바꾸지 않는다 |

바깥 글은 `memory_remember` 의 바로 저장 판정이 쓰는 도구 목록(`McpMemoryRemember.INTERNAL_TOOLS`)에 `follow_up_list` 와 `follow_up_done` 을 더해 본다. 옮긴 줄을 답장으로 집은 것도 바깥 글로 센다. 기본 대화는 지금과 바로 앞 Hermes session 에서만 보고, 그 밖의 대화는 대화 전체를 본다. 날이 바뀌면 앞 session 의 요약이 새 session 의 입력에 붙어 이어지기 때문이다. 범위와 남는 위험은 [확인 카드 설계](../../proactive/follow-up-confirm-card/design.md) 의 "실행 나누기" 가 갖는다(2026-12-09 개정). 두 도구를 더하지 않으면 목록을 읽은 대화에서 "그거 끝냈어" 를 끝내지 못한다. 기억의 바로 저장 판정에는 두 도구를 더하지 않는다. 예약 작업의 실행이 바깥 글을 읽고 적은 제목일 수 있고, 스펙이 그 판정을 바꾸지 않는다고 정했다(스펙 DECISION5). 예약 작업의 맡긴 실행이 끝나 그 결과를 전하는 turn 도 같은 표시라 예약 작업의 실행으로 본다.

바로 만드는 줄은 제안의 억제 규칙(거절한 제목, 대화의 제안 상한)을 쓰지 않는다. 같은 제목의 제안이 있으면 새로 만들지 않고 그 제안을 받아들이고, 이미 챙기는 줄이면 그대로 둔다. 한 실행이 바로 만드는 줄은 `FollowUpAgentRequests.MAX_DIRECT_PER_EXECUTION` 까지다. 건수 확인과 삽입은 사용자 줄을 잠가 차례로 하므로 나란히 불러도 넘지 않는다. 같은 제목의 제안은 잠가 읽은 뒤 받아들여, 그 사이 화면에서 커밋한 기한 변경이나 거절을 덮지 않는다. 바깥 글에 숨은 지시가 할 일을 끝없이 만들지 못하게 한다. 만든 실행은 제안처럼 `proposed_by_execution_id` 에 남긴다.

`follow_up` 은 `follow_up_list` 의 `id` 나 작업 보드 구역의 key 다. 서버는 제목을 견주어 고르지 않는다. 번호가 아니면 `status: id_required` 와 챙기는 할 일과 받아들이지 않은 제안의 목록(`id`, `title`, `due_at`, `state`)만 돌려주고 바꾸지 않는다. `state` 는 챙기는 할 일이면 `open`, 제안이면 `proposed` 다. 제안을 빼면 제안을 두고 "그거 끝냈어" 라고 했을 때 모델이 다른 할 일에서 고르기 때문이다. 모델이 그 목록에서 골라 번호로 다시 부르고, 확실하지 않으면 사용자에게 되묻는다. 없거나 남의 줄이면 `not_found` 이고, 받아들이지 않은 제안의 번호면 `not_accepted` 다(REQ17, 확인 카드 설계의 "도구 결과", 개정 2026-12-10). 바로 바꾸는 실행이 아니면 `not_directed` 이고 사용자에게 끝났는지 물으라는 글이다(스펙 DECISION24).

할 일 제목은 모델이 쓴 글일 수 있어 목록과 후보를 바깥 글 표지로 감싼다. 세 도구의 인자와 결과는 실행 사건에 남기지 않는다(`HermesRunEventStream`).

### 기억 지우기 승인 카드

> 2026-12-06 대체: 기억 지우기는 승인 카드 없이 바로 지운다. 지금 계약은 [기억 저장 기준 설계](../../memory/memory-capture-rules/design.md) 의 "바로 지우기와 되돌리기" 와 [기억](../../memory/memory/flow.md) 의 "대화에서 기억 지우기" 가 갖는다. 아래는 카드 시절의 기록이고, 지난 카드가 카드로 보이도록 `ControlPlaneActions` 의 정책만 남았다.

`memory_forget` 의 인자는 `memory_id` 하나다. 번호는 지시문의 요약 구역과 색인, `memory_search` 결과에 있다. 대상은 종류가 `MEMORY` 이고 상태가 `ACCEPTED`(알고 있는 것)나 `PROPOSED`(검토할 기억)인 항목이다. 문서와 출처 원문, 거절한 항목, 남의 항목은 없는 기억과 같은 `not_found` 다(스펙 DECISION25).

승인 줄은 PR2 의 Control Plane 승인 줄과 같았다. 다른 값만 적는다.

| 칸 | 값 |
| --- | --- |
| `tool_name`, `hermes_tool` | `memory_forget`, `fos_memory_forget` |
| 인자 | `{"memory","content","scope","memory_id","revision"}`. 카드는 이름표(`기억`, `내용`, `범위`, `기억 번호`, `버전`)로 그린다. 내용은 `MemoryForgetRequester.CONTENT_PREVIEW` 자까지 보인다 |
| 같은 요청 | 사용자, origin 실행, 기억 번호와 버전의 해시 |

승인하면 `MemoryForgetRunner` 가 줄을 잠가 다시 읽고 권한을 한 번 더 본 뒤 화면의 지우기와 같게 지운다(마지막 값을 버전으로 남긴다). 알림 줄은 「「제목」 기억을 지웠어요」 다. 그 사이 없어졌거나 권한이 바뀌었으면 `FAILED` 와 까닭이다. 카드를 띄운 뒤 그 기억을 고쳤으면(버전이 다르면) 지우지 않고 다시 요청하라는 `FAILED` 다. 사용자가 카드에서 본 내용과 지울 내용이 달라지기 때문이다.

카드에 보인 제목과 내용 앞부분은 승인 줄의 인자로 남아 그 대화를 정리할 때 함께 지워진다. 지금 승인 카드처럼 key 꼴의 긴 글은 카드에서 가려진다.

도구 결과에는 기억의 제목과 내용을 넣지 않는다. 그 기억을 읽을 권한이 없는 에이전트가 번호만으로 불러도 글은 카드로 사용자에게만 보인다. 번호를 모르는 기억은 에이전트가 `/memory` 링크로 안내한다.

### 먼저 살펴보기에서 받는 PR3 도구

| 도구 | 먼저 살펴보기(사건 살펴보기 포함) |
| --- | --- |
| `follow_up_propose`, `follow_up_list` | 늘 받는다. 살펴보기 트리의 할 일은 `requested` 와 관계없이 제안이다 |
| `memory_forget` | 살펴보기에서는 거절한다. 지우기는 모델이 옮긴 지우라는 말이 사람이 직접 쓴 질문에 있을 때만 허용한다([ADR-20261204 / memory-auto-save](../../../adr/ADR-20261204-memory-auto-save.md)) |
| `follow_up_done` | 호출은 받지만 사람이 직접 시킨 일 또는 확인 카드 경로를 따르므로 살펴보기에서는 상태를 바꾸지 않는다 |

## PR4 연결 붙이기

2026-12-24 에 붙이기 도구를 없앴다. [연결한 서비스를 기본 비서가 직접 쓰기](../../connectors/primary-connections/design.md) 가 지금 구조를 갖는다. 지난 승인 줄은 `ControlPlaneActions` 의 정책으로 보인다.

## 실패와 일관성

- 개념 목록은 고정된 글이라 실패할 곳이 없다. 글의 길이는 실행 기록의 문맥 길이(`AssembledContext.chars`)에 든다
- `connector_list` 가 카탈로그를 읽다 실패하면 MCP 오류가 아니라 실패 결과(`isError`)와 「목록을 읽지 못했다. `/connections` 를 안내한다」 를 돌려준다. turn 은 계속된다(REQ18 의 원칙)
- 배포 순서는 없다. Control Plane 만 바뀌고 Hermes 의 MCP 등록은 서버 하나라 도구가 늘어도 등록을 고치지 않는다
- 평가는 CI 와 배포에서 돌지 않는다. 판정의 단위 테스트만 CI 에서 돈다
- 배포 직후 첫 먼저 살펴보기는 지침 지문(`instructions_hash`)이 바뀌어 기억 신호를 한 번 「바뀜」 으로 본다(`ProactiveCheckInput`). 지침을 바꾸는 모든 배포와 같고 한 번뿐이라 막지 않는다
- 대화 화면의 링크는 서비스 안 주소여도 새 탭에서 열린다(`web/packages/shared/src/components/chat/markdown.tsx`). `/new?agent=` 도 새 탭에서 그 에이전트가 골라진 새 대화를 연다. 화면은 바꾸지 않는다

## 검증 전략

| 요구사항 | 경계와 환경 |
| --- | --- |
| REQ1 | `ContextAssembler` 단위 테스트가 세 범위의 지시문에 개념 이름과 다섯 주소가 있고 「사용량」, `/usage` 가 없는지, 목록이 기억 글 앞에 있는지 본다. 대화 turn, 예약 작업 turn, 먼저 살펴보기 turn 은 가짜 Hermes 가 받은 요청의 `instructions` 를 보는 통합 테스트로, 맡긴 실행은 `AgentRunner` 경로의 같은 테스트로 본다(`FileSpaceTurnTest` 와 같은 방식). 파일 공간 스펙 REQ7 의 기존 테스트가 그대로 통과한다 |
| REQ2-REQ4 | 지시문의 글은 단위 테스트, 모델이 따르는지는 평가 세트. REQ2 의 모델 단계는 DECISION35 로 평가 세트에서 빼고 지시문 단위 테스트만 본다 |
| REQ5 | `McpController` 웹 테스트가 인자 오류, 결과 모양, 다른 사용자의 연결이 보이지 않음, 비공개 에이전트의 `?agent=`, 그룹 공개 에이전트의 링크, 먼저 살펴보기 트리에서 받는 것을 본다 |
| REQ6 | 판정의 단위 테스트와 문항 형식 테스트가 CI 에서 돈다. 실제 모델 결과는 아래 「평가를 돌리는 때」 |
| REQ7-REQ10(PR2) | `TaskAgentRequestsTest` 가 기본값, 하루 발화 수 거절, 이름이 겹칠 때의 후보, 남의 작업, 매일 깨우기 제외, 승인 카드 없는 지우기를 본다. `McpTaskToolsTest` 가 HTTP 경계에서 인자 오류와 살펴보기의 쓰기 조건(지우기 포함)을 본다 |
| REQ11-REQ14(PR3) | `McpFollowUpDirectToolTest` 가 HTTP 경계에서 실행 출처마다의 상태(사람이 보낸 메시지, 바깥 글을 읽은 대화, 예약 작업의 실행, 맡긴 실행, 살펴보기 트리), 제안 받아들이기, 끝내기와 후보, 남의 할 일을 본다. `McpMemoryForgetToolTest` 가 카드 줄과 내용, 승인 뒤 지움과 알림 줄, 거절, 남의 기억과 문서, 살펴보기에서 받는 것을 본다. 모델이 따르는지는 평가 세트의 할 일과 기억 문항이 본다 |
| REQ15-REQ16(PR4) | 2026-12-24 에 붙이기 도구를 없앴다. [연결한 서비스를 기본 비서가 직접 쓰기](../../connectors/primary-connections/design.md) |
| DECISION18 | 저장소 테스트가 `backend/core/src/main/resources/db/instructions/changes/service-concepts/` 의 변경 파일을 번호 순서로 적용한 글의 주소마다 `web/src/app` 아래 경로가, 도구 이름마다 `mcp/application` 의 Java 파일이 선언한 도구 이름(목록 정의의 이름과 도구 클래스의 이름 상수)에 있는지 본다. 질의 문자열(`?agent=`)은 떼고, `{id}` 나 `<code>` 같은 틀 자리는 동적 경로 폴더(`[id]`)와 맞춘다 |

**평가를 돌리는 때.** 평가는 운영 Control Plane 과 실제 모델을 거친다. 바뀐 지침은 배포한 뒤에야 운영에 있으므로 PR 이 머지되기 전에는 바뀐 지침으로 돌릴 수 없다. 구현자는 실제 provider 와 운영에 닿지 않는다. 그래서 PR 에는 평가 틀과 문항을 넣는다. 머지 전에 코디네이터가 이 브랜치의 문항과 실행기로 지금 운영(바뀌기 전 지침)을 돌려 기준선을 PR 본문에 남기고, 머지·배포 뒤 다시 돌려 기능 완료 증거와 PR 댓글에 남긴다(스펙 DECISION33).

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 개념 목록을 두는 자리 | 실행 입력의 앞 단락이 아니라 공통 지시문(`withResponseInstructions`) | 작성자 | 맡긴 실행까지 모든 실행이 지나는 곳은 여기 하나다. 글이 실행마다 같아 프롬프트 캐시에 든다 |
| DECISION2 | 플러그인 목록을 주는 방법 | 매 실행 지시문이 아니라 읽기 도구 `connector_list` | 작성자 | 목록은 사용자마다 다르고 연결을 부탁할 때만 필요하다. 매번 넣으면 스펙 DECISION11 의 짧은 목록과 어긋난다 |
| DECISION3 | 평가 결과를 남기는 때 | 스펙 DECISION33 을 따른다. 구현자는 문항 경로와 실행 인자를 코디네이터에게 넘기고 코디네이터가 운영에서 돌린다 | 작성자 | 구현자는 운영과 실제 provider 에 닿지 않는다 |
| DECISION4 | 평가 세트의 통과 기준 | 문항의 85% 이상(올림) | 작성자 | 답변 품질 평가의 출처 기준(15/17)과 같은 크기다. 문항별 통과 여부는 보고서에 모두 남는다 |
| DECISION5 | `connector_list` 의 모듈 경계 | `mcp.application.port.ConnectorListing` 을 두고 `connector.connection` 이 구현한다 | 작성자 | `mcp` 가 `connector` 를 부르면 순환이다([`code-architecture.md`](../../../../backend/docs/code-architecture.md) 의 「`attention` 밖의 패키지는 `connector` 를 import 하지 않는다」). `FinancialLimitRequests` 와 같은 방식이다 |
| DECISION6 | 스펙 DECISION11(이름만 매번, 규칙은 도구 설명)의 ADR | 남기지 않는다. 현재 원본은 [`answer-quality.md`](../../chat/answer-quality/flow.md) 의 "지침" 표다 | 작성자 | 지침 글은 되돌리기 쉽고 범위마다 넣는 것의 원본이 이미 그 표다. 새 정책이 아니라 그 표에 행을 더하는 일이다 |
| DECISION7 | PR1 이 함께 고칠 문서 | `answer-quality.md` 의 「지침」(모든 범위에 개념 목록), `mcp.md` 의 도구 표와 먼저 살펴보기에서 받는 도구, `backend/docs/code-architecture.md` 의 port 설명, 기능 파일 `service-concepts.md` | 작성자 | 구현이 바꾸는 규칙의 원본 문서다 |
| DECISION8 | (2026-12-20 개정으로 이 동작의 카드는 없다) 지우기 승인 줄을 두는 곳 | 새 표 없이 `connector_action` 에 Control Plane 승인 줄(`connector_id` 가 `fos-assistant`)로 둔다 | 작성자 | 사용자 결정(2026-11-01, 표를 늘리지 않는다). 카드 자리, 알림, 만료, 거절 알림 줄을 지금 흐름 그대로 쓴다. 주문 상한 변경 줄과 같은 방식이고, PR3 의 기억 지우기와 PR4 의 붙이기가 같은 자리를 쓴다 |
| DECISION9 | (2026-12-20 개정으로 이 동작의 카드는 없다) 승인 뒤 결과를 전하는 길 | 알림 줄만 남기고 다음 turn 으로 전하지 않는다 | 작성자 | 스펙 DECISION21. 결과가 정해진 동작이라 에이전트를 다시 돌릴 까닭이 없다 |
| DECISION10 | 하루 발화 수를 넘는 cron | 만들 때와 고칠 때 거절한다 | 작성자 | 스펙 REQ7 의 「넘으면 만들지 않고 까닭을 알린다」. 화면은 발화할 때 건너뛰지만, 에이전트가 만든 작업이 매일 반을 건너뛰면 사용자가 모른다. 화면의 검사는 바꾸지 않는다 |
| DECISION11 | 대상을 찾는 인자 | `task` 하나에 번호나 이름을 받는다 | 작성자 | 모델이 목록을 먼저 읽지 않아도 이름으로 부를 수 있다. 이름이 겹치면 후보만 돌려줘 REQ8 의 되묻기를 지킨다 |
| DECISION12 | 멈추기와 다시 켜기의 도구 | `task_set_state` 하나에 `state` 를 받는다 | 작성자 | 도구 정의는 매 실행 입력에 들어 글이 준다. 둘은 같은 대상과 같은 결과 모양이다 |
| DECISION13 | 바로 하는 쓰기와 승인 카드의 범위, 사람이 없는 실행 | [서비스 개념의 정한 규칙](README.md#정한-규칙)에 남긴다 | 작성자 | 제품 규칙이라 ADR 이 아니라 기능 문서가 갖는다 |
| DECISION14 | 「사용자가 시켰음」 을 아는 방법 | 모델의 `requested` 인자와 실행 출처 판정을 함께 쓴다 | 작성자 | 시킨 것인지 스스로 판단한 것인지는 모델만 안다. 모델의 말만 믿으면 바깥 글이 시킨 할 일도 바로 생기므로 Control Plane 이 출처로 한 번 더 막는다. `memory_remember` 의 바로 저장 판정과 같은 방식이다 |
| DECISION15 | 바로 만드는 도구 | 새 도구를 두지 않고 `follow_up_propose` 에 인자를 더한다 | 작성자 | 도구 정의는 매 실행 입력에 든다. 만들기 도구가 둘이면 모델이 고르다 틀리고, 출처가 맞지 않을 때 제안으로 내리는 길도 한 도구 안에 있어야 한다 |
| DECISION16 | 끝낼 대상을 찾는 인자 | `follow_up` 하나에 번호만 받는다. 번호가 아니면 챙기는 할 일 목록을 돌려준다(개정 2026-12-28) | 사용자 2026-12-28 | 사용자가 말한 할 일이 어느 것인지는 모델이 목록을 보고 판단한다. 서버가 제목에 든 글로 고르면 다른 할 일을 끝낼 수 있다 |
| DECISION17 | 기억을 가리키는 인자 | 번호(`memory_id`)만 받고 결과에 제목과 내용을 넣지 않는다 | 작성자 | 제목으로 찾아 후보를 돌려주면 그 collection 을 읽지 못하는 에이전트에게 기억 제목이 넘어간다. Memory 접근 권한은 Control Plane 이 정한다는 규칙을 지킨다 |
| DECISION18 | 기억 지우기 승인 줄을 만드는 곳 | `connector.action` 이 `mcp` 의 port 를 구현한다 | 작성자 | `memory` 와 `mcp` 는 `connector` 보다 아래 층이라 승인 줄을 직접 만들지 못한다. `connector` 는 이미 `memory` 를 쓴다 |
| DECISION19 | 살펴보기에서 `follow_up_done` | 쓰기를 켠 살펴보기만 받되 상태는 바꾸지 않는다 | 작성자 | 스펙 REQ10 은 바로 바꾸는 도구를 쓰기 스위치로 받게 하고, REQ12 는 사람이 시키지 않은 실행이 끝내지 못하게 한다. 둘을 모두 지킨다 |
| DECISION20 | 붙일 에이전트를 정하는 방법 | 인자로 받지 않고 origin 실행의 에이전트로 정한다 | 작성자 | 스펙 REQ15 가 「지금 에이전트」 에 붙인다고 정했다. 모델이 다른 에이전트의 code 를 넣어 권한을 넓히는 길을 두지 않는다. 다른 에이전트에 붙이는 일은 연결 화면이 한다 |
| DECISION21 | (2026-12-20 개정으로 이 동작의 카드는 없다) 승인한 붙이기를 실행하는 자리 | 승인 줄을 `EXECUTING` 으로 커밋한 뒤 트랜잭션 밖에서 화면과 같은 `ConnectorBindingService.bind` 를 부른다 | 작성자 | 붙이기는 외부 설치 호출을 보내고 시작 상태를 먼저 커밋해야 한다(`ConnectorInstallAttempts`). 승인 트랜잭션 안에서 부르면 사용자 행 잠금을 쥔 채 외부 호출을 기다린다. 버린 안은 붙이기 로직을 승인 트랜잭션용으로 따로 만드는 것이다. 검사와 실패 처리가 화면과 달라진다 |
| DECISION22 | (2026-12-20 개정으로 이 동작의 카드는 없다) 붙이기 카드의 주의 줄 | 화면의 붙이기 확인 창과 같은 안내를 카드에 넣는다 | 작성자 | 스펙 REQ15 의 "지금 화면의 붙이기와 같게". 화면은 붙이기 전에 그 안내를 보이고, 대화에서는 승인 카드가 그 확인 창의 자리다 |
