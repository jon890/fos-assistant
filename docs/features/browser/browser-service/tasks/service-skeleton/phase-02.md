# Phase 02. 시작 스크립트: 열쇠 파일과 서비스 다시 띄우기

**Execution profile**: standard

## 목표

시작 스크립트가 Chromium 을 띄우기 전에 열쇠 파일을 읽고 지우며, 서비스를 네 번째 자식으로 띄워 따로 다시 띄우고, 거듭 죽으면 76 으로 끝낸다.

**범위 외**: 서비스 본체(phase 1), 이미지 검사(phase 3).

## 컨텍스트

**요구사항**: REQ9, REQ10, REQ13

**근거 문서**: `docs/features/browser/browser-service/design.md` 의 "서비스 프로세스와 수명", "열쇠"

- 지금 테스트 대역은 `browser-image/tests/entrypoint.test.ts` 의 `FakeChild` 와 `EntrypointHost` 다.

## 의도 메모

- 열쇠 파일이 없거나 `.fos-service` 가 링크이면 열쇠 없이 간다. 서비스는 모든 동작을 `no_key` 로 거절하고 다른 자식은 그대로 돈다(REQ13).
- 다시 띄우는 간격 0.5초, 1초, 2초. 2초마다 살아 있음 확인, 연달아 3번 답이 없으면 강제로 끝낸다. 10분 안에 3번 죽으면 76.

## 작업 항목

### 1. `browser-image/entrypoint.ts`

`readServiceKey`, `ServiceSupervisor`, `SERVICE_FAILED = 76`, 끄는 순서(Chromium 다음 서비스). `EntrypointHost` 에 서비스 띄우기와 살아 있음 확인, 시계를 더한다.

### 2. `browser-image/Dockerfile`

서비스 폴더 복사, 서비스 실행 인자.

### 3. `browser-image/tests/entrypoint.test.ts`

열쇠 파일을 읽고 지운 뒤 Chromium 을 띄우는지, 링크 폴더를 따라가지 않는지, 서비스가 끝나면 다른 자식을 끄지 않고 다시 띄우는지, 답이 없으면 강제로 끝내는지, 10분 안에 3번이면 76 으로 끝나고 Chromium 을 먼저 끄는지.

### 4. critic 보완

- 열쇠 파일 모양이 틀리면 지우고 열쇠 없이 간다. 열쇠는 대역 `spawnService` 가 받은 값으로 확인한다.
- Chromium 이나 중계가 끝나면 서비스도 끄는지, 다시 띄우는 간격이 0.5초, 1초, 2초인지 테스트한다.
- `entrypoint.ts` 의 프로세스 수 계산 주석에 서비스 몫을 더한다.

## 검증

```bash
node --test browser-image/tests/service.test.ts browser-image/tests/entrypoint.test.ts browser-image/tests/relay.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `browser-image/entrypoint.ts` | 수정 |
| `browser-image/Dockerfile` | 수정 |
| `browser-image/tests/entrypoint.test.ts` | 수정 |
