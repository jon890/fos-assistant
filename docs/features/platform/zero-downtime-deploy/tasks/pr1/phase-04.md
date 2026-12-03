# Phase 04. 화면 안내와 문서

**Execution profile**: standard

## 목표

화면이 `SERVICE_UPDATING` 을 업데이트 중 안내로 보이고, 웹 서버가 Control Plane 연결 거절을 같은 코드로 바꾼다. 기능 README 와 전역 문서를 지금 동작으로 맞춘다.

**범위 외**: 서버 동작(phase 1~3).

## 컨텍스트

**요구사항**: REQ1

**근거 문서**: `docs/features/platform/zero-downtime-deploy/design.md` 의 "화면", "문서 변경"

- 문구 표는 `web/src/components/error-message.ts` 다.
- `web/src/lib/control-plane.ts` 의 `requestControlPlane` 은 연결 실패를 던지고 라우트가 502 로 바꾼다. `forwardControlPlane` 은 502 결과를 돌려준다. 연결 거절(`ECONNREFUSED`)만 409 `SERVICE_UPDATING` 결과로 바꾼다.
- `web/src/components/chat/use-conversation-send.ts` 는 4xx 를 시작 전 거절로 다룬다. 이 코드를 대기 메시지로 넣지 않는지 테스트로 확인한다.

## 작업 항목

### 1. 문구와 연결 거절

### 2. 문서

기능 README(상태와 지금 동작), `backend/docs/data-schema.md` 의 `deploy_pause`, `docs/self-hosting.md` 의 운영 토큰 환경 변수, `docs/features/chat/chat/README.md` 의 기동 정리 줄, `docs/features/proactive/attention/README.md` 의 알림 종류. 영역 목록은 `node scripts/docs/move-features.ts` 로 다시 만든다.

### 3. 테스트

`web/test/node/control-plane.test.ts` 가 연결 거절이 409 `SERVICE_UPDATING` 이 되고 그 밖의 연결 실패는 그대로임을 본다.

## 검증

```bash
cd web && node --test test/node/control-plane.test.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/error-message.ts` | 수정 |
| `web/src/lib/control-plane.ts` | 수정 |
| `web/test/node/control-plane.test.ts` | 수정 |
| `docs/features/platform/zero-downtime-deploy/README.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/self-hosting.md` | 수정 |
| `docs/features/chat/chat/README.md` | 수정 |
| `docs/features/proactive/attention/README.md` | 수정 |
