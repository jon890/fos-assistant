# Phase 06. 바뀐 동작을 기능 문서와 ADR 고침 줄에 맞춘다

**Execution profile**: standard

## 목표

설계의 "함께 고치는 문서" 표에서 PR1 줄을 고치고, 이 계획서를 지운다.

**범위 외**: PR2 줄의 문서.

## 컨텍스트

**요구사항**: REQ7(돌려주기 이어 가기를 포함해 앞 phase 의 동작을 문서에 맞춘다)

**근거 문서**: `docs/features/browser/browser-lock/design.md` 의 "함께 고치는 문서"

## 의도 메모

- 지금 동작을 적는 README 와 `flow.md` 는 이 PR 이 바꾼 동작만 고친다.
- 옛 스펙과 설계는 맨 위 고침 줄로 이 기능 설계를 가리킨다.

## 작업 항목

### 1. 기능 문서

함께 보기(스펙, 설계, README, flow), 사용자 브라우저(스펙, flow), 에이전트 브라우저(스펙, flow), 큰 작업 카드(스펙, 설계, flow), 대화 안 로그인(설계, flow), 플러그인 도구 정책 README, `backend/docs/data-schema.md` 의 `user_browser`, 이 기능의 README 와 `flow.md`.
ADR-20261116 / browser-lock, ADR-20261205 / browser-turn 의 개정 표시와 ADR-20261208 두 건의 "아직 구현하지 않았다" 정리, 이 계획이 바꾼 배치(`browser.lock`, `connector.browserlock`, 기다리는 승인의 자리)를 `design.md` 에 맞춘다.

### 2. 계획서 삭제

`docs/features/browser/browser-lock/tasks/browser-lock-pr1/` 를 지운다.

## 검증

```bash
node scripts/dev/check-local.ts --fast
node --test test/repo/doc-files.test.ts
```

**테스트 예외**: 문서만 바꾼다. 저장소 문서 검사를 돌린다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `docs/features/browser/browser-cowork/spec.md` | 수정 |
| `docs/features/browser/browser-cowork/design.md` | 수정 |
| `docs/features/browser/browser-cowork/README.md` | 수정 |
| `docs/features/browser/browser-cowork/flow.md` | 수정 |
| `docs/features/browser/user-browser/spec.md` | 수정 |
| `docs/features/browser/user-browser/flow.md` | 수정 |
| `docs/features/browser/agent-browser/spec.md` | 수정 |
| `docs/features/browser/agent-browser/flow.md` | 수정 |
| `docs/features/agent/multi-task-card/spec.md` | 수정 |
| `docs/features/agent/multi-task-card/design.md` | 수정 |
| `docs/features/agent/multi-task-card/flow.md` | 수정 |
| `docs/features/browser/in-chat-login/design.md` | 수정 |
| `docs/features/browser/in-chat-login/flow.md` | 수정 |
| `docs/features/connectors/connector-policy/README.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/browser/browser-lock/README.md` | 수정 |
| `docs/features/browser/browser-lock/flow.md` | 신규 |
