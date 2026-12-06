# 먼저 살펴보기 기능

상태: 구현됨

사용자가 묻지 않아도 에이전트가 기억 위에서 목표와 최근 일을 살피고, 챙길 것이 있으면 제안 카드로 보이는 기능이다.

설계와 옮기는 순서는 [ADR-20261101 / proactive-suggestion](../../../adr/ADR-20261101-proactive-suggestion.md) 이 갖는다.
가치 평가와 행동 정책, 자동 실행 동의, 매일 루프는 코드와 화면에서 지웠다. 그 테이블은 지웠다.

covers: `backend/core/src/main/java/com/bifos/assistant/proactive/`, `backend/core/src/main/java/com/bifos/assistant/task/`, `web/packages/shared/src/components/agent/agent-proactive-*`, `web/src/app/admin/agents/[code]/`, `web/packages/shared/src/lib/proactive-check.ts`

## 요구

사용자가 모든 기록을 직접 훑은 뒤 묻는 대신, 비서가 지금 봐야 할 것만 골라 보인다.
목적은 정보를 줄이는 것이 아니라 주의를 지키는 것이다. 그래서 먼저 알리기의 기본값은 알리지 않음이다.

아침 브리핑만 예외다. 새 사용자와 기존 사용자 모두 기본으로 켜고 매일 오전 7시에 기본 대화에 남긴다([기본 대화 하나 스펙](../../chat/single-chat-ui/spec.md) DECISION13, DECISION40, [ADR-20261130 / morning-briefing](../../../adr/ADR-20261130-morning-briefing.md), 사용자 2026-11-29, 2026-11-30). 아래 「아침 브리핑」 이 규칙을 갖는다.

- 사용자는 에이전트 상세의 단추로 살펴보기를 시작하거나, 매일 깨우기를 켜서 정한 시각에 돌린다. 매일 깨우기는 기본 꺼짐이다.
- 살펴보기는 살펴보기마다 새로 만드는 점검 자리에서 돌고, 결과는 기본 대화의 결과 메시지 하나로 남는다. 점검 자리는 사용자에게 보이지 않는다. 아침 브리핑은 기본 대화에서 돈다. 같은 에이전트를 쓰는 다른 사용자의 살펴보기는 따로다.
- 관리자가 쓰기 도구를 허용하지 않은 에이전트의 살펴보기는 읽기만 하고, 그 경계는 Control Plane 이 강제한다.
- 살펴보기가 끝나도 문제 후보를 가치 평가로 넘기지 않는다. 결과 블록의 제안은 기본 대화의 그 결과 아래(보이지 않으면 대화 맨 아래)에 제안 카드로 보인다.
- 사용자에게 스킬을 부르라고 안내하지 않는다. 살펴보기는 분야 지침 스킬 없이 Control Plane 지시만으로 돈다(2026-11-05 사용자 결정).

### 새 설계

먼저 살펴보기는 네 걸음만 남긴다. Control Plane 은 권한, 쓰기 차단, 승인 카드, 실행 상한과 예산, 기록만 갖고, 무엇이 중요한지와 언제 알릴지는 모델이 정한다.

1. 매일 깨우기가 기억에서 목표와 최근 일을 꺼낸다. 아래 「기억에서 꺼내는 것」 이다
2. 그 목표와 관련된 변화를 읽기만 하며 살펴본다. 쓰기 도구는 아래 「읽기 경계」 가 막고, 실제 쓰기는 승인 카드만 거친다
3. 챙길 것이 있으면 기본 대화의 그 결과 아래(보이지 않으면 대화 맨 아래)에 제안 카드로 보인다. 제안은 할 일(`follow_up`)의 `PROPOSED` 줄이고 새 테이블을 만들지 않는다
4. 사용자의 반응은 반응 기록에 남고 기억 정비 루프의 신호가 된다. 기억을 직접 고치지 않는다

| 걸음 | 지금 |
| --- | --- |
| 기억에서 꺼내기 | 구현했다. 모든 살펴보기의 입력에 싣는다 |
| 읽기만 하며 살펴보기 | 지금의 읽기 경계를 쓴다. 쓰기 허용을 켠 에이전트도 쓰기는 승인 카드로만 간다 |
| 제안 저장 | 구현했다. 결과 블록의 `suggestions` 를 `follow_up` 의 `PROPOSED` 줄로 저장한다. 깨우기 지시(`ProactiveCheckInstructions.COMMON_RULES`)가 이 배열을 알린다. 아래 「제안 저장」 이다 |
| 제안 카드 | 구현했다. 「내 차례」 의 「먼저 다룰 문제」 자리를 제안 카드가 대신한다. `SuggestionCandidates` 가 만료되지 않은 `PROPOSED` 줄을 낸다([attention.md](../attention/README.md) 의 「후보와 trigger」) |
| 반응을 신호로 | 아직 만들지 않았다. 지금은 판단 피드백 사건이다. 지금 화면의 노출, 열기, 숨김, 미루기, 복원은 이 반응 기록에 남는다([attention.md](../attention/README.md) 의 「저장」). 반응을 기억 정비의 신호로 읽는 일은 아직 없다 |

바뀌지 않아야 하는 경계는 판단 로직이 아니라 계약 테스트가 지킨다.

| 계약 | 테스트 |
| --- | --- |
| 에이전트가 받지 않는 기억, 남의 기억, 대체된 기억은 연결이 있어도 깨우기 입력에 실리지 않는다 | `WakeMemoryContractTest` |
| 깨우기 트리에서 플러그인 쓰기 도구는 쓰기 허용과 관계없이 실행되지 않고, Control Plane 의 기억 쓰기 도구는 받지 않는다 | `WakeWriteBoundaryContractTest` |
| 예산에 닿거나 Hermes 가 실패한 깨우기도 끝난 까닭과 실행 줄을 남긴다 | `WakeRunContractTest` |
| 챙길 것이 없는 깨우기도 성공한 실행으로 남고 대화와 알림에는 아무것도 남지 않는다 | `WakeRunContractTest` |
| 서버가 다시 떠도 같은 예정 시각의 깨우기는 한 번만 돈다 | `WakeRunContractTest` |

### 기억에서 꺼내는 것

`WakeMemoryRead` 가 입력의 「기억에서 꺼낸 최근 일」 절을 만든다. 변화 신호 뒤, 최근 제안 앞에 둔다.

- 후보는 그 에이전트가 받는 항목뿐이다. `MemoryService.alwaysInjectedFor` 와 `indexedFor` 가 낸 목록이라 요청자의 읽기 권한, collection, 승인, 대체되지 않음을 이미 지났다
- 바뀐 항목은 받아들인 시각과 고친 시각 가운데 늦은 쪽이 마지막으로 성공한 살펴보기의 시작 시각 뒤인 항목이다. 앞 살펴보기가 도는 동안 바뀐 항목도 다음에 실린다. 실패하거나 멈춘 살펴보기는 경계를 옮기지 않는다. 성공한 살펴보기가 없으면 7일 앞부터 본다. 늦게 바뀐 것부터 싣는다
- 번호와 제목만 싣고 본문은 싣지 않는다. 색인 항목은 모델이 번호로 `memory_read` 를 불러 읽는다. 항상 싣는 항목은 본문이 이미 Memory 문맥에 있어 줄 끝에 「본문은 문맥에 있음」 을 붙인다. 제목은 `<external-data>` 로 감싼다
- 무엇이 목표인지는 Control Plane 이 정하지 않는다. 모델이 바뀐 항목의 제목을 보고 정한다

건수 상한은 `WakeMemoryRead` 의 상수가 갖는다.

아직 정하지 않은 다음 후보는 오늘과 다음 카드(일정 플러그인이 생긴 뒤), 비용 이상 알림(관리자 영역 안에서), 문맥 묶음에서 고른 중요 맥락 카드, 할 일에서 Hermes 위임으로 이어지는 실행(승인 정책을 먼저 정한다), 그룹이 함께 보는 맥락과 할 일이다.

### 제안 저장

살펴보기가 답을 저장한 뒤 결과 블록의 `suggestions`(최대 5개, `id`, `title`, `detail`)를 `FollowUpService.proposeSuggestion` 으로 넘긴다. 항목마다 따로 저장해 한 항목의 실패가 나머지를 막지 않는다.
칸과 상한은 「결과 계약」 과 같이 `ProactiveCheckInstructions.COMMON_RULES` 와 `CheckResultParser` 가 갖는다. 지시는 제안을 받아들여도 쓰기 승인이 아니고 외부 쓰기는 승인 카드로만 간다고 함께 알린다.

- 사용자는 넘긴 실행의 실행 줄에서 정한다. 요청 본문이 사용자를 정하지 못한다. 살펴보기 실행(점검 종류 대화의 실행)의 제안은 그 사용자의 기본 대화에 둔다. 점검 자리에 두면 자리를 지울 때 제안이 함께 지워져서다. 기본 대화를 만들 수 없으면 모든 항목이 `INVALID` 다(`ProposalHomes`)
- 제목은 1자부터 200자까지, `detail`(모델의 자유 JSON)은 4000자까지다. 서버는 이 크기와 소유만 검사하고 `detail` 의 구조나 근거의 가치를 보지 않는다. 어긋난 항목은 건너뛰고 나머지를 저장한다
- `detail` 은 사용자 데이터 key 로 암호화해 `detail_json` 에 둔다. 중요도, 위험, 확신 같은 분류 칸은 없다
- 같은 실행의 같은 항목은 `dedupe_key` 가 하나로 합친다. 같은 제목의 열린 할 일이 있거나 30일 안에 거절한 제목이면 새 줄을 만들지 않는다. 살펴보기 제안의 거절과 상한은 대화가 아니라 같은 사용자와 에이전트의 살펴보기 실행이 낸 줄로 센다. `follow_up_propose` 로 낸 살펴보기 제안도 같다. 한 실행은 5개까지 낸다
- 제안은 대화에 남기는 답과 상관없이 저장한다. 블록이 `NOTHING_NEW` 여서 답이 「새 소식 없음」 이거나 비어 있어도 `suggestions` 가 있으면 저장하고, 사용자는 할 일 목록과 「내 차례」 에서 본다
- 받아들이지 않은 제안은 7일 뒤(`expires_at`) 할 일 목록과 「내 차례」 에서 빠지고 더는 받아들이거나 거절하지 못한다(409). 같은 제목의 새 제안이 들어오면 만료된 줄은 열린 줄에서 빠져(`open_marker` 를 비운다. 상태는 `PROPOSED` 그대로) 새 줄이 막히지 않는다. 받아들이면 같은 줄이 `OPEN` 이 되고 만료 시각을 비운다
- 대화를 지우면 정리 작업이 그 대화의 제안 줄과 본문을 지운다. 받아들여 할 일이 된 줄은 남기고 제안 본문만 비운다

### 옛 발견과 문제 후보 옮기기

옮기는 순서 4 는 끝났다. 기동 때 한 번 돌던 이관(`LegacySuggestionBackfill`)이 사용자에게 보였던 「새로 알릴 것」 발견과 받아들인 문제 후보를 제안 줄로 옮겼고, 마지막 실행의 로그가 실패 0건임을 확인한 뒤 이관 코드와 옛 표(`proactive_check_finding`, `proactive_check_problem`)를 지웠다([설계](design.md)).

- 옮긴 줄의 사용자, 대화, 실행은 옛 줄과 같다. 옛 분류 원문은 본문의 `legacy` 자유 필드에만 두고 암호화했다. 이 값으로 지금의 실행을 판정하지 않는다
- 옮긴 줄의 `dedupe_key` 는 `legacy:<옛 테이블>:<옛 번호>` 다. 대화를 지우면 다른 제안 줄과 같이 본문과 함께 지운다
- 보인 적 없는 「참고」 발견과 버린 후보, 지운 대화의 옛 줄, 같은 제목의 열린 할 일이 이미 있던 발견은 옮기지 않았다. 지운 표와 함께 사라졌다
- 반응은 옮긴 줄이 있는 발견만 그 줄로 옮겼다. 옮기지 못한 발견의 사건 줄(`check_finding:<번호>`)과 `CHECK_FINDING` 이름은 그대로 둔다. 문제 후보의 반응은 옮기지 않았다(판정 `autonomy_decision` 에 묶여 있었다)
- 옛 발견에 반응하던 경로와 발견 목록은 지웠다(404)

### 먼저 살펴보기 절

에이전트 상세의 절이다. `components/agent/agent-proactive-check-section.tsx` 가 그리고 `GET /api/v1/agents/{code}/proactive-check` 가 상태를 준다.
상태를 읽지 못하면 절 안에 실패 문구만 그린다. 그래도 끝의 「매일 깨우기」 소절(`agent-proactive-schedule-section.tsx`)과 「새 항목 살펴보기」 소절(`agent-event-watch-section.tsx`)은 실패 문구 아래에 그린다.
「새 항목 살펴보기」 소절은 이 에이전트에 붙인 내 연결 가운데 사건 감지를 선언한 것마다 켜기 스위치와 막는 까닭, 마지막 확인, 「오늘 상한 도달」, 다시 연결 필요를 보인다. 지원하는 연결이 없으면 안내 한 줄만 보인다. 아래 「사건 감지」 를 본다.
시작할 수 없으면 단추를 끄고 까닭마다 할 일을 보인다. toolset 이 걸렸으면 끌 toolset 의 이름을 보인다.
시작이 `USER_BUSY`, `CONVERSATION_BUSY` 로 거절되면 끝난 뒤 다시 누르라고 안내하고, `PROACTIVE_CHECK_UNAVAILABLE` 이면 상태를 다시 읽어 까닭을 그린다.
결과를 읽지 못한 마지막 살펴보기는 `lastCheck.invalidReason` 이 `EMPTY_ANSWER` 면 답을 받지 못했다고, 그 밖이거나 비었으면 형식이 맞지 않았다고 보인다.
관리자 영역 상세(`/admin/agents/{code}`)는 상태 조회가 성공했을 때만 이 절을 그린다. 관리자가 대화를 시작할 수 없는 남의 비공개 에이전트는 404 라 그리지 않는다.

### 에이전트 상세의 읽기와 주소 확인

이 절의 두 결정은 먼저 살펴보기가 아니라 에이전트 상세 전체의 것이다.

**`ADMIN` 이라도 다른 사람의 비공개 에이전트는 성격을 읽지 못한다.**
그 에이전트는 관리자 영역의 상세로만 열고 성격 자리에는 주인만 볼 수 있다는 안내를 둔다. 일반 화면의 `/agents/{code}` 로 열면 찾을 수 없다는 안내를 본다.
backend 의 읽기 기준(`AgentService.requireReadable`)은 바꾸지 않는다.

**에이전트 등록과 Hermes 주소 수정은 저장하기 전에 그 주소가 닿는지 본다.**
`AgentEndpointProbe` 가 그 profile key 로 `/v1/capabilities` 를 부르고, key 가 없으면 `HERMES_PROFILE_KEY_MISSING`, 200 이 아니면 `VALIDATION_FAILED` 로 저장하지 않는다.
틀린 주소로 저장하면 그 에이전트의 모든 대화가 실패하고, 화면에는 Hermes 에 닿지 못했다는 것만 보이기 때문이다.

## 흐름

단추로 시작한 살펴보기의 정상 흐름이다. 시작 요청은 곧바로 끝나고, 화면은 에이전트 상세에 머물러 상태를 다시 읽는다. 결과는 기본 대화의 결과 메시지로 온다.

```mermaid
sequenceDiagram
    participant W as 화면
    participant C as Control Plane
    participant H as Hermes
    participant D as 붙은 플러그인 서버
    W->>C: POST proactive-check/runs
    C->>C: 시작 전 점검, 겹친 시작 판정, 새 점검 자리, turn 자리와 대화 잠금
    C->>C: proactive_check 줄 저장, 쓰기 허용 값 옮겨 적기
    C-->>W: 202 started
    W->>C: 살펴보기가 도는 동안 상태를 5초마다 다시 읽는다
    C->>H: POST /v1/runs, 맥락을 실은 입력과 Control Plane 지시
    H->>D: 플러그인 도구 직접 호출, 호출마다 Control Plane 이 판정
    H-->>C: 답 끝의 fos-check-result 블록
    C->>C: 블록 검사, 점검 자리에 답이나 알림 줄 저장
    C->>C: 제안을 기본 대화에 저장, 보고와 결과를 살펴보기 줄에 적기, 끝 정리, 잠금 풀기, 기본 대화에 결과 메시지
    C->>C: 정리기가 다 쓴 점검 자리를 지운 것으로 적기
```

갈리는 지점은 아래 「진입점」, 「대화에 남는 것」, 「끝날 때」 가 갖는다.

## 먼저 살펴보기

결정은 [ADR-080](../../../adr/ADR-080-먼저-살펴보기는-점검-대화의-turn-하나로-돌고-읽기-경계를-control-plane-이-강제한다.md) 과 [ADR-081](../../../../backend/docs/adr/ADR-081-살펴보기-결과는-답-끝의-구조화-블록으로-받고-control-plane-이-검사해-그린다.md) 에, 저장 모델은 [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 에 있다.
한 번의 실행이 `proactive_check` 이고, 그 실행이 도는 점검 자리는 `conversation.purpose = CHECK_RUN` 이다. 옛 점검 대화(`CHECK`)는 새로 만들지 않는다([ADR-20261203 / check-run-spot](../../../adr/ADR-20261203-check-run-spot.md)).
분야 지침 스킬은 쓰지 않는다. 무엇을 살펴볼지는 모델이 입력의 맥락과 Control Plane 지시로 고른다. 옛 `proactive-check` 스킬은 2026-11-05 에 요구하지 않기로 했다([ADR-080](../../../adr/ADR-080-먼저-살펴보기는-점검-대화의-turn-하나로-돌고-읽기-경계를-control-plane-이-강제한다.md) 의 분야 지침 개정).
발견과 문제 후보는 따로 저장하지 않는다. 다음 살펴보기가 쓸 것은 보고(`report_json`)에 담는다. 살펴보기 트리는 루트가 살펴보기 turn 인 실행 트리다.

### 진입점

경로는 `ProactiveCheckController`, `ProactiveScheduleController`, `ProactiveCheckReportController` 가 갖는다.
상태 조회와 수동 시작, 일정 켜기는 요청자가 그 에이전트로 대화를 시작할 수 있어야 한다(`AgentService.requireStartable`). 일정 조회와 끄기는 읽기 권한만 본다. 다른 사용자의 보고를 열면 404 다.
시작 계기는 단추의 `MANUAL`, 매일 깨우기의 `SCHEDULED`(`ProactiveCheckService.startScheduled`), 사건 감지의 `EVENT`(`ProactiveCheckService.startEvent`), 아침 브리핑의 `BRIEFING`(`ProactiveCheckService.startBriefing`), 개인 지식 처음 채우기의 `KNOWLEDGE_SEED`(`ProactiveCheckService.startKnowledgeSeed`, [개인 지식 그래프](../personal-knowledge/README.md))다. 옛 자동 실행의 `AUTONOMY` 계기와 그 줄은 지웠다. 상태 조회와 일정 응답의 "마지막 살펴보기" 는 `KNOWLEDGE_SEED` 를 뺀 마지막 줄이다.
점검 저장과 `task_run.proactive_check_id` 연결은 Hermes 호출 전 같은 짧은 트랜잭션에서 끝낸다.

| 경우 | 응답 |
| --- | --- |
| 막는 까닭이 있거나 `assistant.proactive-check.enabled` 가 거짓이다(까닭 `DISABLED`) | 409 `PROACTIVE_CHECK_UNAVAILABLE`. 까닭 목록은 싣지 않으므로 화면이 상태를 다시 읽는다 |
| 에이전트가 꺼졌다 | `AGENT_DISABLED` |
| 같은 사용자와 에이전트의 살펴보기(아침 브리핑 제외)가 돈다 | 409 `CONVERSATION_BUSY`. 자리를 만들지 않는다 |
| 사용자의 turn 자리가 없다 | 409 `USER_BUSY`. 자리를 만들지 않는다 |
| 받았다 | 202 와 `{ "started": true }`. 점검 자리의 식별자는 주지 않는다 |

#### 매일 깨우기

기본 꺼짐, 일정 저장, 사용자 대화 자리 예비, 놓친 발화, 열지 않은 보고의 건너뛰기, 조용한 시간은 [ADR-085](../../../adr/ADR-085-매일-깨우기는-기존-예약-작업-기능을-다시-쓰고-다섯-항목으로-된-보고를-지금-화면에-보인다.md)가 갖는다.

**저장된 일정 조회와 끄기는 Hermes 가용성과 분리한다.**
준비 상태를 확인하지 못하면 조회는 저장된 값을 그대로 주되 `schedulingAvailable = false`, `blockers = [READINESS_UNKNOWN]` 로 실행 가능으로 취급하지 않는다.
끄기는 Hermes 를 부르지 않고 `PAUSED` 를 커밋하며, 응답도 같은 확인 불가 상태를 준다. 화면은 켜기를 막되 켜진 일정은 끌 수 있고, 다시 켜려면 화면을 새로 열어 준비 상태를 확인한다.
꺼진 일정은 Hermes 가 복구돼도 발화하지 않으며, 이미 대기 중인 발화도 시작 단계에서 작업 상태를 다시 확인한다.

발화 직전에 요청자의 권한, 에이전트 사용 가능 여부, 켜진 도구와 격리 준비를 다시 검사한다.
셸 계열(`terminal`, `file`, `code_execution`), 위임, 되묻기 도구가 켜져 있어도 시작을 막지 않는다. 막는 toolset 은 `cronjob` 하나다. 격리 실행 공간 설정(`isolated-execution-enabled`)과 `ISOLATED_EXECUTION_REQUIRED` 막음 사유는 없앴다.
사람이 없는 실행이 셸 계열을 쓰면 실행 기록에 남고, 살펴보기 결과에 셸을 썼다는 줄을 더한다. 결과 메시지를 남기지 않는 실행이어도 셸을 썼으면 "셸 사용" 알림 하나를 보낸다. 알림은 셸 횟수를 제목에 쓰고 누르면 그 실행 기록으로 간다. 조용한 시간에 끝난 실행의 알림은 알림 줄의 `deliver_after` 에 두었다가 조용한 시간이 끝나는 07시에 낸다. 그 전에는 목록, 읽지 않은 수, 웹 푸시, 기본 대화의 알림 줄에 나오지 않는다. 먼저 살펴보기 보고에도 셸 횟수와 실행 기록 링크 줄이 붙는다.
위임은 Control Plane 의 `agent_delegate` 만 맡기기 상한 안에서 받고 Hermes 내장 위임(`delegate_task`)과 되묻기(`clarify`)는 사람 없는 실행에서 막는다.

예약 실행에서 검사를 통과한 새 발견, 질문, 출처 장애가 모두 없으면 모델이 `FINDINGS` 로 답했어도 무소식으로 다룬다.
대화 답과 무소식 알림 줄, 보고를 남기지 않는다. 그래서 이미 알린 발견의 되풀이가 다음 날 깨우기를 `UNREAD_REPORT` 로 막지 않는다. 같은 블록의 제안은 저장한다.
다섯 칸 보고의 칸과 상한은 ADR-085 와 `CheckResultParser` 가 갖는다. `report_opened_at` 은 요청자가 자신의 보고를 열 때 채운다. 기본 대화의 메시지 목록을 읽을 때도 그 전에 끝난 열지 않은 자신의 보고를 모두 채운다(`ChatService` 의 `CheckReportReads` port). 건너뛸지는 같은 사용자와 에이전트의 단추와 매일 깨우기 보고로 본다. 건너뛴 살펴보기 줄은 방금 만든 자리를 가리키고 그 자리는 바로 지운다.
대기 줄에서 꺼내 보낸 질문은 기록하지 않는다. 앞 turn 이 끝난 뒤에 저장되므로 그 사이 만든 보고를 사용자가 보지 않았을 수 있다.

#### 사건 감지

붙인 플러그인에 새 항목이 생기면 에이전트가 스스로 살펴본다. 첫 원천은 Gmail 새 메일이다. 결정은 [ADR-20261105 / event-watch](../../../adr/ADR-20261105-event-watch.md), 요구사항과 설계는 [스펙](spec.md) 과 [설계](design.md) 가 갖는다.
기본은 꺼짐이고 사용자가 에이전트 상세의 「새 항목 살펴보기」 소절에서 켠다. 실제 Gmail 로 한 번 왕복하는 운영 확인은 배포 뒤에 한다.

- **확인은 모델 없이 돈다.** `EventWatchPoller` 가 `assistant.event-watch.check-cron`(기본 15분)마다 사건 감지를 켠 바인딩을 차례로 본다. 대시보드 plugin 의 `events` 경로가 그 profile 의 연결 값으로 플러그인의 `event_watch` 조회 도구를 부르고 식별자, 받은 시각, 라벨만 돌려준다. 새 항목이 없으면 살펴보기 줄과 실행 줄을 만들지 않고 바인딩 줄의 상태만 덮어쓴다
- **같은 항목으로 두 번 깨우지 않는다.** 확인 지점은 결과를 다 쓴 마지막 조회를 시작한 Control Plane 의 시각이다. 다음 조회는 지점보다 `overlap`(30분) 앞부터 받고, 그 구간에서 이미 본 식별자를 뺀다. 메일의 `Date` 머리는 보낸 사람이 쓰는 값이라 지점으로 쓰지 않는다. 처음 켜면 지점은 켠 시각이다
- **새 항목이 있으면 `EVENT` 살펴보기 하나를 연다.** 사용자의 메인 에이전트에서 돈다. 입력의 「새 사건」 절에 원천 이름, 새 항목 수, 식별자와 원문 링크를 `<external-data>` 로 싣는다(20개까지). 지시는 사건 실행 규칙(`ProactiveCheckInstructions.EVENT_RULES`)을 더하고, 쓸 수 있는 도구를 적는다. 알릴 항목은 결과 블록의 `findings` 한 칸씩이고 `topicKey` 가 항목 식별자다. 지점과 이미 본 식별자는 살펴보기 줄과 같은 트랜잭션에서 옮긴다
- **사건 실행은 늘 읽기 경계다.** `writes_allowed` 를 시작 종류로 정해 거짓으로 적는다(에이전트 설정은 없앴다). 셸 계열은 받고 플러그인 쓰기는 읽기 경계로 거절하며, 쓰고 싶은 일은 제안으로만 남긴다. 준비 판정(`ProactiveCheckReadiness.checkEvent`)은 설정 꺼짐만 보고 켜 둔 toolset 으로 막지 않는다
- **사건 실행 트리의 위험한 도구 호출은 막는다.** fos-ctx 의 `pre_tool_call` 이 안전 목록(`web`, `vision`, `todo`, `skills` 의 읽기 도구와 도구 찾기) 밖의 도구 호출마다 Control Plane 의 `POST /internal/hermes/tool-guard` 에 묻는다. `EventToolGuard` 가 자식 등록, 루트에서 도는 실행, 점검 자리나 옛 점검 대화의 session, 그 profile 에서 도는 사건 살펴보기 순으로 보고 사건 실행 트리이거나 풀지 못하면 막는다. 위임, 되묻기, 원격 연결(`manage_connections`), 로컬 경로의 사진 읽기가 막힌다. 셸, 프로세스, 파일, 코드 실행은 받는다. 보통 대화에서는 같은 도구가 그대로 돈다. 순서와 예외는 [설계](design.md) 의 "사건 실행의 도구 판정" 과 [`fos-ctx` README](../../../../hermes/plugins/fos-ctx/README.md) 의 "도구 판정" 이 갖는다
- **판정 plugin 이 없거나 gateway 가 옛 판을 쥐었을 수 있으면 깨우지 않는다.** 깨울 때마다 그 바인딩의 설치 상태를 읽어 `tool_guard` 와 `policy_hook` 을 요구하고, 그 에이전트의 바인딩 가운데 gateway 재시작을 기다리는 것이 없어야 한다. 아니면 `BLOCKED` 로 적고 지점을 둔다
- **바쁘거나 막히면 지점을 옮기지 않는다.** 사용자에게 도는 turn 이 있거나 같은 에이전트의 살펴보기가 돌면 `BUSY`, 바인딩, 연결, 에이전트, 도구 조건이 맞지 않으면 `BLOCKED` 로 적고 다음 확인에서 같은 항목을 다시 받는다. 읽지 않은 보고로는 건너뛰지 않는다
- **하루 상한이 둘이다.** 바인딩마다 서비스 시간대의 하루에 `max-runs-per-day`(12) 번까지 깨운다. 사용자의 하루 발화 상한(`assistant.task.max-runs-per-day`)은 예약 작업의 발화와 사건 실행을 함께 센다. 상한에 닿으면 조회하지 않고 지점을 둔다. 모델 없이 끝난 확인은 어느 상한에도 들지 않는다
- **연결 문제만 연속 실패로 센다.** `credential_rejected` 와 `forbidden` 은 실패 수를 늘리고, 동시 호출 한도나 장애의 `unavailable` 은 세지 않는다. 어느 실패든 지점은 그대로이고 목록을 받으면 실패 수를 비운다
- **사건 실행의 보고는 매일 깨우기를 건너뛰게 하지 않는다.** 읽지 않은 보고 판정에서 `EVENT` 를 뺀다
- **알릴 항목이 있으면 실행마다 알림 한 건이다.** 알릴 항목은 "새로 알릴 것" 으로 남은 발견 가운데 `topicKey` 가 입력 식별자인 것이다. 입력 밖 식별자의 발견은 `NOT_IN_EVENT` 의 "참고" 로 내린다. 알림 `EVENT_CHECK_REPORTED` 는 "새 메일 N건 중 M건 확인이 필요해요" 와 출처 이름만 넣고 메일 제목을 넣지 않으며, 누르면 기본 대화로 간다. 그 실행이 셸 계열을 썼으면 본문에 "셸 명령 N개를 실행했어요" 줄을 더하고 누르면 그 실행 기록으로 간다. 질문이나 출처 장애만 있는 실행은 답을 남기되 알리지 않는다. 답을 저장한 뒤 알림을 만들기 전에 서버가 내려가면 그 실행의 알림은 없다
- **조용한 시간(서비스 시간대의 22시~07시)에는 살펴보되 알림을 미룬다.** 바인딩 상태의 `deferred` 에 실행 수, 새 항목 수, 알릴 수를 더하고, 07시 뒤 첫 확인에서 알릴 수가 있으면 "밤사이 새 메일 N건 중 M건 확인이 필요해요" 한 건을 낸다. 실행 중에 사건 감지를 껐으면 미룰 자리가 없어 바로 알린다. 미룬 실행이 셸을 썼으면 횟수를 더해 두고 아침 알림이 셸을 쓴 마지막 실행의 기록으로 간다. 미룬 알림이 있는 채로 끄면 상태를 지우기 전에 같은 트랜잭션에서 그 묶음을 낸다
- **연결 문제의 연속 실패가 `failure-threshold`(4, 한 시간)에 닿으면 「Gmail 다시 연결이 필요해요」 알림 `EVENT_WATCH_FAILED` 를 한 번 낸다.** 누르면 외부 서비스 연결로 간다. 조용한 시간에는 내지 않고 07시 뒤에도 실패가 이어지면 그때 낸다. 목록을 받으면 실패 수와 알림 표시를 비워, 다시 닿으면 한 번 더 낸다
- **켜기는 그 에이전트에 붙은 내 연결에서만 한다.** `GET`·`PUT /api/v1/agents/{code}/event-watches[/{connectorId}]`(`EventWatchController`)다. 켜려면 대화를 시작할 수 있고, 사건 실행의 준비 판정을 통과하고, 그 profile 에 판정 plugin 이 있고(없으면 `TOOL_GUARD_MISSING`), 연결과 바인딩이 `READY` 이고, 조회 도구가 `READ`·승인 `none` 이고, 같은 연결의 다른 에이전트가 켜지 않았어야 한다. 막히면 `PROACTIVE_CHECK_UNAVAILABLE` 이고 조회가 까닭(`EventWatchBlocker`)을 싣는다. 끄기는 읽기 권한만 보고 Hermes 를 부르지 않는다. 계약은 [설계](design.md) 의 「Control Plane API(PR2)」 가 갖는다

#### 아침 브리핑

사용자의 연결한 서비스를 보고 아침에 처리하면 좋을 것을 모델이 골라 기본 대화에 남긴다. 결정은 [ADR-20261130 / morning-briefing](../../../adr/ADR-20261130-morning-briefing.md), 요구와 설계는 [기본 대화 하나 스펙](../../chat/single-chat-ui/spec.md) 의 REQ11, REQ12 와 [설계](../../chat/single-chat-ui/design.md) 의 「아침 브리핑(PR5)」 이 갖는다.

- **일정은 사용자마다 `task` 줄 하나다(`kind = BRIEFING`).** 기본은 켜짐 07:00(서비스 시간대), 놓친 시각은 `SKIP` 이다. 생성 열 `briefing_owner_user_id` 의 유일 색인이 사용자마다 하나를 지킨다. `BriefingSchedules.ensure` 가 첫 로그인(커밋 뒤 백그라운드)과 Control Plane 기동 직후에(`assistant.task.briefing-auto-create`) 줄이 없는 사용자에게만 만든다. 평가 전용 사용자, 허용 목록에서 꺼진 사용자, 기본 비서가 없는 사용자는 만들지 않는다. 끈 줄(`PAUSED`)은 다시 켜지 않는다. 설정은 `GET`·`PUT /api/v1/briefing`(`enabled`, `time` 은 `HH:mm`)과 설정의 「아침 브리핑」 화면이다. 예약 작업 목록과 작업 수 상한에 들지 않는다
- **서비스마다 끌 수 있다.** 「아침 브리핑」 설정에 준비된 연결이 표시된다. 각 스위치는 `PUT /api/v1/briefing/connectors/{connectorId}`로 따로 저장된다. 브리핑을 끈 상태에서도 바꿀 수 있다. 연결을 끊었다 다시 이어도 선택이 남는다
- **하루 발화 상한에 들지 않는다.** 브리핑 발화는 상한 판정을 받지 않고, 예약 작업과 사건 실행의 하루 셈에서도 빠진다
- **발화하면 Hermes 를 부르기 전에 셋을 본다(`BriefingTargets`).** 기본 비서가 없으면 `AGENT_UNAVAILABLE`, 기본 비서 profile 에 fos-ctx 판정 plugin(`tool_guard`)과 정책 hook 이 없거나 읽지 못하거나 살펴보기를 설정으로 껐으면 `BLOCKED`, 맡길 수 있는 전문 에이전트, 플러그인 줄, 멈춘 일이 모두 없으면 `NO_CONNECTIONS` 로 발화를 건너뛴다. 맡길 곳도 켜진 연결도 없어도 멈춘 일이 있으면 브리핑을 연다. 멈춘 일은 바쁨 판정 뒤에 모으고, 모으지 못하면 로그만 남기고 멈춘 일 없이 연다. 건너뛰면 대화와 알림을 남기지 않는다. 시작 전 toolset 점검은 하지 않고 설정 꺼짐(`DISABLED`)만 본다
- **기본 대화에서 기본 비서의 turn 하나로 돈다.** 사용자 실행 한 자리를 남기는 백그라운드 자리를 쓴다. 기본 대화에 도는 turn 이 있으면 발화가 `QUEUED` 로 남아 그 답이 끝난 뒤 돈다. 읽지 않은 보고로 건너뛰지 않는다. 기본 대화의 session 을 살펴보기 수로 바꾸지 않고, 날을 넘겼으면 대화방의 날 바뀜 요약을 먼저 받고 그 요약 단락을 입력 앞에 붙인다
- **지시와 입력.** 켜진 연결이 기본 비서나 맡길 수 있는 전문 에이전트에 붙어 있으면 선언된 줄 도구를 시작 전에 차례로 부른다. 줄과 안내, 브리핑에서 뺀 서비스, 멈춘 일은 해당하는 구역이 있을 때만 입력과 지시에 더한다. 멈춘 일은 사용자가 시킨 일이 7일 안에 승인, 넘기기, 선택 카드, 맡은 에이전트의 질문에서 멈춘 것이고 `BriefingStops` 가 일 하나로 묶어 50건까지 넣는다([어제 멈춘 일 짚기](../resume-yesterday/README.md)). 맡길 수 있는 전문 에이전트는 시작 때 고른 목록으로 고정한다
- **경계.** `writes_allowed` 를 참으로 적어 플러그인 쓰기는 승인 카드가 되고 `DESTRUCTIVE`·`FINANCIAL` 은 거절이다. 승인 카드 없이 바로 바꾸는 Control Plane 도구(`task_create`, `task_update`, `task_set_state`, `follow_up_done`)는 받지 않는다(`ProactiveCheck.directWritesAllowed`). 안전 목록 밖의 도구는 사건 실행처럼 `EventToolGuard` 가 막는다. 브리핑 루트와 맡은 전문 에이전트의 session 이 같은 트리로 풀린다. 브리핑 트리에서만 살펴보기 트리의 맡기기 거절을 푼다. 맡을 에이전트가 요청자가 주인인 기본 비서가 아닌 에이전트이고 그 profile 에 판정 plugin 과 정책 hook 이 있어야 한다(`ProactiveCheckGuard.briefingDelegateAllowed`). 맡긴 결과는 `agent_status` 의 `wait_seconds` 로 기다린다
- **상한이 없다.** 살펴보기의 시간, 도구 호출, 맡기기 상한을 받지 않는다. 사람이 없는 실행의 Hermes 시간 한도와 사용자 동시 실행 한도, 루트당 동시 위임 한도만 걸린다(spec DECISION39)
- **답 모양.** 짧은 인사 한 줄 뒤에 고른 것을 결과 블록(`<result>`) 하나에 중요한 순서로 담는다. 항목은 값 없이 이모지, 이름, 왜 지금 봐야 하는지 한 문장이라 화면이 줄 목록 카드로 그린다(`ProactiveCheckInstructions.BRIEFING_RULES`, [따뜻한 동반자 스펙](../../chat/warm-companion/spec.md) DECISION19). Control Plane 이 참고 표시 없는 줄로 만드는 답은 글 목록이다
- **결과.** 답이 비거나 `[SILENT]`이면 참고 표시가 없는 줄로 답을 만든다. 그런 줄도 없으면 대화와 알림을 남기지 않는다. 모델이 답했으면 그 답을 그대로 남긴다. 답 조각은 흘리지 않는다. 처음 답을 남긴 브리핑 뒤에는 「아침 브리핑은 설정의 「아침 브리핑」 에서 시각을 바꾸거나 끌 수 있어요」 알림 줄을 하나 더 남긴다. 답을 남긴 시각이 Asia/Seoul 22시~07시 전이 아니면 알림 `MORNING_BRIEFING`(「아침 브리핑」, 「오늘 아침 브리핑이 도착했어요」, 갈 곳은 기본 대화)을 만들고 웹 푸시가 따라간다. 미뤘다가 보내지 않는다. 브리핑 트리가 조용한 시간에 만든 승인 알림도 만들지 않는다(`CheckNotificationPolicy`). 실패와 중지는 알림 줄 하나다
- **답은 브리핑 하나다.** 정해진 브리핑은 하루 한 번 돈다. 브리핑 형식(결과 블록 하나에 하루 소식을 담는 것)은 브리핑 실행의 지시(`ProactiveCheckInstructions.BRIEFING_RULES`)만 갖고, 같은 기본 대화에서 그 뒤에 도는 예약 작업의 답과 그 결과를 전하는 자동 답은 브리핑을 다시 쓰지 않고 그 작업의 결과만 담는다([예약 작업](../schedule/README.md) 의 "시작")
- **멈춘 일 줄.** 멈춘 일을 넣은 날은 모델의 답을 그대로 두지 않고, 그 일의 줄을 첫 결과 블록 맨 앞에 두고 빠진 줄을 채운다(`BriefingStopLines`). 그렇게 답을 남긴 브리핑 줄의 `resume_items` 에 짚은 일의 열쇠를 적어 다음 날 다시 넣지 않는다
- **설정.** `assistant.task.briefing-resume.enabled`(기본 켜짐)를 끄면 멈춘 일을 모으지 않고 연결이 없는 사람은 지금처럼 건너뛴다. `assistant.task.briefing-resume.window`(기본 7일)가 모으는 기간이다
- **기억 판정.** 기억의 출처 표시는 브리핑 루트 실행을 사람의 질문 없는 실행으로 세지 않는다. 바깥 글 조건은 브리핑을 빼지 않아, 브리핑이 메일을 읽은 날은 그날 남긴 기억에 바깥 글 표시가 붙는다. 기본 대화는 지금 session 만 보므로 다음 날은 다시 붙지 않는다([기억](../../memory/memory/README.md) 의 "출처 표시")

### 시작 전 점검

`ProactiveCheckReadiness` 가 까닭을 차례로 보고 걸린 것을 모두 모은다. 단추 살펴보기와 매일 깨우기에 걸린다. 분야 지침 스킬은 보지 않는다. 사건 실행은 위 「사건 감지」 처럼 toolset 대신 도구 호출을 막는다.

사진이 있는 일반 turn에서 자동 추가하는 내부 `fos-attachments`도 읽기 전용과 쓰기 허용 모두 받는다.
이 도구는 현재 실행의 같은 대화에서 보낸 사진만 읽으며 사용자 설정에 노출하지 않는다.
원본 도구 때문에 살펴보기 준비 상태가 막히지 않게 한다.
권한과 조회 한도는 [원본 사진 조회](../../chat/attachment/README.md)의 계약을 따른다.
까닭 코드의 뜻은 `CheckBlockerCode` 가, 허용 판정은 `ProactiveCheckReadiness` 가 갖는다. 허용 목록에서 뺀 까닭은 아래다.

| 빠진 toolset | 까닭 |
| --- | --- |
| `delegation` | 내장 `delegate_task` 의 자식은 Control Plane 이 세지도 멈추지도 못한다. 위임은 `agent_delegate` 로만 한다 |
| `clarify` | 사용자가 없는 실행에서 답을 기다린다 |
| `tts` | 파일을 쓴다 |
| 관리자 등급 toolset 전부 | 셸, 파일, 브라우저, 일정, 외부 메시지는 쓰기나 외부 연락이 된다 |
| Control Plane MCP 가 아니고 그 에이전트에 붙지 않은 MCP 서버 | 무엇을 하는지 Control Plane 이 판정하지 못한다 |

붙은 플러그인 MCP 서버는 쓰기 허용과 상관없이 받는다([ADR-20261204 / connector-binding](../../../adr/ADR-20261204-connector-binding.md)). 붙은 서버 이름은 점검마다 바인딩에서 읽는다.
쓰기 도구를 허용했을 때 넓어지는 목록은 [ADR-082](../../../adr/ADR-082-먼저-살펴보기의-쓰기-도구는-관리자가-에이전트마다-켜고-커넥터-쓰기는-승인-카드로-보낸다.md)가 갖는다.
허용은 `agent.proactive_check_writes_allowed` 로 보고 시작할 때 `proactive_check.writes_allowed` 에 옮겨 적는다. 그 살펴보기의 경계는 옮겨 적은 값이 정한다.

### 점검 자리

살펴보기는 살펴보기마다 새로 만드는 점검 자리(`CHECK_RUN`)에서 돌고, 결과는 기본 대화에 결과 메시지로 남는다(아래 "대화에 남는 것"). 기본 대화를 읽으면 열지 않은 보고를 연 것으로 적는다([ADR-20261130 / room-results](../../../adr/ADR-20261130-room-results.md), 사용자 2026-11-30). 결정은 [ADR-20261203 / check-run-spot](../../../adr/ADR-20261203-check-run-spot.md) 과 [지난 대화 정리 설계](../../chat/history-removal/design.md) 의 "살펴보기가 도는 자리(PR1)" 가 갖는다.

점검 자리는 사용자에게 보이지 않는다. 지난 대화 목록에서 빠지고, 사람이 보내는 요청은 `VALIDATION_FAILED` 다. 살펴보기를 시작하는 단추는 에이전트 상세에 있다.

- 겹친 시작 판정, 자리 만들기, 살펴보기 줄 저장은 사용자와 에이전트마다 JVM 잠금 하나 안에서 한다(`CheckConversations`). 단추를 두 번 눌러도 살펴보기가 둘 돌지 않는다. 서버 한 대 전제다.
- 정리기(`CheckRunSpots`)가 매분, 그리고 살펴보기가 끝나 잠금을 푼 뒤 한 번, 도는 turn, 도는 실행, 열린 승인, 다음 turn 으로 아직 전하지 않은 승인, 닫지 않은 넘기기가 모두 없는 자리를 지운 것으로 적는다. 매분 훑을 때는 만든 지 10분이 안 된 자리를 건너뛴다. 살펴보기가 자리를 저장한 뒤 turn 잠금을 잡기 전의 짧은 틈에 지우지 않기 위해서다. 한 차례에 보는 자리 수에는 상한이 있다. 승인과 넘기기는 `connector` 가 `CheckRunHolds` port 로 답한다. 지운 자리의 본문은 대화 정리 작업이 지금처럼 지운다. 살펴보기 줄, 보고, 판단 피드백 사건은 남는다.
- 옛 점검 대화(`CHECK`)는 읽기 경계에서 점검 자리와 같게 본다(`ConversationPurpose.isCheck()`). 이 값을 직접 비교하는 코드는 `SourceCodeRules` 가 막는다.
- 에이전트 상세의 「지금 살펴보기」 가 `PROACTIVE_CHECK_UNAVAILABLE` 을 받으면 상태를 다시 읽어 까닭마다 할 일을 보인다.

### Control Plane 지시

실행 입력에는 Memory 문맥, 변화 신호, 기억에서 꺼낸 최근 일, 최근 제안, 최근 보고에서 알린 것을 넣는다. `ProactiveCheckInput` 이 조립한다.

- 최근 제안은 같은 사용자와 에이전트의 살펴보기 실행이 낸 할 일 줄(결과 블록의 제안과 `follow_up_propose` 로 낸 줄)의 제목, 상태, 마지막 사용자 반응이다. 거절한 줄은 넣고 받아들이지 않은 채 만료한 줄은 넣지 않는다
- 최근 보고에서 알린 것은 같은 사용자와 에이전트의 단추, 매일 깨우기, 사건 감지 보고가 알린 발견(주제 키, 제목, 원문, 알린 날, 그 뒤 사용자 메시지 수)과 받아들인 문제 키다
- 두 절은 `digest-window` 안의 것을 각각 `digest-max-items` 줄까지 최근 것부터 싣는다. 상태와 반응의 낱말은 `ProactiveCheckInput` 이 갖는다

변화 신호의 "지난 살펴보기" 와 기억 경계는 같은 사용자와 에이전트의 단추와 매일 깨우기 살펴보기로 읽고, "그 뒤 사용자가 보낸 메시지" 는 기본 대화에서 센다. 아침 브리핑은 기본 비서의 번호로 돌아 섞이지 않게 뺀다.
모델이 쓴 글(제목, 주제 키, 문제 키)은 `<external-data>` 로 감싼다. 다른 대화의 내용은 싣지 않는다.
까닭은 ADR-080, [ADR-093](../../../../backend/docs/adr/ADR-093-문제-찾기는-살펴보기-결과의-문제-후보로-받고-control-plane-이-근거와-중복을-결정적으로-검사한다.md), [ADR-20261101 / proactive-suggestion](../../../adr/ADR-20261101-proactive-suggestion.md) 의 「발견과 문제 후보 테이블을 지운다」 가 갖는다.
그 위에 모든 살펴보기에 같은 지시가 붙는다. 글은 `ProactiveCheckInstructions` 가 갖는다.
경계 줄은 쓰기 허용이 고른다. 모든 살펴보기는 필요한 도구를 직접 부르고 다른 에이전트에 맡기지 말라는 같은 지시를 받는다.

### 대화에 남는 것

글은 `ProactiveCheckRun` 이 갖는다.

| 때 | 남는 것 |
| --- | --- |
| 시작 | `SYSTEM` 알림 줄. `MANUAL` 만 남긴다 |
| 발견이 있거나, `NOTHING_NEW` 인데 질문이나 확인하지 못한 출처가 있다 | `ASSISTANT` 답. 실행 번호가 붙어 작업 과정이 보인다 |
| `NOTHING_NEW` 이고 발견, 질문, 확인하지 못한 출처가 모두 없다 | `SYSTEM` 무소식 알림 줄 |
| 예약 실행이고 새 발견, 질문, 확인하지 못한 출처가 모두 없다 | 남기지 않는다. 보고도 만들지 않는다. 위 두 줄보다 먼저 본다 |
| 답이 비었거나, 블록이 없거나 읽지 못했다 | `SYSTEM` 알림 줄. 다시 눌러 달라고 안내한다 |
| 상한이나 사용자 중지로 멈췄다, 실패했다 | `SYSTEM` 알림 줄. 까닭마다 글이 다르다 |

**남긴 `ASSISTANT` 답 대신 결과 메시지 하나가 기본 대화에 남는다.** 살펴보기가 끝나 turn 잠금을 푼 뒤, 점검 자리를 정리하기 전에 `CheckResultMessages` 가 `RoomNotices.result` 로 새 트랜잭션에서 기본 대화에 `SYSTEM` 줄 하나를 적는다. 본문은 `[결과 메시지]` 머리 뒤의 JSON 이다.
바로 보이는 줄은 Control Plane 이 기록한 사실(그 실행 트리의 도구 사건, 사건 묶음, 그 트리가 낸 제안 수, 사람을 기다리는 승인 수)과 검사를 마친 결과 블록 칸으로 만든다(`CheckResultLines`). 모델의 답 글은 줄에 넣지 않고, 자세히 보기는 점검 답의 렌더링이다.
새 발견, 질문, 확인하지 못한 출처, 제안, 승인 다섯 칸이 모두 비면 남기지 않는다. 그래서 이미 알린 발견만 다시 본 단추 살펴보기는 남기지 않고, 무소식이어도 제안이나 승인이 있으면 남긴다. 블록을 읽지 못했거나 멈춘 살펴보기, 아침 브리핑, 처음 채우기는 남기지 않는다.
사실 하나를 읽지 못하면 그 사실 없이 만들고, 쓰지 못하면 로그만 남긴다. 결과 메시지는 Hermes session 에 들어가지 않는다. 이어 물으려면 사람이 그 줄을 답장으로 집는다.
승인을 처리한 뒤 점검 자리에서 이어진 turn 의 답도 옮긴 줄 대신 결과 메시지로 남는다. 블록이 있으면 같은 판정과 줄 규칙이고 블록의 제안도 저장한다. 블록이 없으면 답의 앞부분 세 줄을 보인다. 보고는 새로 만들지 않는다.
줄 규칙과 저장 모양은 [살펴보기 결과 메시지 설계](../check-result-message/design.md) 가, 기본 대화에 끼어드는 줄의 자리는 [기본 대화 하나 설계](../../chat/single-chat-ui/design.md) 의 "사람이 없을 때 생긴 결과의 자리(PR1)" 가 갖는다.

**답 조각은 화면으로 흘리지 않는다.** 모델의 답은 결과 블록의 JSON 이 섞인 글이라 그대로 보이면 읽을 수 없다. 도구와 하위 에이전트 사건은 흘린다.
멈춘 살펴보기는 그때까지의 답을 남기지 않는다. 검사하지 않은 글이 대화에 남지 않게 하기 위해서다.
사용자의 질문이 없는 turn 이라 추천 질문 갱신을 띄우지 않고, `auto_turn_count` 와 대화 제목도 바꾸지 않는다.

### 읽기 경계

무엇을 막는지는 ADR-080 의 경계 표가, 쓰기 도구를 허용한 경계는 ADR-082 가 갖는다.
판정은 플러그인 도구가 `ConnectorPolicyService.decide`, Control Plane MCP 가 `McpController`, 위임이 `AgentDelegationService.delegate` 에서 한다. 위임은 그 살펴보기가 이미 끝났는지를 실행 직전에 한 번 더 본다.
살펴보기 트리인지는 `ProactiveCheckGuard.isCheckTree(AgentExecution)` 가, 쓰기 허용인지는 `ProactiveCheckGuard.checkOf` 로 한 번 읽은 살펴보기 줄의 `writes_allowed` 가 정한다.
지식 문서를 쓰거나 보관하는 도구는 사용자의 검토를 기다리는 제안으로 남긴다. 사용자는 기억 화면에서 받아들이거나 거절한다.
붙은 플러그인 도구를 직접 부른 호출은 트리 루트(`AgentExecution.treeRootId()`)가 살펴보기 turn 이다. 그래서 플러그인 판정은 이 호출에도 같은 기준으로 막는다.

### 상한

키와 기본값은 `ProactiveCheckProperties` 가 갖는다.
시간 `max-duration` 이나 도구 호출 `max-tool-calls` 를 넘으면 `ChatService.stop` 으로 그 turn 과 자식을 멈추고 `CHECK_TIME_LIMIT`, `CHECK_TOOL_LIMIT` 을 적는다.
위임 `max-delegations` 를 넘으면 도구 결과 `CHECK_LIMIT` 을 주고, 모델이 직접 하거나 그만둔다.
도구 호출은 살펴보기 turn 자신의 `tool.started` 만 센다.

**상한 중지가 실패하면 멈춘 까닭을 되돌리고 다시 시도한다.** 횟수와 간격은 `ProactiveCheckRun.STOP_ATTEMPTS` 와 `ProactiveCheckRun.STOP_RETRY_INTERVAL` 이 갖는다.
까닭이 비어 있는 동안 turn 이 예외로 끝나면 `STOPPED` 가 아니라 그 오류 코드의 `FAILED` 로 적는다. 멈추지 못한 turn 을 상한으로 멈췄다고 적지 않기 위해서다.

### 끝날 때

turn 이 어떻게 끝나든 잠금을 풀기 전에 `ProactiveCheckService` 가 줄을 적고, 그 트리의 위임 결과를 모두 전했다고 적고(`ExecutionDeliveryWriter.markTreeDelivered`), `ProactiveCheckEnded` 를 내 도는 위임 자식을 멈춘다.
잠금을 풀면 닫기 리스너가 곧바로 다음 turn 을 정하므로, 그 전에 전달을 적어야 점검 자리에 자동 turn 이 열리지 않는다. 잠금을 푼 뒤 정리기에 그 자리를 한 번 보게 한다. 승인을 기다리거나 결과를 전하는 turn 이 열렸으면 그 자리는 정리기가 나중에 지운다.
실패하면 끝내지 못했다는 알림 줄과 SSE `error` 를, 멈춘 뒤 예외로 끝나면 멈췄다는 알림 줄과 `stopped` 를 보낸다. 알림 줄은 한 살펴보기에 하나다.

**보고는 대화에 답을 남긴 살펴보기에만 적는다.** 답 저장이 실패하면 보고도 남기지 않는다. 보고가 알린 발견을 다음 살펴보기가 「이미 알린 것」 으로 읽으므로, 사용자가 보지 못한 발견이 내려가지 않게 하기 위해서다.
알린 발견과 받아들인 문제 키는 보고와 함께 살펴보기 줄 하나의 저장에 들어가 어긋나지 않는다. 제안은 답을 저장한 뒤 항목마다 따로 저장한다.

**전달 표시는 실행 줄의 저장이 덮어쓰지 않는다.** `agent_execution.result_delivered_at` 은 조건부 update 로만 채우고 엔티티 저장에서 빠진다. 위임 자식이 끝날 때 처음부터 들고 있던 엔티티를 저장해도 표시가 남게 하기 위해서다.

**상한으로 멈춘 살펴보기는 대기 메시지를 멈추지 않는다.** 사용자가 아니라 Control Plane 이 멈춘 것이라 대기 메시지는 다음 turn 으로 보낸다. 사용자가 중지를 누르면 보통 turn 과 같이 대기 줄을 멈춘다.

**서버가 다시 뜨면 남은 살펴보기를 닫는다.**
`ProactiveCheckRecovery` 가 `RUNNING` 줄을 `FAILED`, `INTERRUPTED` 로 적고 그 트리의 위임 결과를 전했다고 적는다. 대화에는 알림 줄을 남기지 않는다.
이 복구는 기동 정리([`docs/features/chat/chat/README.md`](../../chat/chat/README.md) 의 "기동할 때 남은 실행 정리")보다 먼저 돈다. 그래야 기동 정리가 끝낸 위임 자식이 점검 자리에 읽기 경계 밖의 자동 turn 을 열지 않는다.
기동 정리가 다시 붙어 끝낸 살펴보기 turn 의 답은 검사하지 않은 글이라 남기지 않고 알림 줄 하나만 남긴다.
기동 때는 이 서버가 돌리는 위임이 없으므로 run 번호가 있는 자식에 Hermes 중지를 보낸다. 다시 붙는 루트 turn 은 멈추지 않으며 기동 정리가 사람이 없는 루트에 쓰는 상한(`hermes.background-run-timeout`)까지 돌 수 있다([`docs/features/agent/execution/README.md`](../../agent/execution/README.md) 의 「실행 한도」).

### 비용과 효과

살펴보기 한 번의 비용은 `proactive_check.root_execution_id` 로 그 트리의 실행 줄을 합쳐 얻는다. 이 비용과 받아들인 제안의 수를 보이는 관리자 요약은 아직 없다.

### 결과 계약

답 끝에 `<fos-check-result>` 블록 하나를 둔다. 블록 밖의 글은 버리고, 블록이 여럿이면 마지막 것을 읽는다.
칸과 상한은 모든 살펴보기가 모델에 보내는 `ProactiveCheckInstructions.COMMON_RULES` 와, 그것을 읽는 `CheckResultParser`, `CheckResultBlock` 이 갖는다.
버전 1, 2, 3을 읽는다. 1은 보고 카드를, 1과 2는 문제 후보를 만들지 않는다.
상한을 넘는 글은 잘라 읽고 넘는 배열 원소는 버린다. 블록 전체를 거절하지 않는다.
읽지 못하면 `INVALID_RESULT` 와 까닭(`CheckInvalidReason`)을 적는다. 답은 개인 맥락을 담을 수 있어 로그에 본문을 남기지 않는다.
대화에 그리는 틀은 `CheckAnswerRenderer` 가, 「새로 알릴 것」 이 없을 때 그리지 않는 절은 ADR-081 이 갖는다.

#### 검사

순서와 조건, 시계 차이 허용 폭은 `FindingJudgement` 가, 결정은 ADR-081 의 조건 표가 갖는다. "이미 알린 것" 은 같은 사용자와 에이전트의 단추, 매일 깨우기, 사건 감지 살펴보기 가운데 `digest-window` 안에 시작해 보고를 남긴 살펴보기의 `announced` 와 주제 키, 원문 주소가 같고 달라진 점이 없는 발견이다.

### 발견 반응

옛 점검 대화의 답 아래에 발견마다 두던 "받아들임", "나중에", "관심 없음" 단추와 그 API 는 지웠다. 같은 반응을 두 곳에서 받지 않으려는 것이다.
반응은 대화 흐름의 제안 카드에서만 받고, 다음 살펴보기는 입력의 최근 제안(거절 포함)과 마지막 반응을 보고 판단한다. "관심 없음" 주제를 기간 동안 자동으로 내리던 판정도 없어, 같은 주제가 가끔 다시 알려질 수 있다.

### 문제 후보

결정은 [ADR-093](../../../../backend/docs/adr/ADR-093-문제-찾기는-살펴보기-결과의-문제-후보로-받고-control-plane-이-근거와-중복을-결정적으로-검사한다.md) 에 있다. 칸과 상한은 「결과 계약」 과 같이 `ProactiveCheckInstructions.COMMON_RULES` 와 `CheckResultBlock` 이 갖는다.
`problemKey` 는 앞뒤 공백을 지우고 소문자로 맞춰 비교한다. 검사 순서와 버린 까닭은 ADR-093 의 까닭 표와 `ProblemJudgement` 가 갖는다.
살펴보기는 문제 후보를 따로 저장하지 않는다. 받아들인 후보의 문제 키만 보고에 담아 다음 살펴보기의 `DUPLICATE` 판정과 입력에 쓴다. 가치 평가나 행동 정책을 잇지 않는다.

### 공통 지침

옛 분야 지침 스킬이 지키던 것은 모든 살펴보기의 Control Plane 지시(`ProactiveCheckInstructions.COMMON_RULES`)가 갖는다. 글은 그 상수가 원본이다.

- 매번 무엇을 조사할지 맥락을 보고 고른다. 고를 것이 없으면 조사하지 않고 `NOTHING_NEW` 로 끝낸다
- 저장된 후보는 출발점이다. 후보가 없어도 허용된 웹 조사로 새 근거를 찾을 수 있다
- 원문을 열어 확인한 것만 사실로 적고 나머지는 추정이나 아직 모르는 것으로 적는다
- 문제 후보는 사용자의 목표나 맥락과 이어지고 이번 발견이 근거인 것만 낸다

커리어 분야에만 있던 규칙은 일반 원칙으로 바꿨다. 영역(`area`)은 모델이 고른 짧은 이름이고, 기한이 지났거나 닫힌 원문은 `CLOSED`, 오래된 정보는 `STALE` 다. 도구가 판단 기준을 읽지 못했다고 답하면 그 판단을 확정하지 않는다. 개인 이력 원문을 검색어에 넣지 않는다.

## 옛 판단 층의 자료

가치 평가, 행동 정책의 네 수준, 자동 실행 동의, 살펴보기 뒤에 평가를 잇던 매일 루프와 그 설정 화면은 지웠다. 시스템 판단용 Hermes profile 틀과 그 준비 상태를 읽던 대시보드 경로도 함께 지웠다.
테이블 `proactive_value_evaluation`, `proactive_autonomy_decision`, `user_autonomy_preference`, `proactive_loop_setting`, `proactive_loop_run`, `attention_control`, `attention_event` 와 반응 기록의 `autonomy_decision_id` 컬럼은 지웠다. 다음은 읽는 코드 없이 남는다.

- `task.loop_enabled`, `task.snoozed_until` 컬럼. 매일 루프 설정이 쓰던 값이고 읽는 곳이 없다
- 저장된 enum 값 `FeedbackSubjectType.AUTONOMY_DECISION`. 옛 `AUTONOMY` 계기의 살펴보기 줄과 그 enum 값은 지웠다

옛 결정은 [ADR-20261008 / daily-loop](../../../adr/archive/ADR-20261008-daily-loop.md)에 이력으로 남아 있고, 대체한 결정은 [ADR-20261101 / proactive-suggestion](../../../adr/ADR-20261101-proactive-suggestion.md)이다.

## 판단 피드백

사용자에게 보인 제안에 사용자가 어떻게 반응했고 실행이 어떻게 끝났는지를 남긴다.
결정은 [ADR-20261007 / decision-feedback](../../../../backend/docs/adr/ADR-20261007-decision-feedback.md)에, 저장 모델은 [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 에 있다.
이 기록은 개인화 모델이 아니다. Memory, 할 일의 억제 규칙, 지금 화면의 판정을 바꾸지 않는다.
사건은 `origin_execution_id` 가 살펴보기의 `root_execution_id` 와 같은지로 상황에 이어진다. 살펴보기 번호를 직접 담던 `source_check_id` 칸은 읽는 곳이 없어 지웠다.

### 사건

사건 종류는 `FeedbackEventType` 이 갖는다. 실제 화면과 API 흐름에 있는 것만 두는 까닭은 ADR 이 갖는다.
「참고한 기억」 의 단추 사건은 [`docs/features/memory/memory/README.md`](../../memory/memory/README.md) 의 「참고한 기억의 단추」 가 갖는다. 기억 내용을 바꾸지 않고 반응 읽기에도 들지 않는다.
각 도메인 서비스가 동작을 마친 자리에서 `DecisionFeedbackRecorder.record` 를 부른다. `feedback` 은 부르는 쪽을 모른다.
무응답은 사건이 아니라 `SURFACED` 뒤에 사용자 사건이 없다는 사실로 읽는다. 승인 줄의 만료, 결과를 모르는 실행, 보고 열기도 사건이 아니다.
사용자가 직접 더한 할 일과 사람이 고르는 지금 화면의 `FOLLOW_UP_OPEN` 항목은 제안이 아니라 사건을 남기지 않는다.
보고를 남기지 않은 살펴보기는 침묵이다. 사건이 아니라 상황의 `reportSurfaced = false` 로 읽는다.

`DecisionFeedbackRecorder.record` 는 부르는 쪽이 커밋한 뒤 새 트랜잭션으로 넣으므로 되돌려진 동작의 사건은 남지 않는다. 실패해도 부르는 쪽으로 던지지 않는다.
살펴보기의 끝은 저장된 줄을 다시 읽어 판정한다. 끝난 상태를 저장하지 못했으면 기동 정리가 닫을 때 남긴다.
묶인 대화를 이미 지웠으면 넣지 않는다. 기록 트랜잭션은 대화 줄을 공유 잠금으로 읽는다. 대화 삭제가 먼저 커밋되면 기록이 버려지고, 기록이 먼저 잠그면 삭제가 기다렸다가 그 사건까지 지운다.

### 반응 읽기

반응은 저장하지 않고 제안 하나의 사건을 읽을 때마다 정한다.
지금은 사건을 첫 반응으로 읽는 코드가 없다(호출하는 곳이 테스트뿐인 읽기 함수는 지웠다). `FeedbackLabeler` 는 사건의 `reason_code` 이름만 갖는다. 읽는 코드를 다시 만들 때 지켜야 할 규칙, 곧 무응답은 싫어함이 아니고 거절과 숨기기는 그 제안 하나에 대한 일회성 반응이라는 규칙은 ADR 이 갖는다.

### 보관과 삭제

| 일 | 처리 |
| --- | --- |
| 사용자 줄을 지움 | FK `ON DELETE CASCADE` 로 함께 지운다 |
| 대화를 지움 | `ChatConversationManagement.delete` 가 같은 트랜잭션에서 그 대화의 사건과, 그 사건이 가리키는 제안의 다른 사건을 지운다. 「참고한 기억」 단추 사건(`MARKED_IRRELEVANT`, `MARKED_WRONG`)은 그 대화의 사건으로만 지우고 같은 기억의 다른 사건으로 넓히지 않는다 |
| 보관 기간이 지남 | 마지막 사건이 `assistant.decision-feedback.retention` 보다 오래된 제안의 사건을 모두 지운다. 사건 단위로 지우면 나중 사건만 남아 첫 반응을 잘못 읽는다 |
| 살펴보기, 판정, 실행 줄을 지움 | 그 번호 칸만 비운다(`ON DELETE SET NULL`) |

대화 삭제의 정리는 같은 트랜잭션이라 실패하면 대화 삭제도 실패한다. 「기록이 사용자의 동작을 막지 않는다」 의 유일한 예외다. 지운 대화에 사건이 남지 않게 하려는 선택이다.
옛 행동 정책 판정의 사건도 원천 점검 대화를 `conversation_id` 로 채워 점검 대화를 지울 때 함께 지운다.
