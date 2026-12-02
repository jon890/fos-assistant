# Phase 03. 웹 문구와 문서

**Execution profile**: standard

## 목표

카드가 `relogging` 안내를 그리고, 알림 `SAVED_LOGIN_BLOCKED` 가 "내 브라우저" 로 간다. 기능 README, 설계, ADR, Hermes 계약을 지금 동작에 맞춘다.

**범위 외**: 승인한 주문서 채우기.

## 컨텍스트

**요구사항**: REQ4, REQ15

**근거 문서**: `docs/features/browser/in-chat-login/design.md`, `docs/adr/ADR-20261111-connector-handoff.md`, `hermes/docs/hermes-contract.md`

## 의도 메모

- 웹의 `safeLoginCardState` 는 모르는 `notice` 를 받으면 상태 전체를 버리므로 `relogging` 을 먼저 더한다.

## 작업 항목

### 1. 웹

`web/src/lib/handoff-login.ts` 에 `relogging` 과 문구를 더하고, `use-login-card.ts` 가 `relogging` 동안 2초마다 다시 읽어 끝나면 닫히거나 그 단계로 바뀌게 한다. `web/src/lib/notification.ts` 에 `SAVED_LOGIN_BLOCKED` 와 갈 곳 `SAVED_LOGINS`(`/browser`)를 더한다.

### 2. 문서

기능 README 의 지금 동작과 남은 범위(주문서 채우기), 설계의 고친 줄(보안문자 화면은 막지 않음, 응답을 쓰지 못한 때의 한계, 2026-12-02 기본 막는 목록이 없어진 뒤 `BlockedSites.loginBlocked` 와 그룹 설정이 로그인 저장과 자동 입력을 막는다는 표현), ADR-20261111 의 알리는 곳 행, Hermes 계약과 fos-ctx README 의 로그인 넘기기 대기, data-schema 의 닫은 까닭과 알림 갈 곳.

### 3. 테스트

`web/test/unit/handoff-login.test.ts` 에 `relogging` 상태와 문구, `web/test/unit/notification.test.ts` 에 새 알림의 갈 곳을 더한다.

## 검증

```bash
cd web && node --test test/unit/handoff-login.test.ts test/unit/notification.test.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/handoff-login.ts` | 수정 |
| `web/src/lib/notification.ts` | 수정 |
| `web/src/components/chat/use-login-card.ts` | 수정 |
| `hermes/plugins/fos-ctx/README.md` | 수정 |
| `web/test/unit/handoff-login.test.ts` | 수정 |
| `web/test/unit/notification.test.ts` | 수정 |
| `docs/features/browser/in-chat-login/README.md` | 수정 |
| `docs/features/browser/in-chat-login/design.md` | 수정 |
| `docs/adr/ADR-20261111-connector-handoff.md` | 수정 |
| `hermes/docs/hermes-contract.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
