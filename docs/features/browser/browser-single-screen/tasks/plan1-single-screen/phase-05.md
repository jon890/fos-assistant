# Phase 05. 플러그인 창과 원격 화면 호환

**Execution profile**: standard

## 목표

중계 호출과 지킬 창을 따라 현재 창을 고른다. 원격 화면은 지금 창을 따르고 이전 웹이 읽는 사건 형식을 유지한다.

**범위 외**: 원격 화면 UI와 플러그인의 서비스 이전은 다음 PR에서 맡는다.

## 컨텍스트

**요구사항**: REQ8

**근거 문서**: `docs/features/browser/browser-single-screen/design.md`

## 작업 항목

### 1. 현재 화면 동작 변경

중계 호출과 지킬 창을 따라 현재 창을 고른다. 원격 화면은 지금 창을 따르고 이전 웹이 읽는 사건 형식을 유지한다. 설계 검증 표의 해당 사례를 테스트에 먼저 작성한다.

### 2. `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserScreenSessionAgentTabTest.java` 검증

중계가 살아 있는 동안 그 창이 지금 화면이고 연결이 끝나면 앞 창으로 돌아간다. 방치한 창은 일 끝에 닫고 넘기기나 승인에서 지키는 창은 남긴다. 원격 화면의 tab 입력을 무시해도 hold 사건과 tabs의 agent 칸은 기존 단언을 유지한다.

## 검증

```bash
cd backend
orch slot heavy -- ./gradlew :core:test --tests "*BrowserGatewayTest" --tests "*BrowserScreenSessionAgentTabTest"
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserAgentTabs.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserGateway.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserLeftTabs.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserScreenSession.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserScreenTabs.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserScreenSessionAgentTabTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserGatewayTest.java` | 수정 |
