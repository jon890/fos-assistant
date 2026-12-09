# Phase 01. 연결과 의존성 설치

**Execution profile**: standard

## 목표

연결과 의존성 설치를 구현하고 독립적으로 검증한다.

## 컨텍스트

**요구사항**: REQ1, REQ14

**근거 문서**: `docs/features/browser/browser-service/spec.md`, `docs/features/browser/browser-service/design.md`의 2단계 읽는 동작과 이미지 빌드 절.

## 의도 메모

**범위 외**: 운영 배포와 Control Plane 호출 전환은 후속 PR이 맡는다.

## 작업 항목

### 1. `browser-image/tests/connection.test.ts`의 시나리오를 먼저 작성한다

"가짜 transport에서 새 창이 멈추지 않고 확인 창 명령을 전달하지 않는다". 가짜 연결로 정상과 거절을 재현한다. 실제 Chromium이 필요한 검사는 이미지 검사에 둔다.

### 2. 연결과 의존성 설치

연결할 때 chromium.connectOverCDP에 noDefaults: true와 ConnectOverCDPTransport를 넘긴다. 기존 loopback 연결만 사용하고 브라우저에서 탭 자동 연결을 끄고 생성 알림으로 순서와 부모를 기억한다. 선택한 탭에 명시적으로 붙여 Playwright Page를 얻고 그 탭의 iframe과 worker만 대기 없이 연결한다. Page.handleJavaScriptDialog는 Chromium에 전달하지 않고 요청을 마친다. 연결 마감은 transport를 닫고 다음 호출에서 새로 연결한다. 확인 창 때문에 마감이 지나면 code=timeout, kind=timeout으로 답한다. 실제 연결, 소켓 종료만 chromium_unreachable과 connect 또는 closed로 구분한다. 연결 마감은 요청의 남은 시간과 5초 중 짧은 값이다. 가짜 transport로 timeout과 closed를 구분한다. 기존 ready의 연결 실패 처리와 HTTP CDP 오류의 kind(ECONNREFUSED 등)는 유지한다.

### 3. 통합과 회귀 검사

playwright-core 1.65.2를 정확한 버전으로 고정한다. Docker Node 단계에서 npm ci --omit=dev --ignore-scripts를 실행하고 node_modules만 서비스 옆에 복사한다. 마지막 이미지에는 npm이 없어야 한다. CI와 로컬 검사에서 같은 lockfile을 설치한다. test/repo가 먼저 import하는 protocol.ts는 Node 내장 모듈만 쓴다. Dependabot의 /browser-image npm 항목은 /web과 같은 보안 정책 및 open-pull-requests-limit: 0을 사용한다. 일반 버전 변경에는 이미지 회귀 검사를 적용한다.

## 검증

```bash
npm ci --prefix browser-image --omit=dev --ignore-scripts
node --test browser-image/tests/connection.test.ts
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `browser-image/service/connection.ts` | 신규 |
| `browser-image/Dockerfile` | 수정 |
| `browser-image/package.json` | 신규 |
| `browser-image/package-lock.json` | 신규 |
| `.github/workflows/ci.yml` | 수정 |
| `scripts/dev/check-local.ts` | 수정 |
| `.github/dependabot.yml` | 수정 |
| `browser-image/service/protocol.ts` | 수정 |
| `browser-image/tests/fixtures/service/responses.json` | 수정 |
| `browser-image/tests/service.test.ts` | 수정 |
| `browser-image/tests/connection.test.ts` | 신규 |
