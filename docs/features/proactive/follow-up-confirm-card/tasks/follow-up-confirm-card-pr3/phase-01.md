# Phase 01. 끝내기 도구의 실행 나누기와 카드 결과

**Execution profile**: standard

## 목표

`follow_up_done` 이 바깥 글을 읽은 대화의 사람 메시지 루트 실행에서 할 일을 바꾸지 않고 확인 카드 사건을 남기고, 모델에게 끝내지 않았다는 결과를 준다.

**범위 외**: 품질 묶음과 문서(phase 02). 카드 저장과 API(PR1, 머지됨), 카드 화면(PR2, 머지됨), 바깥 글 범위(PR4, 머지됨).

## 컨텍스트

**요구사항**: REQ1, REQ3, REQ6, REQ7, REQ10, REQ12

**근거 문서**: `docs/features/proactive/follow-up-confirm-card/spec.md`, `docs/features/proactive/follow-up-confirm-card/design.md` 의 "실행 나누기", "도구 결과", "카드 저장"

- `McpFollowUpTools.userDirected` 는 루트, 대화, 점검 트리 조건을 본 뒤 사람 질문이 있으면 바깥 글 판정(`captureJudge.externalRead` 와 `turnQuestions.followUpReadSince`)으로, 없으면 사람이 없던 실행 표시(`countUnattendedIn`)와 점검 대화가 아님으로 정한다.
- `FollowUpConfirmCards.show(owner, conversationId, rootExecutionId, followUpId)` 는 PR1 이 만들었고 `ConfirmCardOutcome` 의 `SHOWN`, `EXISTS`, `TOO_MANY`, `NOT_OPEN` 을 낸다. 상한과 중복 확인은 그 안에서 한다.
- `FollowUpAgentRequests.finish` 는 `openOf` 에서 찾고(`match`) 하나면 `service.done` 으로 끝낸다. `FollowUpService.list` 는 `PROPOSED` 와 `OPEN` 을 함께 낸다.

## 의도 메모

- 실행을 셋(바로 끝냄, 카드, 바꾸지 않음)으로 나누는 판정을 한 메서드에 두고 `userDirected` 는 그 결과가 바로 끝냄인지로 남긴다. `follow_up_propose` 의 판정은 바뀌지 않는다.
- 카드 실행 조건에 대화 목적이 점검이 아님을 함께 본다(설계 "실행 나누기" 1). 사람 질문이 있는 점검 대화는 지금처럼 `not_directed` 다.
- 찾기를 `FollowUpAgentRequests.locate` 로 빼서 끝내기와 카드가 함께 쓴다. 챙기는 줄에서 못 찾았을 때만 같은 규칙으로 `PROPOSED` 줄을 보고 맞으면 `NOT_ACCEPTED` 다. 결과 record 는 `followup.application.dto` 에 새로 두어 `followup.application` 클래스 수가 늘지 않는다.
- `confirm`, `confirm_exists` 는 오류가 아닌 결과다(설계 DECISION6). `too_many`, `not_accepted` 는 오류 결과다.

## 작업 항목

### 1. `backend/core/src/main/java/com/bifos/assistant/followup/application/dto/FollowUpMatch.java` 신규

`record FollowUpMatch(Status status, List<FollowUpSnapshot> matches)`, `Status` 는 `ONE`, `AMBIGUOUS`, `NOT_FOUND`, `NOT_ACCEPTED`.

### 2. `FollowUpAgentRequests` 의 찾기 분리

- `public FollowUpMatch locate(CurrentUser user, String ref)`: `service.list(user)` 를 한 번 읽어 `OPEN` 줄에 `match` 를 돌리고, 비었으면 `PROPOSED` 줄에 같은 `match` 를 돌려 하나 이상이면 `NOT_ACCEPTED` 다.
- `finish` 는 `locate` 를 쓰고 `ONE` 일 때만 끝낸다. `FollowUpFinish.Status` 에 `NOT_ACCEPTED` 를 더한다.

### 3. `McpFollowUpTools` 의 실행 나누기와 카드 결과

- 실행 종류 판정(바로, 카드, 없음). 카드는 루트이고 대화가 있으며 점검 트리가 아니고, 사람 질문이 있고, 바깥 글을 읽었고, 대화 목적이 점검이 아닌 실행이다.
- `done`: 바로 끝냄은 지금 동작에 `not_accepted` 를 더한다. 카드 실행은 `locate` 뒤 `ONE` 이면 `FollowUpConfirmCards.show` 를 부르고 결과를 `confirm`(성공, `title`, `due_at`), `confirm_exists`(성공), `too_many`(오류), `not_found`(오류, `NOT_OPEN`) 로 바꾼다. `AMBIGUOUS`, `NOT_FOUND`, `NOT_ACCEPTED` 는 바로 끝냄과 같은 결과다.
- 결과 글: `confirm` 과 `confirm_exists` 는 끝내지 않았다는 것, 끝냈다고 말하지 않고 답 아래 카드에서 끝냄을 눌러 달라는 안내, 끝났는지 물으면 `work_tree_list` 를 `column` `finished`, `query` 에 그 제목으로 불러 완료 열의 `state` 로 끝남과 그만둠을 구분한다는 안내를 준다.
- `confirm_exists` 글은 새 카드를 만들지 않았고 앞의 카드에서 누르라고 안내한다. `too_many` 는 나머지를 다시 말해 달라, `not_accepted` 는 제안 카드에서 먼저 받아들여 달라고 안내한다. `not_found` 글에서 받아들이지 않은 제안 문장을 뺀다. 카드 결과는 `done` 처럼 바깥 글 표지로 감싼다.
- `follow_up_done` 도구 설명의 "바로 끝낸다" 와 "끝낸 뒤 /now 링크" 를 `status done` 일 때로 좁히고, 바깥 글을 읽은 대화의 카드 결과와 끝냈다고 말하지 않기, 완료 열 확인 문장을 더한다. 작업 보드 구역 안내(`WorkTreeSection`)는 바꾸지 않는다.

### 4. `backend/app/src/test/java/com/bifos/assistant/mcp/McpFollowUpDirectToolTest.java`

- `assertRoomJudgedExternal` 등 바깥 글을 읽은 사람 메시지 실행의 끝내기 단언을 `confirm` 과 할 일 `OPEN` 유지, 카드 사건 한 줄로 바꾼다.
- 새 사례: 웹 글을 읽은 대화의 끝내기가 카드 사건만 남기고 할 일은 `OPEN` 인지와 결과 글(끝냈다고 말하지 않기, `work_tree_list`, `finished`), 같은 대화의 다음 답(다른 루트 실행)의 끝내기가 `confirm_exists` 이고 사건이 늘지 않는지, 상한을 넘으면 `too_many`, 여럿이면 `ambiguous` 이고 카드 없음, 받아들이지 않은 제안은 바로 끝냄과 카드 실행 모두 `not_accepted`, 바깥 글을 읽은 대화에서도 예약 작업은 `done`, 맡긴 실행과 살펴보기는 `not_directed` 이고 카드가 없음, 점검 목적 대화의 사람 질문 실행은 `not_directed`, 도구 설명의 카드와 완료 열 문장.

### 5. `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java`

`McpFollowUpTools` 생성자에 `FollowUpConfirmCards` 인자가 늘어 `null` 하나를 더한다.

## 검증

```bash
cd backend && java -version 2>&1 | head -1
cd backend && orch slot heavy -- ./gradlew :app:test --tests 'com.bifos.assistant.mcp.McpFollowUpDirectToolTest' --tests 'com.bifos.assistant.mcp.McpFollowUpToolTest' --tests 'com.bifos.assistant.mcp.McpCallerInvariantTest' --tests 'com.bifos.assistant.followup.FollowUpConfirmCardsTest' --tests 'com.bifos.assistant.mcp.McpMemoryToolTest'
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.mcp.application.McpToolCatalogTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/followup/application/dto/FollowUpMatch.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/followup/application/dto/FollowUpFinish.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/followup/application/FollowUpAgentRequests.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpFollowUpTools.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpFollowUpDirectToolTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 |
