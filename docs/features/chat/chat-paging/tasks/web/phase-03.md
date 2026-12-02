# Phase 03. 브라우저 테스트 이전과 새 흐름 테스트, 문서

**Execution profile**: standard

## 목표

옛 경로를 가로채던 브라우저 테스트를 새 경로와 응답 형식으로 옮기고, 나눠 받기 흐름을 모바일 크기에서 지킨다. 지금 동작 문서를 맞춘다.

**범위 외**: 옛 조회 제거(deferred).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ3, REQ4, REQ5, REQ6, REQ8

**근거 문서**: `docs/features/chat/chat-paging/design.md` 의 "검증 전략", `web/test/browser/README.md`

- 타이밍에 기대지 않는다(rule-60). 요청 수와 화면 상태를 기다린다.
- 가짜 응답 모양은 실제 서버 응답과 같아야 한다(rule-64).

## 작업 항목

### 1. `web/test/browser/message-pages.ts` 신규 공용 도우미

배열을 페이지 응답으로 감싸고 커서별로 잘라 주는 가로채기.

### 2. 기존 spec 이전

`**/api/chat/conversations/*/messages` 를 가로채던 spec 을 새 경로로 옮긴다.

### 3. `web/test/browser/chat-paging.spec.ts` 신규

처음 30개, 위로 스크롤해 앞선 기록 붙음과 위치 유지, 실패 뒤 "다시 시도", 원문 이동과 구간 채우기, 대화 전환 중 응답 버림, 앞 페이지에 "새 메시지" 가 켜지지 않음.

### 4. 문서

`docs/features/chat/chat-paging/README.md`, `docs/features/chat/chat/README.md`, `docs/features/chat/chat-reference/design.md`, `docs/features/chat/mobile-default-chat/README.md`.

## 검증

```bash
cd web && pnpm test:browser test/browser/chat-paging.spec.ts
cd web && pnpm test:browser test/browser/chat-reply.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/test/browser/message-pages.ts` | 신규 |
| `web/test/browser/chat-paging.spec.ts` | 신규 |
| `web/test/browser/chat-reply.spec.ts` | 수정 (옛 경로 가로채기 이전, 다른 spec 도 같은 방식) |
| `docs/features/chat/chat-paging/README.md` | 수정 |
| `docs/features/chat/chat/README.md` | 수정 |
| `docs/features/chat/chat-reference/design.md` | 수정 |
| `docs/features/chat/mobile-default-chat/README.md` | 수정 |
