# 계획 카드 기술 설계

covers: `docs/features/agent/plan-preview/spec.md`

스펙은 [`spec.md`](spec.md)(확인 2026-12-06)다. 요구와 결정의 뜻은 스펙이 갖고, 이 문서는 그것을 어느 코드가 어떻게 맡는지를 정한다.

계획 카드는 [큰 작업 카드 설계](../multi-task-card/design.md) 가 만든 일과 하위 작업 줄(`delegated_subtask`)을 그대로 쓴다. 비서가 `agent_delegate_steps` 를 `preview: true` 로 부르면 Control Plane 이 계획과 하위 작업을 저장한다. 조건이 갖춰진 계획의 줄은 `WAITING` 이 되어 차례 정하기로 들어간다. 그래서 시작한 뒤의 흐름(차례, 멈춤, 질문, 그만두기, 결과 답)은 바뀌지 않는다.


## 자동 시작

2026-12-16에 바뀐 시작 흐름이다. 아래의 단추로 시작하는 기존 경로는 조건 입력, 명시적으로 보류한 계획, 실패한 로그인 확인을 다시 시도할 때 쓴다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
    A["비서: 단계와 조건을 보냄"] -->|"preview, questions, known, login_check, plan_only"| B["서버: 계획 저장"]
    B --> C{"서버: 필요한 조건을 받았나"}
    C -->|"아직 답할 조건이 있음"| D["사용자: 조건 보내기"]
    C -->|"조건이 갖춰짐"| E{"서버: 로그인 먼저 확인하는 계획인가"}
    D -->|choices| E
    B -->|"계획만 표시 요청"| P["서버: 계획을 보이고 기다림"]
    E -->|"아니오"| F["서버: 하위 작업을 대기열에 넣음"]
    E -->|"예"| G["비서: 로그인 상태 확인"]
    G -->|"로그인 완료 · work_id"| F
    G -->|"로그인 입력 필요"| H["사용자: 로그인 카드에서 확인"]
    H --> G
    G -->|"확인 실패"| I["서버: 계획을 시작 전 상태로 돌림"]
    classDef server fill:#dbeafe,stroke:#2563eb,color:#1e3a8a
    classDef model fill:#ede9fe,stroke:#7c3aed,color:#4c1d95
    classDef human fill:#dcfce7,stroke:#16a34a,color:#14532d
    class B,C,E,F,I,P server
    class A,G model
    class D,H human
```

- 서버는 저장한 계획의 요청 키를 확인하고 같은 사용자 잠금에서 시작 요청을 한 번만 기록한다. 조건 질문이 없으면 `known` 값을 조건으로 남겨 바로 대기열에 넣는다. 로그인 확인이 필요하면 계획이 붙은 답을 마친 뒤 기존 이어 가기 차례에서 확인한다.
- 로그인 확인을 기다리는 동안 그만두거나 기한을 넘긴 계획은 이어 가기를 열지 않는다. 로그인 카드도 작업 시작도 없이 이어 가기가 끝나면 다시 시도할 수 있다.
- 대기열에 넣은 뒤에도 카드에 `plan.state: STARTED` 로 단계와 설명을 남기고 같은 일의 진행을 아래에 보인다. 고치기는 답장을 쓴다. 이미 시작한 일의 수정은 비서가 그 일을 멈추고 새 계획을 만드는 방식으로 처리한다.
- 기존 시작 API는 카드에서 조건을 보낼 때와 보류하거나 실패한 계획을 다시 진행할 때 쓴다. 결제와 외부 쓰기의 확인은 각 실행 경로가 맡는다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 비서가 `agent_delegate_steps` 에 `preview: true` 를 주면 일을 저장하되 줄 상태를 `PLANNED` 로 둔다. 차례 정하기는 `WAITING` 만 고르므로 하위 작업이 돌지 않고, 사용자 실행 한도와 브라우저 차례도 차지하지 않는다. 카드 응답의 일 카드가 `plan` 칸으로 계획을 보인다. 아래 "계획 만들기" |
| REQ2 | 계획을 보일지는 비서가 도구 설명과 turn 지시를 따라 판단한다(스펙 DECISION28). `preview` 없이 부르면 지금 그대로다. 품질 묶음 `plan-preview` 가 본다 |
| REQ3 | 단계마다 `name` 과 새 칸 `summary`(무엇을 하는지 한 줄)를 받는다. 단계 하나가 줄 하나라 시작한 뒤 큰 작업 카드의 줄과 이름, 순서가 같다. 조건 단계는 줄이 아니라 계획 JSON 의 `questions` 이고 화면이 1번 단계로 그린다. 아래 "계획 저장" |
| REQ4 | `questions` 는 0~3개, 질문마다 `key`, `label`, `chips`(1~6개)다. 4개 이상이면 도구가 거절한다. 직접 입력은 늘 열린다 |
| REQ5 | `questions` 가 비면 조건 단계가 없고 "이대로 시작" 한 번으로 시작 API 를 부른다 |
| REQ6 | 칩 선택은 웹 상태에만 있다. 시작 API 가 질문마다 빈 값이 없는지 다시 보고, 빠졌으면 거절한다. 웹은 그 전에 단추를 막는다 |
| REQ7 | 시작 API 가 고른 값과 비서가 대화에서 읽은 조건(`known`)으로 조건 줄을 만들어 계획 JSON 의 `conditions` 에 적는다. 하위 작업을 시작할 때 Control Plane 이 지시 뒤에 조건 구역을 붙인다. 카드 응답의 `conditions` 가 "조건:" 줄이다. 같은 일 번호라 같은 자리에서 큰 작업 카드가 된다. 아래 "시작하기", "카드 응답" |
| REQ8 | 웹이 "고칠게요" 로 입력창을 채우고 그 계획이 붙은 답을 가리키는 답장으로 보낸다. 고르던 값은 보내기 요청의 새 칸 `planChoices` 로 Hermes 입력에만 들어간다. 비서가 `agent_delegate_steps` 에 `preview: true` 와 그 `work_id` 를 주면 그 일의 계획을 통째로 바꾼다. 새 일이 생기지 않는다. 아래 "계획 고치기" |
| REQ9 | 기한은 `planned_at`(마지막으로 만들거나 고친 시각)에서 24시간이다. 시작 API 와 도구는 그 계산으로 거절하고, 웹은 서버 시각으로 타이머를 걸어 새로 고치지 않아도 접는다. 1분 훑기가 기한이 지난 줄을 `UNSTARTED` 로 정리한다. 다른 말은 계획 줄을 건드리지 않는다. 아래 "기한" |
| REQ10 | 사람이 없는 실행은 지금 `WorkDelegations.kindOf` 가 `PLAIN` 으로 보아 일을 만들지 않는다(큰 작업 카드 설계 DECISION14). `preview` 도 일을 만드는 실행만 받으므로 계획 카드가 생기지 않는다. 스펙 REQ10 의 인수 조건 문장을 지금 동작에 맞게 이 PR 에서 개정한다. 아래 "사람이 없는 실행" |
| REQ11 | 품질 묶음 `plan-preview` 에 스펙 REQ11 의 네 문항을 둔다. 평가 실행기가 계획 카드를 화면과 같은 길로 누르거나 두게 하고, 시작하지 않은 계획을 끝난 일로 본다. 아래 "품질 평가" |
| REQ12 | 시작 API 는 이미 시작했는지 보기, turn 잠금 잡기, 시작 요청 적기를 한 사용자 잠금 안에서 하고, 적기는 `start_requested_at is null and status = 'PLANNED'` 조건부 update 다. 뒤 요청은 앞 요청이 적은 상태를 읽어 바뀐 카드를 돌려준다. 접힌 계획과 바뀐 계획(`plannedAt` 이 다름)은 시작하지 않는다 |
| REQ13 | 실제 시작은 시작 API(로그인 확인이 없는 계획)나 새 MCP 도구 `agent_plan_start`(로그인을 먼저 볼 계획)만 한다. `agent_plan_start` 는 사람이 단추를 누른 계획(`start_requested_at` 이 있음)만 받는다. 말로 시작하라고 하면 도구가 거절하고 단추를 눌러 달라는 안내를 돌려준다. 지금 있는 더하기와 다시 하기(`work_id`, `replaces`)도 시작하지 않은 계획에는 거절한다. 아래 "계획을 지키는 검사" |
| REQ14 | 계획을 만들 때 비서가 `login_check: true` 를 주면, 시작 API 는 줄을 `WAITING` 으로 바꾸지 않고 `start_requested_at` 만 적은 뒤 사용자 메시지 없는 이어 가는 turn 을 연다. 그 turn 의 답은 계획 카드가 붙은 답의 이어짐이라 로그인 카드가 계획 카드 바로 아래에 뜬다. 로그인을 마치면 지금 이어 가기(큰 작업 카드 PR4)가 다시 turn 을 열고 비서가 `agent_plan_start` 를 부른다. 아래 "로그인을 먼저 볼 계획" |
| REQ15 | 고르던 값은 웹 메모리에만 둔다. 시작 API 가 받은 값만 `conditions` 로 저장한다 |
| REQ16 | 웹은 답할 수 없는 자리(보관함 대화, 이전 버전)에서 계획 카드를 기한과 상관없이 단계 목록만 읽기 전용으로 그린다. 서버는 시작과 고치기를 열린 계획에만 받는다. 열린 계획은 쓸 수 있는 대화이고 그 답이 지금 버전인 계획이다. 아래 "열린 계획" |
| REQ17 | 비서가 직접 하던 사이트 조작과 돈이 드는 일도 단계 하나인 계획으로 보인다. 단계의 `agent_code` 를 비우면 계획을 만든 turn 의 에이전트(비서 자신)가 맡는다. 시작하면 하위 작업 하나인 일이라 큰 작업 카드가 된다. 아래 "비서가 직접 하던 일" |

## 책임과 경계

| 모듈 | 이번에 갖는 것 |
| --- | --- |
| `orchestration` | 계획의 저장과 상태 전이. 새 클래스 둘(이름은 plan 이 정한다)을 둔다. 하나(예 `WorkPlanDrafts`)는 계획 만들기와 고치기, 다른 하나(예 `WorkPlans`)는 열린 계획 판정, 시작 요청과 시작, 되돌리기, 접기, 기한 정리다. `WorkDelegations`(499줄), `SubtaskScheduler`(496줄), `Subtasks`(490줄)는 그때의 파일 길이 상한(500줄, 지금은 폐지)에 닿아 있어 새 클래스로 넘기는 한두 줄과 거절 검사만 더한다. 하위 작업 입력에 조건 구역을 붙이는 일은 `SubtaskRunner` 가 한다. turn 은 모른다 |
| `mcp` | `agent_delegate_steps` 의 새 인자 검사, 새 도구 `agent_plan_start`, `agent_stop` 의 `work_id`. `McpWorkTools` 가 496줄이라 계획 인자의 해석과 새 도구는 새 클래스로 나눈다 |
| `connector` | 카드 응답의 `plan` 과 `conditions` 칸(계획 칸 조립은 새 클래스, `DelegatedTaskCards` 가 490줄이다), 계획 카드를 완료한 일 목록(`FinishedTaskCards`)과 그 밖의 카드 소비자에서 빼기, 시작 API(새 컨트롤러), 로그인을 먼저 볼 계획의 시작 turn 과 그 turn 이 닫힌 뒤 "시작 전" 으로 되돌릴지의 판정(새 클래스, 지금 `ChatService.runContinuation` 을 부른다) |
| `quality` | 평가 실행기가 계획 카드를 누르거나 두기(`EvalCards`), 시작하지 않은 계획을 끝난 일로 보기(`DeployCheckObserver`) |
| `chat.turn` | 보내기 요청과 대기 저장 요청의 `planChoices` 를 Hermes 입력 구역으로 넣는다. `ChatService` 가 498줄이라 입력 구역은 입력을 만드는 쪽(지금 답장 구역 `ReplyInput` 옆)에 둔다. 시작 turn 의 답을 앞 답의 이어짐으로 저장하는 일은 지금 `runContinuation` 과 `TurnIntent.LoginContinuation` 을 그대로 쓴다 |
| `web` | 계획 카드 그리기, 칩 선택, "이대로 시작" 과 "고칠게요", 기한 타이머, 읽기 전용 자리, 위 막대 셈에서 계획 빼기 |
| `hermes` | 바뀌지 않는다 |

**의존 방향은 지금 층 순서(`TopLevelPackageOrder`) 그대로다.** 아래부터 `browser`, `usage`, `chat`, `orchestration`, `mcp`, `connector` 다.

| 거꾸로 써야 하는 것 | 방법 |
| --- | --- |
| `orchestration` 의 시작이 로그인을 먼저 볼 계획에서 이어 가는 turn 을 연다 | 시작 API 가 `connector` 에 있어 `connector` 가 직접 turn 을 연다. `orchestration` 은 turn 을 모른다 |
| "시작 중" 을 되돌릴지 그 turn 이 만든 열린 넘기기로 정한다 | 넘기기를 아는 `connector` 가 turn 을 연 자리에서 turn 이 끝난 뒤 판정하고, `orchestration` 의 되돌리기(`WorkPlans`)를 부른다. `TurnClosed` 사건은 어느 turn 인지 담지 않아 쓰지 않는다 |
| 열린 계획 판정이 그 답이 지금 버전인지 본다 | `orchestration` 이 `chat` 을 읽는다. 층 순서대로라 port 가 필요 없다 |
| `planChoices` 를 받는 `chat.turn` 이 그 계획을 안다 | 알 필요가 없다. 사람이 쓴 값이라 일 번호를 확인하지 않고 사용자 글처럼 입력 구역에 넣는다 |

**코드는 사이트와 일의 종류를 나누지 않는다.** 어느 일이 계획 카드를 보일 일인지, 로그인을 먼저 볼 일인지, 무엇을 조건으로 물을지는 비서가 정해 도구 인자로 넘긴다(스펙 DECISION28). Control Plane 은 그 인자의 모양을 검사하고 상태를 지킨다. 사람이 없는 실행인지는 지금 실행의 종류로 정하므로 사이트별 분기가 아니다.

## 인터페이스와 데이터

### 계획 저장

새 테이블은 없다. 계획은 일이고 하위 작업 줄이 계획의 단계다. [테이블을 추가하는 기준](../../../../backend/docs/data-schema.md#테이블을-추가하는-기준) 에서 계획은 일과 1:1 이고 수명도 같아 새 테이블이 아니라 `delegated_subtask` 의 칸이다(DECISION1).

`delegated_subtask.status` 에 두 값을 더한다.

| 값 | 뜻 |
| --- | --- |
| `PLANNED` | 계획만 보인 줄. 차례 정하기, 훑기의 실행 정리, 4자리 셈, 브라우저 차례가 보지 않는다. 끝 상태가 아니다 |
| `UNSTARTED` | 시작하지 않고 접은 줄. 끝 상태다. 실행이 없어 결과 답이 없다. 접을 때 `ended_at`, `work_finished_at` 을 함께 적어 일의 마무리(`settleWork`)를 거치지 않는다 |

칸 셋을 더한다. 일의 값이라 같은 일의 줄마다 같은 값을 적는다(큰 작업 카드 설계 DECISION1 의 방식).

| 칸 | 뜻 |
| --- | --- |
| `work_plan_text` | 계획 JSON. 모델이 쓴 글과 사용자가 고른 값이 들어 `text_key_id` 로 암호화한다. AAD 는 `delegated_subtask:<id>:work_plan_text:user:<user_id>` 다. 계획 없이 만든 일은 NULL |
| `planned_at` | 계획을 마지막으로 만들거나 고친 시각. 기한의 기준이다. 계획으로 시작한 일인지도 이 칸으로 안다(시작한 뒤에도 남는다) |
| `start_requested_at` | 사람이 "이대로 시작" 을 누른 시각. 로그인을 먼저 볼 계획이면 시작 전까지 "시작 중" 이다 |

계획 JSON 의 모양은 아래다. 버전 칸 `v` 를 둔다.

| 칸 | 뜻 |
| --- | --- |
| `questions` | 조건 질문 0~3개. 질문마다 `key`(같은 뜻이면 고쳐도 같은 값), `label`("예산(1박)"), `chips`(1~6개, 각 40자까지) |
| `known` | 비서가 대화에서 읽은 조건 글 목록(스펙 DECISION23). 비면 빈 배열 |
| `steps` | 줄 번호마다 `summary`(무엇을 하는지 한 줄, 80자까지) |
| `loginCheck` | 시작하기 전에 비서가 이미 정해진 사이트의 로그인 상태를 볼지 |
| `conditions` | 시작할 때 확정한 조건 줄의 글. 시작 전에는 없다 |
| `withUserMessage` | 시작할 때 처음 계획을 만든 사용자 메시지 전체를 TXT 첨부로 넘길지 |
| `loginExecutionId` | 로그인 확인 turn 의 실행 번호. 그 turn 이 만든 카드를 마친 뒤 같은 계획만 이어 간다 |

인덱스는 더하지 않는다. 계획 줄은 일 번호와 대화로 찾고 지금 색인(`idx_delegated_subtask_work`, `idx_delegated_subtask_conversation`)이 덮는다. 지우는 길은 지금 대화 정리 그대로다. 운영 조회 권한은 `work_plan_text` 를 뺀다(운영 저장소가 갖는다).

```mermaid
---
config:
  look: handDrawn
---
stateDiagram-v2
    [*] --> PLANNED: preview 로 저장(시작 전)
    PLANNED --> PLANNED: 고치기(planned_at 새로 적음)
    PLANNED --> WAITING: 이대로 시작(로그인 확인 없음)
    PLANNED --> 시작중: 이대로 시작(loginCheck)
    시작중 --> WAITING: agent_plan_start
    시작중 --> PLANNED: 시작 turn 이 시작도 로그인 카드도 없이 끝남
    PLANNED --> UNSTARTED: 말로 그만두기, 그만두기 API, 맡긴 답의 중지, 기한 정리
    시작중 --> UNSTARTED: 말로 그만두기, 기한 정리
    WAITING --> [*]: 이후는 큰 작업 카드의 상태 그대로
    UNSTARTED --> [*]
```

"시작 중" 은 저장하는 상태가 아니라 `PLANNED` 이고 `start_requested_at` 이 있는 줄이다.

### 계획 만들기

`agent_delegate_steps` 에 인자를 더한다.

| 인자 | 뜻 |
| --- | --- |
| `preview` | 참이면 일을 계획으로 저장하고 시작하지 않는다 |
| `questions`, `known`, `login_check` | 위 계획 JSON 의 칸. `preview` 가 참일 때만 받는다 |
| 단계의 `summary` | 단계 한 줄 설명. `preview` 가 참이면 단계마다 필수다 |
| 단계의 `agent_code` | `preview` 가 참이면 비울 수 있다. 비우면 이 turn 의 에이전트다(아래 "비서가 직접 하던 일") |

- 일을 만드는 실행(`WorkOrigin.WORK`)만 받는다. 그 밖은 지금처럼 거절하고 `preview` 를 따로 보지 않는다
- `preview` 에서 `with_user_message: true` 를 주면 최초 계획을 만든 실행의 사용자 메시지를 시작할 때 기존 TXT 첨부로 넘긴다. 계획을 고칠 때도 그 출처를 쓴다. 계획을 저장하거나 고칠 때는 최초 메시지가 있고 모든 단계의 에이전트가 요청자 소유의 비공개인지 확인한다. 하나라도 맞지 않으면 고칠 방법을 알려 주고 계획을 저장하지 않는다. TXT 는 만들지 않는다. 하위 작업이 실제로 실행될 때 처음 계획을 만든 실행에서 메시지를 찾아 요청자 소유의 비공개 에이전트에게만 넘긴다. 권한이 바뀌거나 원문을 준비하지 못하면 그 하위 작업을 실행하지 않고 보고에 까닭을 남긴다(스펙 DECISION31).
- `preview` 와 `replaces` 를 함께 주면 거절한다. 계획 고치기는 단계 목록 전체를 다시 준다
- 검사와 저장은 새 클래스(`WorkPlanDrafts`)가 한다. `WorkDelegations.create` 는 `preview` 면 그쪽으로 넘기기만 한다
- 검사는 지금 검사(키, `after`, 순환, 8개)에 질문 수와 칩 수, 길이를 더한다. 하나라도 어기면 아무것도 저장하지 않고 고칠 방법으로 거절한다
- 저장은 지금 `SubtaskScheduler.create` 길에 상태 `PLANNED` 와 계획 칸을 넘겨 한 트랜잭션에 한다. 저장 뒤 차례 정하기를 부르지 않는다
- 응답은 `work_id`, `status: PLANNED`, 단계마다 `subtask_id` 와 "계획 카드를 보였다. 사용자가 카드의 이대로 시작을 누르면 시작된다. 시작했다고 말하지 말고 계획을 짧게 안내하고 답을 마친다" 라는 `note` 다. 맡긴 답의 기다림(`DelegationWaiter`)은 부르지 않는다

### 계획 고치기

`preview: true` 와 `work_id` 를 함께 주면 그 일의 계획을 바꾼다(스펙 DECISION6, DECISION18, DECISION19).

- 열린 계획이고 `start_requested_at` 이 비어야 한다. 아니면 "이미 시작했다" 나 "24시간이 지나 접힌 계획이다. work_id 없이 새 계획으로 보인다" 로 거절한다
- 줄은 `seq` 로 맞춰 바꾼다. 남는 줄은 이름, 지시, `after` 를 고치고, 모자라면 더하고, 넘치면 지운다. 맡은 에이전트는 엔티티 저장으로 바뀌지 않는 칸(`agent_id` 가 `updatable = false`)이라 지금 저장소의 `changeAgent` 로 바꾼다. 첫 줄(`work_id` 인 줄)은 지우지 않아 일 번호가 바뀌지 않는다. `PLANNED` 줄은 실행이 없어 지워도 남는 기록이 없다. 새 단계 목록의 `after` 로 모든 줄의 `depends_on` 을 다시 적어, 지운 줄을 가리키는 번호가 남지 않게 한다. 모두 사용자 잠금 안의 한 트랜잭션이다
- 모든 줄의 `work_plan_text` 와 `planned_at` 을 새로 적는다. 같은 고침 요청이 다시 오면 첫 줄의 `edit_keys` 로 알아보고 다시 고치지 않는다(지금 고침과 같다)
- 어느 계획을 고칠지는 비서가 정한다. 비서가 번호를 찾도록 인자 없는 `agent_status` 가 열린 계획을 `status: PLANNED` 와 단계 이름으로 함께 준다. 기한이 지난 계획은 주지 않는다

**"고칠게요" 의 화면 쪽.** 웹은 입력창에 "계획을 이렇게 고쳐 줘: " 를 넣고 답장 대상을 그 계획이 붙은 답(`anchorMessageId`)으로 정한다. 답장의 인용 상자와 실행 입력은 [지난 선택 카드 열어 두기 설계](../../chat/open-ask-cards/design.md) 의 답장 길(`reply.messageId`, 도는 turn 이 있으면 대기 저장의 `replyMessageId`)을 그대로 쓴다. 인용 상자의 글은 그 계획 카드의 일 이름이다. 고르던 조건 값은 보내기 요청과 대기 저장 요청의 새 칸 `planChoices`(질문 `label` 과 값의 목록, 합쳐 500자까지)로 보낸다. `chat.turn` 은 그 값을 "사용자가 계획 카드에서 고르던 조건" 구역으로 Hermes 입력에만 넣고 `chat_message` 에 저장하지 않는다(스펙 DECISION25). 도는 turn 이 있어 대기 저장으로 가면 대기 줄 JSON(`conversation.pending_messages`)의 그 글에 보낼 때까지만 남고, 보내며 지운다. 대기 글 여럿을 합칠 때는 글마다의 `planChoices` 를 그 글의 구역으로 따로 넣는다(지난 선택 카드의 글마다 답장 구역과 같다)(DECISION9). 고친 계획이 오면 웹은 같은 `key` 의 질문에 고르던 값을 그대로 둔다.

### 계획을 지키는 검사

시작하지 않은 계획(줄이 `PLANNED`)은 아래 경로가 시작시키거나 반쯤 바꾸지 못하게 한다. 판정은 사용자 잠금 안에서 최신 줄로 한다(rule-68).

| 지금 경로 | 계획을 만나면 |
| --- | --- |
| `agent_delegate_steps` 의 `work_id` 더하기(`preview` 없음) | 거절한다. "시작하지 않은 계획이다. preview: true 와 work_id 로 단계 목록 전체를 다시 준다". 지금 `WorkDelegations.edit` 의 잠금 안 검사에 더한다. 그대로 두면 `DelegatedSubtask.waiting` 이 `WAITING` 줄을 넣어 단추 없이 돈다 |
| `replaces` | 같은 거절. 지금 `requeueAsNew` 는 `STOPPED` 가 아닌 줄을 `WAITING` 으로 바꾸므로 `PLANNED` 줄도 시작된다 |
| `agent_stop` 의 `subtask_id`, 줄 그만두기 API, 일 그만두기 API | 계획 전체를 접는다(`UNSTARTED`). 계획의 한 줄만 그만두는 것은 계획 고치기로 한다 |
| 맡긴 답의 중지(`stopWorksOfStoppedAnswers`) | 계획 전체를 접는다 |

도구 설명의 "진행 중인 일에 단계를 더하거나 고칠 때는 work_id 를 준다" 에 "시작하지 않은 계획은 preview 로 고친다" 를 더한다.

### 시작하기

`POST /api/v1/chat/conversations/{conversationId}/works/{workId}/start`

| 요청 칸 | 뜻 |
| --- | --- |
| `plannedAt` | 화면이 그린 계획의 `planned_at`. 그 사이 계획이 바뀌었으면 시작하지 않는다(rule-68) |
| `choices` | 질문 `key` 마다 값. 칩 글이나 직접 입력(100자까지) |

처리 순서는 이렇다.

1. 요청자의 대화이고 그 대화의 일인지 본다. 아니면 `CONVERSATION_NOT_FOUND` 다(rule-49)
2. 사용자 잠금(`UserExecutionLimiter.underUserLock`)을 잡는다. 3 부터 6 까지가 이 잠금 안이고 트랜잭션 밖에서 잡는다. 같은 계획의 시작 요청은 여기서 한 줄로 선다
3. 최신 줄을 읽어, 이미 시작했거나 "시작 중"(`start_requested_at` 이 있음)이면 아무것도 바꾸지 않고 200 과 지금 일 카드를 준다. 다음으로 열린 계획인지, `plannedAt` 이 같은지, 질문마다 값이 있는지 본다
4. `loginCheck` 가 참이면 turn 을 열 수 있는지 본다. 배포가 새 실행을 받는지 보고 대화 turn 잠금을 잡는다. 지금 `HandoffLoginContinuation.resume` 이 같은 순서다. 둘 다 기다리지 않고 바로 성패가 나고, turn 자리를 세는 `acquireTurn` 은 같은 사용자 잠금을 다시 잡으므로(`ReentrantLock`) 안에서 불러도 막히지 않는다. 못 잡으면 아무것도 바꾸지 않고 거절한다
5. 한 트랜잭션에서 모든 줄에 `start_requested_at = now` 를 `status = 'PLANNED' and start_requested_at is null and planned_at = ? and planned_at > now - 24시간` 조건으로 적고, `known` 과 고른 값으로 만든 조건 줄을 `work_plan_text.conditions` 에 적는다. `loginCheck` 가 거짓이면 같은 트랜잭션에서 모든 줄을 `WAITING` 으로 바꾸고 `queued_at` 을 새로 적는다. 바꾼 줄이 없으면(잠금 밖의 기한 정리가 먼저 접었다) 4 에서 잡은 turn 잠금을 turn 없이 놓고 409 `PLAN_CLOSED` 다
6. 트랜잭션을 커밋한 뒤 사용자 잠금을 놓는다
7. `loginCheck` 가 거짓이면 차례 정하기를 부른다
8. `loginCheck` 가 참이면 4 에서 잡은 잠금으로 아래 "로그인을 먼저 볼 계획" 의 시작 turn 을 돌린다

두 기기가 함께 누르면 뒤 요청은 2 에서 앞 요청이 6 까지 마치기를 기다린다. 그래서 뒤 요청은 3 에서 커밋된 `start_requested_at` 을 읽고 200 과 "시작 중" 카드를 받는다. 앞 요청이 쥔 turn 잠금에 닿지 않으므로 바쁨으로 거절되지 않는다(rule-68). turn 을 열 수 있는지 시작 요청을 적기 전에 보므로 적었다가 되돌리는 일이 없고, 다른 기기가 그 사이 "시작 중" 을 잠깐 보는 일도 없다. 잠금 안에서는 Hermes 를 부르거나 기다리지 않는다는 `underUserLock` 의 약속도 지킨다.

| 결과 | 응답 |
| --- | --- |
| 이겼다 | 200, 바뀐 일 카드. 로그인 확인이 없으면 큰 작업 카드, 있으면 "시작 중" 계획 카드다 |
| 이미 시작했거나 시작 중이다 | 200, 지금 일 카드. 두 번 누르기와 두 기기 누르기가 같은 화면이 된다 |
| 기한이 지났거나, 접혔거나, 열린 계획이 아니다 | 409 `PLAN_CLOSED`, 지금 일 카드 |
| `plannedAt` 이 다르다 | 409 `PLAN_CHANGED`, 지금 일 카드. 웹은 새 계획을 그리고 같은 `key` 의 값을 둔다 |
| 빈 질문이 있다 | 400 `VALIDATION_FAILED` |
| 시작 turn 을 열 수 없다 | 이미 시작 중인 계획은 3 에서 200 으로 끝나므로 여기 오지 않는다. 대화에 다른 turn 이 돌면 409 `CONVERSATION_BUSY`, 배포 중이면 지금 코드와 같은 `SERVICE_UPDATING`. 계획은 "시작 전" 그대로다 |

웹은 계획이 붙은 답이 아직 흐르는 동안 "이대로 시작" 을 막는다. 그 답의 turn 이 대화 잠금을 쥐고 있어 로그인을 먼저 볼 계획은 늘 바쁨으로 거절되고, 사용자가 답을 다 읽기 전에 누르는 일도 막는다.

**하위 작업의 입력.** 시작할 때 `SubtaskRunner` 가 지시 뒤에 "사용자가 시작 전에 정한 조건: <조건 줄>. 이 조건으로 하고 같은 조건을 다시 묻지 않는다." 구역을 붙인다. 지시 글(`task_text`)은 고치지 않는다. 조건 줄은 사용자가 칩이나 직접 입력으로 고른 값과, 비서가 대화에서 읽어 카드에 보이고 사용자가 "이대로 시작" 으로 확인한 값(`known`)이다. 외부 글이 아니라 `ExternalData` 로 감싸지 않고 사용자 확인 구역으로 넣는다.

**안전 확인은 그대로다**(스펙 DECISION14). 시작 API 와 `agent_plan_start` 는 줄 상태만 바꾸고 승인, 넘기기, 계정 연결의 상태를 건드리지 않는다. 시작한 하위 작업이 결제나 장바구니 담기를 하면 지금처럼 승인 카드와 넘기기가 따로 뜬다. 앞 결과 넘기기와 같이 저장하지 않고 시작할 때마다 만든다.

### 로그인을 먼저 볼 계획

스펙 DECISION22 대로 계획 카드가 먼저이고, 로그인은 "이대로 시작" 뒤에 [큰 작업 카드 설계](../multi-task-card/design.md) 의 "비서의 먼저 로그인(PR4)" 길로 받는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
    A[비서 turn: agent_delegate_steps preview, login_check] --> B[계획 카드 시작 전]
    B -->|이대로 시작| C[시작 API: start_requested_at 적음]
    C -->|loginCheck 거짓| D[줄을 WAITING 으로, 큰 작업 카드]
    C -->|loginCheck 참| E[이어 가는 turn: 확인할 사이트 판단]
    E -->|사이트가 아직 정해지지 않음| F[agent_plan_start]
    E -->|로그인 되어 있음| F
    E -->|로그인 화면| G[로그인 카드가 계획 카드 아래에 뜸]
    G -->|로그인 마침| H[지금 이어 가기 turn]
    H --> F
    F --> D
    E -->|시작도 로그인 카드도 없이 끝남| B
    classDef turn fill:#dbeafe,stroke:#1e40af
    classDef card fill:#fef3c7,stroke:#92400e
    classDef server fill:#dcfce7,stroke:#166534
    class A,E,H turn
    class B,G,D card
    class C,F server
```

- 시작 API 가 이긴 뒤 `connector` 가 지금 `ChatService.runContinuation` 길로 사용자 메시지 없는 turn(시작 turn)을 돌린다. 시작 안내는 계획 번호를 넘기고, 사이트가 정해져 있으면 작업 지식에 따라 로그인 상태를 보게 한다. 로그인이 되어 있으면 `agent_plan_start` 를 부르고 로그인 화면이면 로그인을 부탁하는 짧은 답으로 마친다. 사이트가 정해져 있는데 그 화면이 열리지 않거나(`page_unreachable`) 로그인 상태를 확인하지 못하면 시작하지 않고, 같은 주소를 다시 열지 않은 채 그 까닭을 알리는 짧은 답으로 마친다. 사이트가 정해지지 않았으면 사이트를 짐작해 열지 않고 로그인 확인 없이 시작한다. 답은 계획이 붙은 답(`origin_execution_id`)의 이어짐이라 로그인 카드가 계획 카드 바로 아래에 보인다
- 이미 저장된 계획에서 `loginCheck` 가 참이어도 사이트가 아직 정해지지 않았으면, 비서는 판매처를 되묻거나 로그인 상태를 확인하는 대신 `agent_plan_start` 로 그 계획을 시작한다. 하위 작업 도중 로그인이 필요해지면 큰 작업 카드 안의 해당 단계에서 받는다
- 대화 잠금을 못 잡으면 미루지 않고 거절한다. 사람이 방금 누른 단추라 바로 알려 다시 누르게 하는 편이 미뤘다가 서버가 다시 떠 잃는 것보다 낫다(DECISION5)
- 로그인을 마치면 지금 `HandoffLoginContinuation` 이 같은 대화에 이어 가는 turn 을 연다. 비서는 session 에 남은 시작 turn 을 보고 `agent_plan_start` 를 부른다
- **"시작 전" 으로 되돌리기.** 시작 turn 을 돌린 `connector` 의 새 클래스가 turn 이 끝난 자리(`finally`)에서 판정한다. 그 turn 의 실행(`started` 사건의 실행 번호)이 만든 열린 넘기기가 없고 계획이 아직 "시작 중" 이면 `WorkPlans` 의 되돌리기를 부른다. 되돌리기는 `start_requested_at = ?`(누른 시각)와 `status = 'PLANNED'` 를 조건으로 `start_requested_at` 과 `conditions` 를 비운다. 비서가 로그인 카드도 시작도 없이 끝났거나 turn 이 실패한 경우다. 로그인을 마친 뒤의 이어 가기 turn(`HandoffLoginContinuation.run`)도 끝난 자리에서 같은 판정을 한다. 이때는 그 넘기기를 만든 실행의 대화에 "시작 중" 계획이 있을 때만 본다. 사용자가 그 사이 보낸 다른 질문의 turn 은 판정하지 않는다. 그래서 로그인 카드가 열린 동안 계획이 되돌아가 `agent_plan_start` 가 거절되는 일이 없다
- 로그인 카드에서 "그만할래요" 를 누르면 지금처럼 그만두는 글이 비서에게 간다. 비서는 `agent_stop` 의 `work_id` 로 계획을 접는다(스펙 DECISION17). 비서가 접지 않아도 "시작 중" 은 `start_requested_at` 에서 24시간 뒤 접힌 것으로 본다(DECISION6)

새 MCP 도구 `agent_plan_start` 는 `work_id` 하나를 받는다. 요청자의 대화의 열린 계획이고 `start_requested_at` 이 있어야 한다. 그 줄을 모두 `WAITING` 으로 바꾸고 차례 정하기를 부른다. `start_requested_at` 이 없으면 "사용자가 카드의 이대로 시작을 눌러야 시작한다. 단추를 눌러 달라고 안내한다" 로 거절한다(스펙 REQ13). 이미 시작한 일이면 지금 상태를 돌려준다.

### 기한

24시간 판정은 계산으로 하고, 1분 훑기가 지난 줄을 정리한다(DECISION3).

| 자리 | 계산 |
| --- | --- |
| 카드 응답 | `PLANNED` 이고 `start_requested_at` 이 비면 `expiresAt = planned_at + 24시간`, 있으면 `start_requested_at + 24시간`. 지났으면 `plan.state` 가 `EXPIRED` 다 |
| 웹 | 서버 시각(`server-clock.ts`)으로 `expiresAt` 에 타이머를 걸어 접힌 모양으로 다시 그린다. 새로 고치지 않아도 접힌다 |
| 시작 API, `agent_plan_start`, 계획 고치기 | 같은 계산을 조건부 update 의 조건에 넣어 거절한다 |
| 인자 없는 `agent_status` | 기한이 지난 계획을 주지 않는다 |
| 1분 훑기 | 지금 `sweepOnce` 가 열린 일을 훑을 때 `WorkPlans` 의 기한 정리를 부른다. 기한이 지난 `PLANNED` 줄을 `UNSTARTED` 로 바꾸고 `ended_at`, `work_finished_at` 을 적는다. 그러면 그 일이 열린 일 목록(`findUsersWithOpenWork`, `findByUserIdAndWorkFinishedAtIsNull`)에서 빠져 버려진 계획이 쌓여도 훑기가 늘지 않는다 |

훑기가 상태를 바꿔도 읽기 전용 자리의 모양은 바뀌지 않는다. 그 자리는 `plan.state` 를 보지 않는다(아래 "열린 계획").

### 열린 계획

시작, 고치기, `agent_plan_start` 가 받는 계획은 아래를 모두 채운다. 판정은 `orchestration` 의 한 메서드가 갖는다.

- 줄이 `PLANNED` 다
- 기한이 지나지 않았다
- 대화가 쓸 수 있는 대화다(보관함 대화가 아니다)
- 계획을 만든 답이 그 질문의 지금 버전이다. 다시 만들기로 새 버전이 생기면 이전 버전의 계획은 열린 계획이 아니다

웹은 답할 수 없는 자리에서 계획 카드를 단계 목록만 읽기 전용으로 그린다. 판정은 지난 선택 카드의 읽기 전용 자리와 같다(지난 선택 카드 설계 "화면" 의 읽기 전용 행). 이 자리에서는 `plan.state` 와 기한을 보지 않으므로 하루가 지나도 모양이 바뀌지 않는다(스펙 REQ16).

### 접기

| 입구 | 하는 일 |
| --- | --- |
| `agent_stop` 의 새 인자 `work_id` | 열린 계획이거나 "시작 중" 이면 모든 줄을 `UNSTARTED` 로 바꾸고 `ended_at`, `work_finished_at` 을 적는다. 시작한 일이면 지금 일 그만두기(`SubtaskScheduler.stopWork`)와 같다 |
| 맡긴 답의 중지, 그만두기 API, `agent_stop` 의 `subtask_id` | 지금 그만두기(`SubtaskScheduler.stop`)가 계획을 만나면 그 일의 모든 줄을 `UNSTARTED` 로 접는다(위 "계획을 지키는 검사"). 지금 `stopOpen` 은 `PLANNED` 를 모르므로 바꾸지 않는다 |
| 1분 훑기 | 기한이 지난 계획을 접는다(위 "기한") |

`UNSTARTED` 는 실행이 없어 넘기기와 승인 정리(`SubtaskWaits`)를 부르지 않는다. 결과 답이 열리지 않는다(`SUCCEEDED` 가 없다).

### 비서가 직접 하던 일

스펙 DECISION27 대로 비서가 자기 도구로 하던 사이트 조작과 돈이 드는 일도 계획으로 보인다. 단계의 `agent_code` 를 비우면 계획을 만든 turn 의 에이전트가 맡는다. 맡을 수 있는 에이전트 구역은 지금 turn 의 에이전트를 빼므로(`DelegationTargetsInstructions`) 모델이 자기 code 를 모르기 때문이다. 시작하면 하위 작업 하나인 일이 되고, 같은 profile 의 새 session 에서 그 에이전트가 돈다. 맡을 수 있는 다른 에이전트에게 그 서비스가 있으면 비서는 지금처럼 그 에이전트를 단계의 `agent_code` 로 고른다. 비우는 것은 자기 도구로 하던 일뿐이다.

**같은 profile 의 위험.** Hermes 는 profile 마다 Control Plane 도구 호출을 하나씩 보낸다([비서 중심 대화 설계](../../chat/assistant-hub/design.md)). 비서 자신에게 맡긴 하위 작업이 도는 동안 사용자가 새 질문을 보내면 비서 turn 과 하위 작업의 도구 호출이 차례로 나가 서로 늦어진다. 하위 작업이 브라우저 차례를 기다리는 도구(`browser_turn_wait`, 20초 안팎)를 부르면 그동안 비서 turn 의 도구 호출이 멈춘다. 지금도 같은 profile 의 에이전트에게 맡기면 생기는 제약이고, 장바구니 담기 같은 짧은 일이 대상이라 받아들인다. PR2 배포 뒤 사람 계정 왕복에서 비서 turn 이 함께 돌 때의 지연을 본다(아래 "검증 전략").

`agent_delegate` 의 도구 설명에도 "사이트를 조작하거나 돈이 드는 일은 사람과 대화하는 중이면 agent_delegate 대신 agent_delegate_steps 의 preview 로 계획을 먼저 보인다" 를 더한다. 그대로 두면 비서가 `agent_delegate` 로 바로 맡겨 계획 카드를 건너뛴다(스펙 DECISION1).

하위 작업 안에서 `agent_delegate_steps` 는 지금처럼 거절되므로, 그 하위 작업이 다시 계획을 만들지 않는다. 거절 글에 "하위 작업 안에서는 계획 없이 맡은 일을 한다" 를 더한다.

### 사람이 없는 실행

예약 작업 turn, 먼저 살펴보기, 위임의 자식은 지금 `kindOf` 가 `PLAIN` 이라 일을 만들지 않고 지금 위임 그대로다. 그래서 계획 카드가 생기지 않는다(스펙 DECISION4). 결과 답 자동 turn 은 대화에 보이는 turn 이라 일을 만드는 실행이고, 비서가 판단하면 계획을 보일 수 있다. 스펙 DECISION30 이 이 동작을 정한다.

스펙 REQ10 의 인수 조건은 "큰 작업 카드가 도는 상태로 생긴다" 였지만 지금 코드는 사람이 없는 실행에서 일을 만들지 않는다(큰 작업 카드 설계 DECISION14). 스펙의 뜻은 "지금처럼" 이라 이 PR 에서 REQ10 의 인수 조건을 "계획 카드 없이 지금 위임이 바로 돈다" 로 개정하고 개정 줄을 단다.

### 카드 응답

`GET /api/v1/chat/conversations/{conversationId}/tasks` 의 일 카드에 칸 둘을 더한다.

| 칸 | 값 |
| --- | --- |
| `plan` | 시작하지 않은 계획이면 있다. `state`(`PLANNED`, `STARTING`, `EXPIRED`, `UNSTARTED`), `plannedAt`, `expiresAt`, `questions`, `known`, 단계마다 `subtaskId`, `name`, `summary`. 시작한 일이면 없다 |
| `conditions` | 시작한 일의 조건 줄. 계획 없이 만든 일이나 조건이 없는 일은 없다 |

- 계획으로 만든 일(`planned_at` 이 있음)은 하위 작업 수와 상관없이 저장한 즉시 카드다. 시작한 뒤에도 30초를 기다리지 않는다(스펙 DECISION13)
- 시작하지 않은 계획(접힌 것 포함) 카드의 `state` 는 새 값 `PLAN` 이다(`TaskCardState` 에 더한다). 지금 다섯 값 가운데 무엇을 써도 셈이 틀린다. `RUNNING` 이면 웹 할 일 셈(`use-conversation-todo.tsx`)이 진행 중으로 세고, `STOPPED` 면 완료한 일 목록(`FinishedTaskCards`)이 "그만둠" 으로 보인다(DECISION7)
- 서버의 카드 소비자는 `PLAN` 카드를 뺀다. 완료한 일 목록(`FinishedTaskCards.since`), 그만둔 일 읽기(`StoppedWorkReads`), 카드 그만두기 대상(`DelegatedTaskStop`, `TaskStopTarget`)이 여기 든다. 평가 실행기(`EvalCards`)는 아래 "품질 평가" 대로 다룬다
- 위 막대의 "맡긴 일 N건" 과 "확인할 일 N건" 은 `PLAN` 카드를 세지 않는다(스펙 DECISION16). 셈은 웹이 한다. `PLAN` 은 계획 보이기를 켠 뒤에만 나오고, 켜는 것은 웹이 그 값을 아는 PR2 다

계약은 [`contracts/control-plane/chat.yaml`](../../../../contracts/control-plane/chat.yaml) 에 카드의 두 칸과 `state` 의 `PLAN`, 시작 API, 보내기와 대기 저장의 `planChoices` 를 더하고 `contracts/changes/` 에 조각을 둔다.

### 품질 평가

지금 평가 실행기는 마무리하지 않은 일이 있으면 끝나지 않았다고 보고(`DeployCheckObserver.delegationSettled`) 시간이 지날 때까지 기다린다. 계획 보이기를 켜면 계획만 보인 대화가 늘 시간 초과가 되고, 지금 묶음(`multi-task-card`, `purchase-flow`, `delegated-ask`, `in-chat-login`)의 여러 단계 문항도 계획에서 멈춘다.

- 평가 차례에 새 칸 `plan` 을 더한다. 값은 `start`(질문마다 첫 칩으로 "이대로 시작" 을 누른다)와 `leave`(누르지 않는다)다. 적지 않으면 `start` 다. 지금 묶음은 파일을 고치지 않아도 계획을 시작해 지금처럼 일을 끝까지 본다
- `EvalCards` 가 승인 카드처럼 계획 카드를 화면과 같은 길(시작 API 의 서비스)로 누른다. 로그인을 먼저 볼 계획은 평가 전용 사용자에게 로그인 카드가 뜨는 지금 길과 같다
- `delegationSettled` 는 시작하지 않은 계획(`PLANNED` 이고 `start_requested_at` 이 빔)을 끝난 일로 본다. "시작 중" 은 끝나지 않은 일이다
- `plan-preview` 묶음에서 `leave` 를 쓰는 문항은 계획 카드가 떴는지와 조건 단계가 있는지를 `planCard`(`questions`, `noQuestions`, `planned`, `none`)로 판정한다. 판매처를 아직 모르는 문항은 계획을 시작해 공개 검색과 결과 답까지 이어지는지 본다

실행기 변경은 PR1, 판정 칸 `planCard` 와 묶음 파일 `plan-preview.json` 은 계획 보이기를 켜는 PR2 다.

### 비서의 지시

계획을 보일지와 그 모양은 모델이 정한다(스펙 DECISION28). 지시는 도구 설명과 대화 turn 지시문 구역에 둔다. 언제 계획을 보이는지는 지시문 구역 "맡기기 전 계획 카드"(`PlanPreviewInstructions`)가, 인자의 모양은 `agent_delegate_steps` 의 도구 설명이 갖는다.

도구 설명에만 두면 비서가 규칙을 읽지 못한다. Hermes 는 매 실행 목록에 도구 설명의 첫 문장만 넣고, 비서가 자기 도구로 할 수 있는 사이트 일은 맡기는 도구를 찾을 까닭이 없다. PR2 배포 뒤 묶음 `plan-preview` 가 5문항 가운데 1문항만 통과했고, 실패한 네 문항 모두 계획 도구를 한 번도 부르지 않고 화면 도구를 바로 썼다(2026-12-08 개정).

- 지시문 구역은 설정이 켜져 있고 사람과 대화하는 turn 에만 넣는다. 사람이 없는 실행(예약 작업, 먼저 살펴보기, 그 결과를 전하는 turn)과 맡은 하위 작업에는 넣지 않는다. 공통 지침, 사용자 프로필 구역, 기억 글 뒤이고 맡길 곳 구역 앞이다. 모든 사용자에게 같은 고정 글이라 대화 안에서 바뀌지 않는다
- 맡길 수 있는 에이전트 구역(`DelegationTargetsInstructions`)은 계획 구역보다 뒤에 온다. 지시문에 계획 구역이 들어간 turn 이면 그 구역의 바로 맡기는 기준과 맡기기 전 로그인 확인을 계획 카드를 보이지 않는 일로 좁힌 글(`PLAN_HEADER`)을 쓴다
- 구역은 내 도구로 할 수 있는 일도 계획을 먼저 보이고, 계획을 보이기 전에는 화면 도구와 `agent_delegate` 를 쓰지 않으며, 빠진 조건은 글로 되묻지 않고 `questions` 로 묻는다고 적는다. 사용자 프로필의 묻기 안내는 묻는 방식을 모델이 고르게 하고, 이 구역에 드는 일의 빠진 조건은 이 문장이 앞선다. 사이트 조작은 상태를 바꾸는 조작이고 읽기만 하는 조회 하나는 바로 한다. 작업 지식은 계획 전에 읽어도 되고, 공통 지침의 "이 답에서 먼저 한다" 와 "후보를 먼저 보인다" 보다 이 구역이 앞선다
- 내게 연결된 플러그인 도구로 쓰기 한 건을 처리할 때는 첨부와 조건을 확인하고 계획 카드와 위임 없이 비서가 직접 한다. 첨부 읽기, 사전 조회와 요약, 라벨 선택, 등록 확인은 같은 쓰기 한 건에 포함한다. 화면 조작, 돈이 드는 일, 따로 할 작업이 여럿인 일에는 이 예외를 적용하지 않는다(사용자 결정 2026-12-13)
- 그 일에 필요한 플러그인이 비서의 도구에도 맡길 에이전트의 서비스에도 없으면 계획 카드 없이 외부 서비스 연결을 안내하고 마친다고 적는다(스펙 DECISION32). 브라우저로 할 수 있는 사이트 일은 여기에 들지 않는다. 평가 01a25548(2026-12-08)에서 연결이 없는 구매 요청에 계획 카드부터 떠 "이대로 시작" 뒤에야 막혔다
- 설정이 켜져 있으면 `agent_delegate_steps` 설명의 영어 첫 문장도 계획 카드를 말하는 문장(`McpPlanTools.STEPS_LEAD`)으로 바꾼다

아래는 도구 설명과 지시문 구역이 함께 갖는 규칙이다.

- 사람과 대화하는 중에 하위 작업이 둘 이상이거나, 사이트를 조작하거나, 돈이 드는 일은 `preview: true` 로 계획을 먼저 보인다. 조회 하나로 끝나는 일은 바로 맡긴다
- 결과를 바꾸는 조건이 대화에 없으면 `questions` 로 3개까지 묻고, 상관없을 수 있는 질문에는 "상관없음" 칩을 둔다. 대화에서 읽은 조건은 `known` 에 쓴다
- 로그인이 필요할 수 있고 시작 전에 확인할 사이트가 정해진 계획은 `login_check: true` 로 둔다. 사이트를 찾거나 고르는 일부터 해야 하면 `false` 로 둔다. 계획을 보이는 turn 에서는 로그인 상태를 보지 않는다. 도구 설명의 "맡기기 전에 로그인 상태를 본다"(`LOGIN_FIRST`)는 `preview` 없이 바로 맡길 때만이다
- 사용자가 말로 시작하라고 하면 시작하지 않고 카드의 "이대로 시작" 을 눌러 달라고 답한다
- 계획을 고쳐 달라고 하면 같은 `work_id` 로 다시 부른다. 그만두라고 하면 `agent_stop` 의 `work_id` 로 접는다

`preview` 관련 인자와 `agent_plan_start`, 지시문 구역은 설정 `assistant.delegation.plan-preview`(기본 꺼짐)가 켜졌을 때만 도구 정의에 들어간다. 서버 PR 을 먼저 배포해도 웹이 계획 카드를 그리기 전에는 비서가 계획을 만들지 않는다. 웹 PR 이 기본값을 켠다(DECISION8).

### 함께 고치는 문서

| 고칠 문서 | 무엇을 | PR |
| --- | --- | --- |
| [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) | 상태 두 값, 칸 셋, 계획 JSON 의 암호화 표 | PR1 |
| [`contracts/control-plane/chat.yaml`](../../../../contracts/control-plane/chat.yaml) | 시작 API, 카드의 `plan` 과 `conditions`, `planChoices` | PR1 |
| [에이전트 스킬](../agent-skill/flow.md) "다른 에이전트에게 맡기기" | `preview` 인자, `agent_plan_start`, `agent_stop` 의 `work_id`, 계획에 더하기와 다시 하기 거절 | PR1 |
| [품질 평가 설계](../../admin/agent-quality/design.md) 의 "묶음 파일" | 차례의 `plan` 칸, 시작하지 않은 계획을 끝난 일로 보기 | PR1 |
| 이 기능의 [스펙](spec.md) REQ10 | 인수 조건을 "계획 카드 없이 지금 위임이 바로 돈다" 로 개정하고 개정 줄을 단다 | 이 설계 PR |
| [큰 작업 카드 스펙](../multi-task-card/spec.md) REQ1, REQ2, REQ10 과 DECISION26 | 개정 줄로 이 스펙을 가리킨다. 계획 확인이 필요한 일은 계획 카드로 먼저 뜨고, 로그인은 "이대로 시작" 뒤에 받는다 | PR2 |
| [휴대폰 기본 대화 스펙](../../chat/mobile-default-chat/spec.md) 의 30초 규칙 | 개정 줄. 계획으로 시작한 일은 30초를 기다리지 않는다 | PR2 |
| [맡긴 일의 계획과 진행 스펙](../delegated-work/spec.md) 의 목표 표 | 맡기기 전에 단계와 조건을 보이는 부분은 이 기능이 만들었다는 줄 | PR2 |
| [채팅 README](../../chat/chat/flow.md) 의 "맡긴 일 카드" | 계획 카드와 접힌 계획 | PR2 |
| [사용자 브라우저](../../browser/user-browser/README.md) 의 위 막대 셈 | 계획 카드는 세지 않는다 | PR2 |
| 이 기능의 `README.md` 와 흐름 그림 | 구현 뒤 위 상태 그림과 시작 흐름 그림을 기능 폴더의 `flow.md` 로 옮긴다. docs-consolidate 단계가 한다 | docs-consolidate |

## 실패와 일관성

- **두 번 누르기, 두 기기.** 시작 요청은 이미 시작했는지 보기부터 시작 요청 적기까지 사용자 잠금 하나 안에서 하므로 한 요청만 이긴다. 뒤 요청은 앞 요청이 커밋한 상태를 읽고 지금 카드를 받아 같은 화면이 된다. 로그인을 먼저 볼 계획도 뒤 요청이 turn 잠금에 닿기 전에 "시작 중" 을 읽는다. `agent_plan_start` 도 `status = 'PLANNED'` 조건부 update 라 두 번 불려도 한 번만 `WAITING` 이 된다.
- **고치기와 시작이 겹친다.** 둘 다 사용자 잠금 안에서 `start_requested_at is null` 을 본다. 시작이 먼저면 고치기가 거절된다. 고치기가 먼저면 `planned_at` 이 바뀌어 옛 화면의 시작은 `PLAN_CHANGED` 다.
- **기한과 시작이 겹친다.** 시작의 조건부 update 가 기한을 조건에 넣어 판정 뒤 기한이 지나도 시작하지 않는다. 훑기의 기한 정리도 `status = 'PLANNED'` 와 기한을 조건으로 해 그 사이 시작한 줄을 접지 않는다.
- **시작 turn 이 실패한다.** turn 이 실패로 끝나도 시작 turn 을 돌린 자리의 `finally` 가 "시작 전" 으로 되돌린다. 서버가 turn 도중 다시 떠 그 판정이 돌지 못하면 계획은 "시작 중" 으로 남고, 누른 때부터 24시간 뒤 훑기가 접는다. 다시 뜨는 일은 드물고 사람이 말로 그만두게 할 수도 있어 따로 되살리지 않는다.
- **로그인 카드가 남은 채 둔다.** "시작 중" 은 `start_requested_at` 에서 24시간 뒤 접힌 것으로 본다. 그 사이 로그인을 마치면 시작한다.
- **배포와 되돌리기.** 마이그레이션은 칸만 더한다. PR1 은 새 상태를 읽고 쓸 줄 아는 배포이고 계획 보이기는 꺼져 있어 새 줄이 생기지 않는다.
  - PR2 에서 PR1 로 되돌리면 안전하다. PR1 코드가 `PLANNED`, `UNSTARTED`, `PLAN` 을 안다. 다만 설정이 꺼지면 도구 목록에서 `agent_plan_start` 가 빠져, 로그인을 기다리던 "시작 중" 계획은 로그인을 마쳐도 시작하지 못하고 24시간 뒤 접힌다. 되돌릴 때 이런 계획이 있으면 사람에게 다시 맡겨 달라고 알린다
  - PR1 이전 이미지로 되돌리면 옛 코드는 `@Enumerated(EnumType.STRING)` 인 상태 칸에서 `PLANNED`, `UNSTARTED` 를 읽지 못해 예외를 낸다. 그 전에 남은 계획 줄을 `STOPPED` 로 바꾸고 `ended_at`, `work_finished_at`, `work_stopped_at` 을 적는다. 운영 절차는 운영 저장소가 갖는다

## 검증 전략

| ID | 경계와 환경 |
| --- | --- |
| REQ1 | 통합 테스트(실제 HTTP MCP): `preview: true` 로 셋을 맡기면 줄 셋이 `PLANNED` 이고 실행 줄이 없으며 차례 정하기와 훑기가 지나도 그대로다. 4자리 셈과 사용자 한도가 계획을 세지 않는다. 카드 응답에 `plan` 이 있다. 브라우저 테스트(넓은 화면, 360px, PR2): 답 아래에 "이렇게 할게요" 와 "시작 전" |
| REQ2, REQ11 | 단위 테스트와 통합 테스트(가짜 Hermes): 설정이 켜진 대화 turn 의 실행 지시문에 "맡기기 전 계획 카드" 구역이 있고, 설정이 꺼진 turn, 사람이 없는 실행, 맡은 하위 작업의 실행에는 없다. 통합 테스트(PR1): 평가 차례 `plan` 이 `start` 면 계획을 첫 칩으로 시작해 일이 끝까지 돌고, `leave` 면 계획만 남아도 시간 초과 없이 판정한다. 품질 묶음 `plan-preview` 를 배포 뒤 평가 전용 사용자로 돌린다 |
| REQ3 | 통합 테스트: 시작 뒤 카드의 `subtasks` 이름과 순서가 계획의 단계와 같고 조건 단계는 줄이 아니다. 브라우저 테스트: 1, 2, 3 단계와 시작 뒤 두 줄 |
| REQ4 | 통합 테스트: 질문 4개, 칩 7개, 길이 초과는 저장하지 않고 거절한다. 브라우저 테스트: 칩과 직접 입력 |
| REQ5, REQ6 | 통합 테스트: 질문이 없으면 `choices` 없이 시작한다. 빈 질문이 있으면 400. 웹 단위 테스트: 단추 활성 판정, 선택 바꾸기 |
| REQ7 | 통합 테스트(가짜 Hermes): 시작한 하위 작업의 입력에 조건 구역이 있고 카드의 `conditions` 가 "1박 30만 원까지, 한 방 4인" 이다. `known` 만 있는 계획도 같은 줄이 있다. 계획 카드와 큰 작업 카드의 `workId` 가 같다 |
| REQ8 | 통합 테스트: 같은 `work_id` 로 고치면 일 번호가 같고 줄이 바뀌며 `planned_at` 이 새로 적힌다. `planChoices` 가 Hermes 입력에 들고 `chat_message` 에 남지 않는다. 브라우저 테스트: "고칠게요" 가 입력창을 채우고 인용 상자가 붙으며 대화에 계획 카드가 하나다 |
| REQ9 | 통합 테스트(시계 고정): 23시간째 고치면 그때부터 24시간, 기한 뒤 시작과 고치기는 `PLAN_CLOSED`, 훑기 뒤 줄이 `UNSTARTED` 이고 열린 일 목록에서 빠진다. 웹 단위 테스트: 기한 판정. 브라우저 테스트: 저장 시각을 25시간 전으로 바꾼 응답에서 "시작하지 않았어요" |
| REQ10 | 통합 테스트: 예약 작업 turn 과 먼저 살펴보기가 `preview` 로 부른 `agent_delegate_steps` 는 지금 `WorkDelegations.create` 처럼 거절되고 계획 줄이 생기지 않는다 |
| REQ12 | 통합 테스트: 같은 계획에 시작 요청 둘을 동시에 보내면 `WAITING` 전이가 한 번이고 실행이 한 벌이다. 접힌 계획과 `plannedAt` 이 다른 요청은 시작하지 않는다. `agent_plan_start` 를 두 번 불러도 한 번이다. 로그인을 먼저 볼 계획에 시작 요청 둘을 동시에 보내면(앞 요청이 turn 잠금을 잡고 시작 요청을 적기 전에 뒤 요청이 들어오는 순서를 래치로 만든다) 둘 다 200 이고 시작 turn 은 하나다. 두 번째 요청이 첫 요청의 시작 turn 이 도는 동안 와도 바쁨이 아니라 "시작 중" 카드다 |
| REQ13 | 통합 테스트: 단추를 누르지 않은 계획의 `agent_plan_start` 는 거절되고 줄은 `PLANNED` 다. 계획에 `preview` 없는 `work_id` 더하기와 `replaces` 는 거절되고 줄이 `WAITING` 이 되지 않는다. 계획에 줄 그만두기 API 를 부르면 계획 전체가 접힌다. 완료한 일 목록과 할 일 셈에 계획 카드가 없다. 품질 묶음이 비서의 안내를 본다 |
| REQ14 | 통합 테스트(가짜 Hermes): `login_check` 계획을 시작하면 줄은 `PLANNED` 이고 카드는 `STARTING` 이며, 사용자 메시지 없이 이어 가는 turn 이 열리고 그 답이 계획 답의 이어짐이다. 가짜 Hermes 가 `agent_plan_start` 를 부르면 `WAITING` 이 된다. 그 turn 이 아무것도 하지 않고 끝나면 "시작 전" 으로 돌아온다. 로그인 카드가 열린 동안 사용자가 다른 질문을 보내 그 turn 이 닫혀도 "시작 중" 그대로다. 대화가 바쁘면 `CONVERSATION_BUSY` 이고 계획 줄이 바뀌지 않는다. 브라우저 테스트: "시작 중" 과 단추가 사라진 모양 |
| REQ15 | 브라우저 테스트: 칩을 고른 뒤 새로 고치면 고르지 않은 상태다 |
| REQ16 | 통합 테스트: 이전 버전 답과 보관함 대화의 계획은 시작과 고치기가 `PLAN_CLOSED` 다. 웹 단위 테스트: 읽기 전용 자리는 기한을 보지 않는다 |
| REQ17 | 통합 테스트(스펙 DECISION14): 결제가 드는 단계의 계획을 시작하면 하위 작업이 지금처럼 승인 카드(`PENDING` 승인 줄)를 만들고, 승인 전에는 실행하지 않는다. 시작 API 는 승인 줄과 넘기기를 만들거나 바꾸지 않는다. 통합 테스트: `agent_code` 를 비운 단계 하나의 계획을 시작하면 하위 작업의 에이전트가 계획을 만든 turn 의 에이전트다. 품질 묶음이 사이트 조작 요청에서 계획을 먼저 보이는지 본다 |

같은 profile 의 비서 자신에게 맡긴 하위 작업이 실제 Hermes 에서 사이트 조작을 끝내는지와, 그동안 보낸 새 질문의 답이 얼마나 늦어지는지는 묶음 문항으로 볼 수 없어, PR2 배포 뒤 사람 계정으로 장바구니 담기를 한 번 왕복해 본다(AGENTS.md "배포 뒤 기능 묶음을 돌려 보고, 묶음으로 못 보는 것만 왕복시켜 본다").

## PR 나눔

층으로 나눈다. 서버 PR 이 먼저이고 화면 PR 이 그다음이다.

| PR | 범위 | 선행 | 검증 | 운영 코드 어림 |
| --- | --- | --- | --- | --- |
| PR1 서버 | 마이그레이션(칸 셋), 상태 두 값과 카드 `PLAN`, 계획 만들기와 고치기, 계획을 지키는 검사, 열린 계획 판정, 기한 정리, 시작 API, 로그인을 먼저 볼 계획의 시작 turn 과 "시작 전" 되돌리기, `agent_plan_start`, `agent_stop` 의 `work_id`, 그만두기의 `UNSTARTED`, 하위 작업 입력의 조건 구역, `planChoices` 입력 구역, 카드 응답의 `plan` 과 `conditions`, 카드 소비자에서 계획 빼기, 평가 실행기의 `plan` 칸, 계약과 `data-schema.md`. 계획 보이기 설정은 꺼 둔다 | 이 설계 | REQ1, REQ3 부터 REQ10, REQ12 부터 REQ14, REQ16, REQ17 의 통합 테스트 | 1,500줄 |
| PR2 화면과 켜기 | 계획 카드, 칩과 직접 입력, "이대로 시작" 과 "고칠게요", 답이 흐르는 동안 단추 막기, 시작 중과 접힌 모양, 기한 타이머, 읽기 전용 자리, 위 막대 셈, 계획 보이기 설정 켜기(설정 한 줄), 품질 묶음 `plan-preview.json`, 함께 고치는 문서 | PR1 | 브라우저 테스트와 웹 단위 테스트, 배포 뒤 품질 묶음 | 700줄 |

PR1 은 경고 기준 근처로 어림한다. plan 이 넘는다고 보면 시작하기(시작 API, 로그인을 먼저 볼 계획, `agent_plan_start`, 되돌리기)와 평가 실행기를 PR1-2 로 뗀다. 계획 보이기가 꺼져 있어 어느 단계에서 배포해도 지금 동작이 깨지지 않는다. PR2 의 설정 켜기와 묶음 파일은 backend 쪽 파일이지만 운영 코드가 아닌 한 줄과 묶음 JSON 이라 "작은 연결" 로 웹 PR 에 둔다. 켜는 것과 그리는 것이 한 배포에 들어가야 그리지 못하는 계획이 생기지 않는다.

## 결정

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 계획을 하위 작업 줄의 상태와 칸으로 둔다 | architecture | 필요 없음. 큰 작업 카드의 일 저장을 넓히는 것이고 새 경계나 테이블을 만들지 않는다 | `data-schema.md` 의 `delegated_subtask` |
| 시작은 사람의 단추로만 한다 | architecture | 필요 없음. 스펙 DECISION20 이 정했고 도구 검사가 지킨다 | 이 설계의 "시작하기" |

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 시작 전 상태를 두는 곳 | 새 테이블 없이 `delegated_subtask` 에 상태 `PLANNED`, `UNSTARTED` 와 칸 셋(`work_plan_text`, `planned_at`, `start_requested_at`)을 더한다 | 작성자 | 테이블을 늘리지 않는 사용자 결정(2026-11-01)을 따른다. 계획은 일과 1:1 이고 수명이 같다. 단계가 그대로 하위 작업이 되므로(스펙 DECISION5) 같은 줄을 상태만 바꿔 쓰면 시작할 때 옮겨 적는 일이 없다. 질문과 한 줄 설명은 시작 뒤 거의 읽지 않아 칸을 나누지 않고 JSON 하나에 둔다 |
| DECISION2 | 계획만 보이기의 꼴 | 새 도구가 아니라 `agent_delegate_steps` 의 `preview` 인자. 시작은 새 도구 `agent_plan_start` | 작성자 | 계획의 단계와 맡길 때의 단계가 같은 모양이라 검사(키, `after`, 순환, 8개)를 그대로 쓴다. 시작은 계획을 만드는 인자와 섞으면 모델이 틀린 조합을 보내기 쉽고, 단추를 누른 계획만 받는 검사를 따로 두기 쉽다 |
| DECISION3 | 24시간 접기를 하는 쪽 | 판정은 계산으로 하고(서버 조건과 웹 타이머), 1분 훑기가 지난 줄을 `UNSTARTED` 로 정리한다 | 작성자 | 지난 선택 카드가 같은 계산(저장 시각 더하기 24시간, 서버 시각 타이머)을 쓴다. 훑기의 정리 없이 두면 버려진 계획이 열린 일로 남아 훑기가 매분 그 줄을 다시 읽는다(독립 검토). 읽기 전용 자리는 상태를 보지 않아 정리가 모양을 바꾸지 않는다 |
| DECISION4 | 로그인을 먼저 볼지 정하는 방법 | 계획을 만들 때 비서가 `login_check` 로 정한다. 참이면 시작 API 가 이어 가는 turn 을 열고 비서가 로그인을 본 뒤 `agent_plan_start` 를 부른다. 거짓이면 시작 API 가 바로 시작한다 | 작성자 | 로그인이 필요한지는 사이트를 아는 모델이 정한다(스펙 DECISION28, 사이트별 분기 금지). 모든 시작에 turn 을 열면 로그인이 필요 없는 일도 모델 호출 한 번만큼 늦고 쓸모없는 답이 생긴다. 계획 turn 에서 로그인을 보면 시작하지 않을 일에 로그인 카드가 뜬다(스펙 DECISION22) |
| DECISION5 | 시작 turn 을 열 수 없을 때 | turn 을 열 수 있는지 먼저 보고, 못 열면 미루지 않고 계획을 그대로 둔 채 `CONVERSATION_BUSY` 나 `SERVICE_UPDATING` 을 준다. 웹은 계획이 붙은 답이 흐르는 동안 단추를 막는다 | 작성자 | 사람이 방금 누른 단추라 바로 알려 다시 누르게 할 수 있다. 미룬 이어 가기는 메모리에만 있어 서버가 다시 뜨면 잃고, 그동안 카드가 "시작 중" 으로 멈춘다. 먼저 보면 시작 요청을 적었다가 되돌리는 틈이 없다(독립 검토) |
| DECISION6 | "시작 중" 으로 남은 계획(스펙 DECISION29 로 옮김) | 시작 turn 이나 로그인 뒤 이어 가기 turn 이 시작도 열린 넘기기도 없이 끝나면, 그 turn 을 돌린 `connector` 가 "시작 전" 으로 되돌린다. 로그인 카드가 남은 채면 누른 때부터 24시간 뒤 접는다 | 작성자 | 스펙은 "시작 중" 의 끝을 정하지 않았다. 단추가 없는 카드가 영원히 남지 않게 같은 24시간 규칙(스펙 DECISION3)을 다시 쓴다. 판정에 그 turn 이 만든 넘기기가 필요해 넘기기를 아는 `connector` 가 turn 을 연 자리에서 한다. `TurnClosed` 사건은 어느 turn 인지 담지 않아, 그 사건으로 판정하면 사용자의 다른 질문이 닫힐 때 로그인 중인 계획을 잘못 되돌린다(독립 검토) |
| DECISION7 | 카드 응답에서 계획을 나타내는 방법 | 일 카드에 `plan` 칸과 `state` 의 새 값 `PLAN` 을 더한다. 시작한 일은 `plan` 이 없고 `conditions` 가 있다. 서버의 카드 소비자(완료한 일 목록, 그만둔 일 읽기, 카드 그만두기)는 `PLAN` 을 뺀다 | 작성자 | 계획 카드와 큰 작업 카드가 같은 일 번호라 같은 자리에서 바뀐다(스펙 DECISION5). 지금 다섯 값 가운데 무엇을 써도 할 일 셈이나 완료한 일 목록이 계획을 잘못 센다(독립 검토). 새 값은 계획 보이기를 켠 뒤에만 나오고, 켜는 PR2 가 웹에 그 값을 함께 가르친다 |
| DECISION8 | 계획 보이기를 켜는 때 | 설정 `assistant.delegation.plan-preview` 를 PR1 은 꺼 두고 PR2 가 켠다 | 작성자 | 웹이 계획 카드를 그리기 전에 비서가 계획을 만들면 사람이 시작할 단추가 없다. 큰 작업 카드도 마지막 단계가 일 만들기를 켰다 |
| DECISION9 | "고칠게요" 로 보내는 고르던 값 | 보내기와 대기 저장 요청의 `planChoices` 로 Hermes 입력에만 넣고 메시지에 저장하지 않는다. 도는 turn 이 있으면 대기 줄 JSON 에 보낼 때까지만 남는다 | 작성자 | 스펙 DECISION25 가 고르던 값을 저장하지 않기로 했다. 대기 줄에 잠시 남는 것은 보낼 글 자체가 그곳에 남는 지금 방식과 같고, 보내며 지운다. 화면에만 둔다는 스펙의 뜻(새로 고치거나 다른 기기에서 열면 고르지 않은 상태)은 지켜진다. 사람이 쓴 값이라 일 번호를 확인하지 않아도 되어 `chat` 이 `orchestration` 을 읽지 않는다. 다시 만들기를 하면 이 값은 다시 가지 않는다. 같은 계획 카드가 남아 다시 고를 수 있어 받아들인다 |
| DECISION10 | 비서가 직접 하던 일의 맡은 에이전트 | 단계의 `agent_code` 를 비우면 계획을 만든 turn 의 에이전트다. 같은 profile 이라 그동안의 비서 turn 과 도구 호출이 차례로 나가는 위험을 받아들인다 | 작성자 | 맡을 수 있는 에이전트 구역은 지금 turn 의 에이전트를 빼 모델이 자기 code 를 모른다. 지시문에 자기 code 를 넣는 안은 모든 turn 의 지시를 늘린다. 같은 에이전트가 새 session 에서 같은 도구로 일한다. 같은 profile 의 지연은 지금 같은 profile 에 맡길 때의 제약과 같고 대상이 짧은 일이라 받아들이며, 배포 뒤 왕복에서 본다 |
| DECISION11 | 계획 고치기에서 줄을 바꾸는 방법 | `seq` 로 맞춰 고치고, 더하고, 지운다. 첫 줄은 지우지 않는다 | 작성자 | 일 번호가 첫 줄 번호라 첫 줄을 지우면 카드 자리와 API 경로가 바뀐다. `PLANNED` 줄은 실행과 넘기기가 없어 지워도 남는 기록이 없다. 옛 줄을 `UNSTARTED` 로 남기는 안은 8개 셈과 카드 줄 목록에서 따로 빼야 해 고르지 않았다 |
| DECISION12 | 계획 보이기의 평가 | 평가 차례에 `plan` 칸(`start` 기본, `leave`)을 더하고 시작하지 않은 계획을 끝난 일로 본다 | 작성자 | 기본을 `start` 로 두면 지금 묶음 파일을 고치지 않아도 여러 단계 문항이 지금처럼 끝까지 돈다. 계획만 보는 문항은 `leave` 로 시간 초과 없이 판정한다(독립 검토) |
| [스펙 DECISION31](spec.md#결정) | 계획에서 넘길 사용자 원문 | 최초 계획을 만든 메시지를 쓴다. 고친 글의 원문이 필요하면 `work_id` 없이 새 계획을 만든다 | 사용자 2026-12-07 | 일정이나 단계만 바꿔도 처음 제공한 글이 원문으로 남는다 |
