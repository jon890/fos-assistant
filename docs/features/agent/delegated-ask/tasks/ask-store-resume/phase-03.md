# Phase 03. ADR 과 문서

**Execution profile**: standard

## 목표

질문을 MCP 도구로 올리고 같은 session 의 다시 실행으로 답을 받는다는 결정을 ADR 로 남기고, 질문 칸과 줄 상태, 알림 종류를 책임 문서에 적는다.

**범위 외**: 다른 PR 이 바꿀 문서(PR2 의 손자 전이, PR4 의 대화와 대기열, PR5 의 먼저 살펴보기)는 고치지 않는다.

## 컨텍스트

**요구사항**: REQ4

**근거 문서**: `docs/features/agent/delegated-ask/design.md` 의 "함께 고치는 문서"(PR1 줄)와 "결정"

## 작업 항목

### 1. `backend/docs/adr/ADR-20261205-delegated-ask.md` 와 ADR 목록

ADR-026 을 부분 대체한다. 루트 `docs/adr/INDEX.md` 의 ADR-026 상태 칸과 `backend/docs/adr/INDEX.md` 에 줄을 더한다.

### 2. `backend/docs/data-schema.md` 의 `agent_execution` 과 암호화 칸 표, 대화 정리

### 3. 큰 작업 카드 설계의 "하위 작업의 상태", "멈춤과 조용한 이어 가기", "카드 응답"과 스펙 DECISION12 의 고침 줄

### 4. 알림 종류 표(`docs/features/proactive/attention/README.md`)와 이 기능 README

## 검증

```bash
node scripts/dev/check-local.ts --fast
```

**테스트 예외**: 문서만 바꾼다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/docs/adr/ADR-20261205-delegated-ask.md` | 신규 |
| `backend/docs/adr/INDEX.md` | 수정 |
| `docs/adr/INDEX.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/agent/multi-task-card/design.md` | 수정 |
| `docs/features/agent/multi-task-card/spec.md` | 수정 |
| `docs/features/proactive/attention/README.md` | 수정 |
| `docs/features/agent/delegated-ask/README.md` | 수정 |
