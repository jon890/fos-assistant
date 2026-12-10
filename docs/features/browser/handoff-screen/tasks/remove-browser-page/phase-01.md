# Phase 01. 서버의 알림 줄 링크를 브라우저 칸으로 바꾼다

**Execution profile**: standard

## 목표

사용자가 비서의 브라우저 사용을 꺼 둔 때 서버가 남기는 알림 줄과 비서 도구 거절 결과의 링크가 없어질 `/browser` 대신 "외부 서비스 연결" 화면의 브라우저 칸(`/connections#browser`)을 가리키게 한다.

**범위 외**: 웹이 그 링크를 단추로 그리는 것(phase 02). 이미 저장된 옛 줄은 고치지 않는다(설계 DECISION8).

## 컨텍스트

**요구사항**: REQ10

**근거 문서**: `docs/features/browser/handoff-screen/spec.md`, `docs/features/browser/handoff-screen/design.md` 의 "\"외부 서비스 연결\" 화면의 브라우저 칸(2번)"

- `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/ConversationBrowserRefusals.java` 의 `USER_OFF` 글이 `"비서가 내 브라우저를 쓰지 않게 꺼 두셨어요. [내 브라우저 설정](/browser)"` 이다.
- `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/BrowserToolAccess.java` 의 `refusal` 이 `USER_OFF` 일 때 `link` 에 `/browser` 를 넣는다. `OFF_REASONS` 의 모델 안내 글(link 의 화면에서 스위치를 켜라는 안내)은 그대로 맞으므로 바꾸지 않는다.

## 의도 메모

- 링크 글은 "브라우저 설정" 이다. 화면 이름 "내 브라우저" 가 없어지므로 쓰지 않는다(설계 DECISION8).

## 작업 항목

### 1. `ConversationBrowserRefusals` 의 `USER_OFF` 글

끝맺음을 `[브라우저 설정](/connections#browser)` 로 바꾼다. 앞 문장은 그대로다.

### 2. `BrowserToolAccess.refusal` 의 `link`

`/connections#browser` 로 바꾼다.

### 3. 테스트

- `ConversationBrowserRefusalsTest` 의 기대 글을 새 끝맺음으로 바꾼다.
- 새 `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/BrowserToolAccessTest.java`: 모든 의존을 mock 으로 두고 `refusal(caller, USER_OFF)` 의 `link` 가 `/connections#browser` 이고 알림을 한 번 남기는지, `ADMIN_OFF` 는 `link` 가 없는지 본다. `@DisplayName` 은 한국어다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*ConversationBrowserRefusalsTest' --tests '*BrowserToolAccessTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/ConversationBrowserRefusals.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/BrowserToolAccess.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/connector/handoff/application/ConversationBrowserRefusalsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/BrowserToolAccessTest.java` | 신규 |
