# Phase 02. 화면이 넘어간 때와 붙잡기

**Execution profile**: standard

## 목표

화면 인계 시간을 조건부 갱신한다. 카드와 승인의 유효 시각을 검사하고 차례 획득과 승인 실행 사이에도 화면이 바뀌지 않았는지 검사한다.

**범위 외**: 원격 화면 UI와 플러그인의 서비스 이전은 다음 PR에서 맡는다.

## 컨텍스트

**요구사항**: REQ6

**근거 문서**: `docs/features/browser/browser-single-screen/design.md`

## 작업 항목

### 1. 현재 화면 동작 변경

화면 인계 시간을 조건부 갱신한다. 카드와 승인의 유효 시각을 검사하고 차례 획득과 승인 실행 사이에도 화면이 바뀌지 않았는지 검사한다. 설계 검증 표의 해당 사례를 테스트에 먼저 작성한다.

### 2. `backend/core/src/test/java/com/bifos/assistant/browser/domain/UserBrowserTest.java` 검증

정상 경로와 설계 검증 표의 실패 사례를 추가한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests "*BrowserTurnsTest"
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/core/src/main/java/com/bifos/assistant/browser/domain/UserBrowser.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/infra/UserBrowserRepository.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserHumanCharge.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserOwnership.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserTurnLine.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserTurnSeats.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/lock/application/BrowserTurns.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/domain/UserBrowserTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/lock/application/BrowserTurnsTest.java` | 수정 |
