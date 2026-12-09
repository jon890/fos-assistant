# Phase 04. 로그인하는 화면

**Execution profile**: standard

## 목표

잠금 아래 창을 다시 열고 실패하면 입력을 중단한다. 인증번호를 기다리는 동안 화면을 보호하고 완료 확인용 문서만 따로 연다.

**범위 외**: 원격 화면 UI와 플러그인의 서비스 이전은 다음 PR에서 맡는다.

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/browser/browser-single-screen/design.md`

## 작업 항목

### 1. 현재 화면 동작 변경

잠금 아래 창을 다시 열고 실패하면 입력을 중단한다. 인증번호를 기다리는 동안 화면을 보호하고 완료 확인용 문서만 따로 연다. 설계 검증 표의 해당 사례를 테스트에 먼저 작성한다.

### 2. `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginDriverTest.java` 검증

정상 경로와 설계 검증 표의 실패 사례를 추가한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests "*BrowserLoginDriverTest"
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserLoginDriver.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/BrowserRelogin.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginEndCheck.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/ProviderRelogin.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/dto/LoginTab.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginDriverTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/application/LoginEndCheckTest.java` | 수정 |
