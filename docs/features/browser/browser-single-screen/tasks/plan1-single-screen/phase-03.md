# Phase 03. 일 끝의 창 닫기와 상한

**Execution profile**: standard

## 목표

사람 차지와 붙잡기를 확인하고 창 닫기를 마친 뒤 다음 차례를 준다. 켜거나 끄면 창 기록을 비운다.

**범위 외**: 원격 화면 UI와 플러그인의 서비스 이전은 다음 PR에서 맡는다.

## 컨텍스트

**요구사항**: REQ3, REQ5, REQ10

**근거 문서**: `docs/features/browser/browser-single-screen/design.md`

## 작업 항목

### 1. 현재 화면 동작 변경

사람 차지와 붙잡기를 확인하고 창 닫기를 마친 뒤 다음 차례를 준다. 켜거나 끄면 창 기록을 비운다. 설계 검증 표의 해당 사례를 테스트에 먼저 작성한다.

### 2. `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserHtmlReadTest.java` 검증

창 닫기가 끝난 뒤 다음 차례를 주고 사람 차지와 붙잡힌 동안은 창을 닫지 않는다. 상한, 임시 문서 제외와 재시작 정리도 검사한다.

## 검증

```bash
cd backend
orch slot heavy -- ./gradlew :core:test --tests "*BrowserCurrentScreenTest" --tests "*BrowserTurnsTest" --tests "*BrowserHtmlReadTest" --tests "*RestoredTabCleanupTest"
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserHtmlRead.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/infra/RestoredTabCleanup.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserTurns.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserHtmlReadTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/infra/RestoredTabCleanupTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserCurrentScreen.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserCurrentScreenTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/browser/lock/application/BrowserTurnsTest.java` | 수정 |
