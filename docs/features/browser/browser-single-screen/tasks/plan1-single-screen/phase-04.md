# Phase 04. 로그인하는 화면

**Execution profile**: standard

## 목표

잠금 아래 기존 전용 로그인 창을 열고 준비에 실패하면 입력을 중단한다. 인증번호를 기다리는 동안 화면을 보호하고 완료 확인용 문서만 따로 연다.

**범위 외**: 원격 화면 UI와 플러그인의 서비스 이전은 다음 PR에서 맡는다.

## 컨텍스트

**요구사항**: REQ7

**근거 문서**: `docs/features/browser/browser-single-screen/design.md`

## 작업 항목

### 1. 현재 화면 동작 변경

잠금 아래 기존 전용 로그인 창을 열고 준비에 실패하면 입력을 중단한다. 인증번호를 기다리는 동안 화면을 보호하고 완료 확인용 문서만 따로 연다. 설계 검증 표의 해당 사례를 테스트에 먼저 작성한다.

### 2. `backend/core/src/test/java/com/bifos/assistant/browser/login/application/BrowserLoginDriverTest.java` 검증

로그인 잠금 중 다섯 도구를 login_in_progress로 거절하는 테스트를 먼저 추가한 뒤 기존 탭 제외를 대체한다. 다시 열지 못하면 입력 호출이 없고 인증번호 단계에서는 다시 열지 않는다. 완료 확인용 임시 창은 화면 목록에서 뺀다. 기존 로그인 패키지 안에서 구현한다. 문서 교체 이미지 테스트은 다른 문서의 입력 사건 수와 팝업 결과 반환만 본다. PR1은 기존 전용 로그인 창을 유지한다. 전용 브라우저 공간의 세션 공유와 간편 로그인은 별도로 설계한다.

## 검증

```bash
cd backend
orch slot heavy -- ./gradlew :app:test --tests "*McpBrowserTabToolsTest"
orch slot heavy -- ./gradlew :core:test --tests "*BrowserLoginDriverTest" --tests "*BrowserTabControlTest" --tests "*LoginEndCheckTest"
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
| `backend/core/src/main/java/com/bifos/assistant/browser/application/BrowserTabControl.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/BrowserTabControlTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java` | 수정 |
