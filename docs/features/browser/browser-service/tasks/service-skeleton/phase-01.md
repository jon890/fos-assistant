# Phase 01. 서비스 본체: 서명 확인, 두 동작, 동작 기록

**Execution profile**: standard

## 목표

`browser-image/service/` 에 node 내장 모듈만 쓰는 HTTP 서비스를 만든다. 서명이 맞는 요청만 `ready` 와 `startup.trim` 을 돌리고 동작마다 기록 한 줄을 남긴다.

**범위 외**: 시작 스크립트가 서비스를 띄우고 열쇠를 넘기는 일(phase 2), 이미지 검사(phase 3), Control Plane(2번 PR).

## 컨텍스트

**요구사항**: REQ9, REQ11

**근거 문서**: `docs/features/browser/browser-service/spec.md`, `docs/features/browser/browser-service/design.md` 의 "주소", "열쇠", "인증", "요청과 응답", "동작 기록"

- 이미지의 node 가 타입 제거로 바로 실행한다. `enum` 처럼 지울 수 없는 문법을 쓰지 않고 import 는 `.ts` 확장자를 붙인다(`browser-image/entrypoint.ts` 머리말).
- `startup.trim` 의 규칙은 `backend/core/src/main/java/com/bifos/assistant/browser/infra/RestoredTabCleanup.java` 와 `HttpCdpTargets.java` 그대로다(`page` 만 보고, `about:blank` 하나를 남기며, 없으면 `PUT /json/new?about:blank`, 0.5초 간격 세 번).
- 거절 로그의 묶음 방식은 `browser-image/cdp-relay.ts` 의 `CloseLog` 를 따른다.

## 의도 메모

- 열쇠 파일 형식은 32바이트의 base64 한 줄이다. Control Plane(2번 PR)이 같은 형식으로 쓴다. 견본 파일의 서명 예시가 그 계약이다.
- 마감 시간 머리는 받은 때부터의 밀리초 길이다. 서명에 들어가므로 바꾸면 `bad_auth` 다.

## 작업 항목

### 1. `browser-image/service/protocol.ts`

동작 이름 목록 `OPERATIONS`, 원인 code 목록, 부른 쪽 형식, 머리 이름, 열쇠 파생(`auth`, `seal`), 요청과 응답 서명 문자열과 HMAC 함수.

### 2. `browser-image/service/auth.ts`

`RequestVerifier`: 열쇠 없음 `no_key`, 서명 불일치 `bad_auth`, 시각 60초 밖이나 뜬 시각 앞, 이미 본 한 번만 쓰는 값은 `stale_request`. 한 번만 쓰는 값은 시각+60초까지 기억한다.

### 3. `browser-image/service/action-log.ts`

`.fos-service/log/actions-<UTC 날짜>-<순번>.jsonl`, 정한 칸만 쓰기, 2MiB 넘으면 다음 순번, 7일 지난 날짜 파일 지우기, 16MiB 넘으면 오래된 파일부터 지우기, 폴더가 링크면 쓰지 않기, 쓰기 실패는 종류만 오류 출력.

### 4. `browser-image/service/operations.ts`, `browser-image/service/server.ts`

`ready`(서비스 이름, 동작 목록, Chromium loopback CDP 응답 여부), `startup.trim`. 서버는 허용 주소의 연결만 받고 loopback 은 `GET /health` 하나만 받는다. 열쇠는 fd 3 에서 읽는다.

### 5. 견본과 테스트

`browser-image/tests/fixtures/service/` 에 응답과 서명 견본, `browser-image/tests/service.test.ts` 에 REQ9, REQ11 단위 테스트. `scripts/ci/ci-paths.mjs` 에 견본 폴더가 바뀌면 backend 를 돌리는 규칙과 `scripts/ci/ci-paths.test.ts` 확인.

### 6. critic 보완

- 원인 code 일곱 모두와 실패 응답 모양(주소, 예외 메시지 없음)을 테스트하고 `responses.json` 견본과 대조한다. 마감이 지나면 `timeout` 이다.
- loopback 연결은 `GET /health` 만 통하고 `/v1/ready` 는 닫힌다. 허용 주소가 아닌 연결은 읽지 않고 닫는다.
- 기록: 뜰 때와 날짜가 바뀔 때 7일 정리, 오늘 파일은 남음, 파일 권한 0600, 거절된 요청과 살아 있음 확인은 줄을 남기지 않음.
- `ci-paths.mjs` 의 견본 규칙은 `/^browser-image\//` 규칙보다 위에 둔다(처음 맞는 규칙만 쓴다).

## 검증

```bash
node --test browser-image/tests/service.test.ts browser-image/tests/entrypoint.test.ts browser-image/tests/relay.test.ts
node --test scripts/ci/ci-paths.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `browser-image/service/protocol.ts` | 신규 |
| `browser-image/service/auth.ts` | 신규 |
| `browser-image/service/action-log.ts` | 신규 |
| `browser-image/service/operations.ts` | 신규 |
| `browser-image/service/server.ts` | 신규 |
| `browser-image/tests/service.test.ts` | 신규 |
| `browser-image/tests/fixtures/service/signing.json` | 신규 |
| `scripts/ci/ci-paths.mjs` | 수정 |
| `scripts/ci/ci-paths.test.ts` | 수정 |
