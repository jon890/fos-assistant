# Phase 01. 열쇠와 서명, 서비스 클라이언트

**Execution profile**: deep

## 목표

Control Plane 이 컨테이너마다의 열쇠를 만들고, 이미지 서비스와 같은 글로 요청을 서명해 보내고 응답의 서명을 확인하는 부품을 새 하위 기능 `browser.service` 에 만든다. 이 phase 는 아직 켜기와 되살리기에 연결하지 않는다.

**범위 외**: 열쇠 파일 쓰기와 컬럼(phase 02), 켜기 연결(phase 03), 버전 맞추기 진입점(phase 04).

## 컨텍스트

- 서명 형식, 머리 이름, 동작 목록, 원인 code 의 원본은 `browser-image/service/protocol.ts` 다. 서버 쪽은 같은 글을 만들어야 한다.
  - 컨테이너 열쇠 = HMAC-SHA256(서버 비밀값, `"container:" + 컨테이너 번호`), 서명 열쇠 = HMAC-SHA256(컨테이너 열쇠, `"auth"`), 봉인 열쇠 = HMAC-SHA256(컨테이너 열쇠, `"seal"`).
  - 요청 서명 글은 `v1`, 메서드, 경로, 부른 쪽, 시각, 마감, 한 번만 쓰는 값, 본문 SHA-256(hex) 을 줄바꿈으로 이은 것이고 서명은 hex 다.
  - 응답 서명 글은 `v1`, 한 번만 쓰는 값, 상태 코드, 본문 SHA-256(hex) 이다. 머리는 `x-fos-time`, `x-fos-nonce`, `x-fos-caller`, `x-fos-deadline`, `x-fos-signature` 다.
  - 한 번만 쓰는 값은 `^[A-Za-z0-9_-]{16,64}$`, 부른 쪽은 1단계에서 `system` 만 쓴다.
  - `no_key`, `bad_auth` 응답에는 서명이 없다. 서명이 없거나 다른 응답은 닿지 못한 것으로만 본다.
- 서비스 주소는 CDP 주소의 호스트에 CDP 포트 더하기 2 다(`servicePort`).
- 서버 비밀값은 `crypto.domain.ServerSecrets` 로 읽고 쓴다. 처음 쓸 때 만드는 본보기는 `connector/oauth/application/ConnectorOAuthSigner.java` 다. KEK 가 없으면(`available()` 거짓) 값을 메모리에만 둔다.
- `browser.application` 패키지는 클래스 수 상한에 닿아 있다. 새 클래스는 모두 `com.bifos.assistant.browser.service` 아래 역할 패키지에 둔다.
- 견본 `browser-image/tests/fixtures/service/signing.json`, `responses.json` 을 테스트가 그대로 읽는다. Gradle 테스트의 작업 폴더는 `backend` 다(`backend/build.gradle.kts` 의 `workingDir`). 견본을 읽는 도우미는 작업 폴더에서 위로 올라가며 `browser-image/tests/fixtures/service/` 를 찾는다.

**요구사항**: REQ9, REQ10

**근거 문서**: `docs/features/browser/browser-service/spec.md`, `docs/features/browser/browser-service/design.md` 의 "열쇠", "인증", "요청과 응답", "서비스가 죽었을 때의 Control Plane"

## 의도 메모

- HTTP 는 JDK `java.net.http.HttpClient` 로 보낸다. 요청마다 마감이 달라 요청별 timeout 이 필요하다(rule-54).
- 서명 계산과 전송을 나눈다. 전송은 포트 뒤에 두어 클라이언트의 다시 보내기를 대역으로 테스트한다.
- 비밀값, 열쇠, 서명은 로그와 예외 메시지에 넣지 않는다.

## 작업 항목

### 1. `browser.service.domain` 의 열쇠와 서명

- `ServiceOperation` enum: `READY("ready", "GET", true)`, `STARTUP_TRIM("startup.trim", "POST", true)`. 칸은 이름, 메서드, 다시 보내도 되는지다. `path()` 는 `/v1/<이름>` 이다.
- `ServiceKeys`: `containerKey(byte[] secret, String containerId)`, `authKey(byte[] containerKey)`, `sealKey(byte[] containerKey)`, `keyLine(byte[] containerKey)`(base64 한 줄).
- `ServiceSignature`: `request(byte[] authKey, method, path, caller, time, deadline, nonce, byte[] body)`, `response(byte[] authKey, nonce, int status, byte[] body)`, `matches(expected, actual)`(시간을 고르게 들여 비교).

### 2. `browser.service.application` 의 비밀값과 클라이언트

- `BrowserServiceSecret`: 서버 비밀값 이름 `browser_service`. `secret()` 은 저장소에 값이 있으면 읽고, 없으면 32바이트를 만들어 쓴 뒤 돌려준다. KEK 가 없으면 프로세스 메모리의 값을 돌려준다. `persistent()` 는 KEK 가 있는지다.
- `application.port.BrowserServiceTransport`: `Optional<ServiceResponse> send(ServiceRequest)`. 닿지 못하면 비어 있다.
- `application.dto.ServiceRequest`, `ServiceResponse`, `ServiceReply`(성공 결과, 서명이 확인된 실패 code, 닿지 못함).
- `BrowserServiceClient.call(ServiceOperation, String containerId, URI cdp, Duration deadline, boolean awaitRestart)`:
  - 서명해 한 번 보낸다. 응답의 서명이 없거나 다르면 닿지 못함이다.
  - 닿지 못했고 `awaitRestart` 이며 다시 보내도 되는 동작이면, `ready` 가 서명이 확인된 응답을 줄 때까지 `assistant.browser.service-restart-wait`(기본 10초)까지 0.5초 간격으로 기다렸다가 새 서명으로 한 번 다시 보낸다.
- `BrowserProperties` 에 `serviceRestartWait` 를 더하고 `application.yml` 에 기본값 `10s` 를 둔다. 생성자를 부르는 테스트를 모두 맞춘다(`git grep -l "new BrowserProperties("`).

### 3. `browser.service.infra.HttpBrowserServiceTransport`

JDK HTTP 클라이언트로 보낸다. 연결 timeout 2초, 요청 timeout 은 마감에 1초를 더한 값이다. 실패는 종류만 debug 로그에 남긴다.

### 4. 테스트

- `ServiceKeysTest`, `ServiceSignatureTest`(core): 견본의 값과 같은지, 컨테이너 번호가 다르면 열쇠가 다른지.
- `BrowserServiceSecretTest`(core): 처음에 만들어 저장하고 다시 읽으면 같다. KEK 가 없으면 저장소에 쓰지 않고 같은 프로세스에서는 같은 값이다.
- `BrowserServiceClientTest`(core): 전송 대역으로 서명 머리, 응답 서명 확인(다름과 없음), `no_key`, `bad_auth` 를 닿지 못함으로 보는 것, 다시 보내기(한 번만, 새 한 번만 쓰는 값), `awaitRestart` 가 거짓이면 기다리지 않는 것.
- `HttpBrowserServiceTransportTest`(core): JDK `HttpServer` 대역이 견본 `responses.json` 의 모양으로 답하고 Java 서명 코드로 요청을 확인한다. 다른 열쇠는 서명 없는 `bad_auth` 로, 60초를 벗어난 시각은 서명한 `stale_request` 로 거절한다. 클라이언트는 앞의 것을 닿지 못함으로, 뒤의 것을 서명이 확인된 실패 code 로 돌려준다. 클라이언트를 새로 만든 뒤에도 같은 컨테이너 번호로 `ready` 가 통한다.
- `test/repo/browser-service-operations.test.ts`: `ServiceOperation.java` 의 동작 이름과 메서드, 다시 보내기 표시가 `protocol.ts` 의 `OPERATIONS`, `RETRYABLE` 안에 있는지 본다.

## 검증

```bash
(cd backend && orch slot heavy -- ./gradlew :core:test --tests '*ServiceKeysTest' --tests '*ServiceSignatureTest' --tests '*BrowserServiceSecretTest' --tests '*BrowserServiceClientTest' --tests '*HttpBrowserServiceTransportTest' --tests '*BrowserPropertiesTest')
node --test test/repo/browser-service-operations.test.ts
(cd backend && orch slot heavy -- ./gradlew compileTestJava)
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/browser/service/domain/ServiceOperation.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/service/domain/ServiceKeys.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/service/domain/ServiceSignature.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/service/application/BrowserServiceSecret.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/service/application/BrowserServiceClient.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/service/application/port/BrowserServiceTransport.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/service/application/dto/ServiceRequest.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/service/application/dto/ServiceResponse.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/service/application/dto/ServiceReply.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/service/infra/HttpBrowserServiceTransport.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/browser/config/BrowserProperties.java` | 수정 (`serviceRestartWait`) |
| `backend/core/src/main/resources/application.yml` | 수정 (기본값) |
| `backend/**/src/test/**/*.java` | 신규/수정 (새 테스트와 `BrowserProperties` 생성자 호출) |
| `test/repo/browser-service-operations.test.ts` | 신규 |
