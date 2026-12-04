# Phase 05. 남의 할 일 바꾸기 거절 확인과 문서

**Execution profile**: standard

## 목표

결정 기록(ADR)과 모듈 구조 문서, 기능 문서를 이 구현에 맞춘다.
남의 할 일을 끝냄, 그만둠, 고치기로 바꾸지 못하는 것(REQ5)을 지금 서비스에서 한 번 더 확인한다.

**범위 외**: 코드 변경. 웹 경로(`/api/finished-work`)와 화면(뒤 PR, index 의 deferred).

## 컨텍스트

**요구사항**: REQ3, REQ4, REQ5

**근거 문서**: `docs/features/chat/todo-screen/design.md` 의 "완료한 일 응답(PR1)", "다른 기능 문서의 개정", "결정" 표의 첫 줄(완료한 일은 저장하지 않고 새 최상위 패키지가 모은다), `docs/adr/INDEX.md` 의 작성 규칙, `backend/docs/code-architecture.md` 의 패키지 표와 층 설명

- ADR 은 날짜 이름(`ADR-20261204-finished-work.md`)이라 번호 예약이 없다. 이 저장소 orch 설정에 ADR 예약 폴더가 비어 있다.
- 이 PR 은 서버만 낸다. 기능 README 의 `상태:` 줄은 `일부 구현` 으로 바꾸고(쓸 수 있는 값은 `scripts/docs/feature-docs.ts` 의 `STATUSES`) `node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다.
- 승인 묶음의 대상 이름(`members[].label`)은 크기 때문에 뒤 PR 로 미뤘다(index 의 deferred). 설계와 README 에 그 칸이 아직 늘 null 이라고 적는다.
- 설계 "다른 기능 문서의 개정" 표의 PR1 줄 가운데 네 곳 개정 줄(기본 대화 하나 스펙, `web/docs/code-architecture.md`, 따뜻한 동반자 설계, 화면 틀 README, 지금 화면과 알림 README)은 화면과 함께 뒤 PR 에서 고친다. 이 PR 이 고치는 것은 ADR-20261203 / work-log 의 보는 곳 개정 줄과 이 기능 README 뿐이다.

## 의도 메모

- 설계와 다르게 구현한 것은 설계 문서에 고쳐 적는다([rule-53](../../../../../code-rules/rule-53.md)). 뒤 PR 의 화면이 이 설계를 계약으로 읽는다.
  - 맡긴 일 카드를 대화마다 계산하고 질의 수가 후보 대화 수에 비례한다는 것과, 한둘이라는 전제가 지난 대화 없애기 PR2(#1234) 뒤에 선다는 것(phase 03)
  - 맡긴 일 카드의 끝난 시각을 묶인 모든 실행과 판정 줄의 가장 늦은 시각으로 보는 것(phase 03)
  - 질의 하한을 7일 넓히는 값(phase 01)과, 그 값을 운영 실측으로 다시 볼 것(인수 검증 계획의 원격 행)
  - 맡긴 일 줄의 `title` 은 비우고 `agent` 를 준다는 것, 승인한 일의 `target` 은 플러그인 manifest 이름이라는 것, `acknowledgeNotice` 값(`CONTENT_DRAFT`, `ACTION`)
  - "책임과 경계" 표: `chat.conversation`(`ConversationFacts`, `AnswerTexts`)과 `usage.execution`(`ExecutionAgentQuery.attendedRoots`)에 읽기를 더했고, 승인 입구는 `connector.action` 이 아니라 `connector.approval`(`FinishedApprovals`, 원고 저장 링크를 함께 읽으려고)에 둔다는 것

## 작업 항목

### 1. 남의 할 일 바꾸기 거절

- `backend/src/test/java/com/bifos/assistant/followup/FollowUpServiceTest.java`(수정): 지금 "남의 할 일을 끝내려 하면 없는 할 일과 같은 404 다" 사례 옆에 그만둠(`drop`)과 고치기(`update`)를 남이 하면 `FOLLOW_UP_NOT_FOUND` 이고, 다시 읽은 그 할 일의 상태와 제목이 그대로인지 본다.

### 2. 결정 기록과 구조 문서

- `backend/docs/adr/ADR-20261204-finished-work.md`(신규): 완료한 일은 저장하지 않고 네 기록(할 일, 맡긴 일 카드, 승인 줄, 작업 기록)을 읽어 새 최상위 패키지 `finishedwork` 가 모은다. 기각한 대안 둘(사건 테이블을 더하기, `attention` 에 두기)과 그 까닭은 설계 결정 DECISION1, DECISION2 를 옮긴다. 현재 원본은 `finishedwork` 코드와 설계 "완료한 일 응답(PR1)" 이다. 확인 방법은 `FinishedWorkServiceTest`, `TopLevelPackageOrderTest` 다. 양식은 같은 폴더의 다른 ADR 을 따른다.
- `backend/docs/adr/INDEX.md`(수정): 새 ADR 줄을 정렬 규칙대로 더한다.
- `backend/docs/code-architecture.md`(수정): 패키지 표에 `finishedwork` 줄("최근 7일의 완료한 일을 다른 패키지의 기록에서 모아 읽기만 한다")을 `task` 와 `attention` 사이에, 층 설명에 "`finishedwork` 는 `attention` 바로 아래다. `followup`, `worklog`, `connector`, `usage`, `chat` 의 application 을 부르고, 어느 패키지도 `finishedwork` 를 import 하지 않는다" 를 더한다. `attention` 이 `workspace` 바로 아래라는 기존 문장과 `task` 가 `attention` 바로 아래라는 문장이 어긋나지 않게 `task` 문장을 "`finishedwork` 바로 아래" 로 고친다.
- `docs/adr/ADR-20261203-work-log.md`(수정): 결정 표의 "보는 곳" 줄 아래에 개정 줄 "개정(2026-12-04, 할 일 화면): 완료한 일(`GET /api/v1/finished-work`)도 같은 줄의 요약과 결과를 읽는다. 원문은 읽지 않는다" 를 단다.

### 3. 기능 문서

- `docs/features/chat/todo-screen/README.md`(수정): `상태: 일부 구현`. "지금 동작" 절에 서버 API 가 있다는 것과 응답 계약의 원본(설계 "완료한 일 응답(PR1)"), 화면은 아직 없다는 것을 적는다. `covers:` 줄에 스펙 경로 뒤로 `backend/src/main/java/com/bifos/assistant/finishedwork/` 를 더한다(설계 "다른 기능 문서의 개정" 의 PR1 줄).
- `docs/features/chat/todo-screen/design.md`(수정): 위 의도 메모의 항목을 해당 절("책임과 경계", "완료한 일 응답(PR1)", "줄이 되는 것과 되지 않는 것(PR1)", "펼친 내용(PR1)", "실패와 일관성")에 고쳐 적는다.
- `docs/features/chat/README.md`(수정): `node scripts/docs/move-features.ts` 가 다시 만든 영역 목록이다. 직접 고치지 않는다.

## 검증

```bash
java -version
(cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*FollowUpServiceTest' --tests '*ArchitectureRulesTest')
node scripts/docs/move-features.ts
HEAVY_SLOTS=2 orch slot heavy -- node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/test/java/com/bifos/assistant/followup/FollowUpServiceTest.java` | 수정 |
| `backend/docs/adr/ADR-20261204-finished-work.md` | 신규 |
| `backend/docs/adr/INDEX.md` | 수정 |
| `backend/docs/code-architecture.md` | 수정 |
| `docs/adr/ADR-20261203-work-log.md` | 수정 |
| `docs/features/chat/todo-screen/README.md` | 수정 |
| `docs/features/chat/todo-screen/design.md` | 수정 |
| `docs/features/chat/README.md` | 수정 |
