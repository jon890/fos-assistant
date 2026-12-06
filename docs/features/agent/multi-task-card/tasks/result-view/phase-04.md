# Phase 04. 함께 고치는 문서

**Execution profile**: standard

## 목표

설계 "함께 고치는 문서" 표의 PR2-3 줄과 기능 README 를 지금 동작에 맞춘다.

**범위 외**: 코드.

## 컨텍스트

고칠 문서는 `docs/features/agent/multi-task-card/design.md` 의 "함께 고치는 문서" 표에서 PR 칸이 PR2-3 이거나 PR2 인 줄이다. 기능 README 는 지금 동작만 적는다(ADR-20261102 / feature-loop). 상태 줄을 바꾸면 영역 목록을 다시 만든다.

**요구사항**: REQ11, REQ12, REQ13

**근거 문서**: `docs/features/agent/multi-task-card/spec.md`, `docs/features/agent/multi-task-card/design.md`

## 의도 메모

- 개정 줄은 결정 칸을 고치지 않고 그 결정 아래나 범위 절에 날짜와 이 스펙을 가리키는 한 줄로 단다(rule-53).

## 작업 항목

### 1. 기능 문서

`docs/features/agent/multi-task-card/README.md`: 결과 보기 화면 문단, 상태 줄. `design.md` 머리의 구현 목록.

### 2. 다른 기능 문서

- `docs/features/chat/chat/README.md` 의 "맡긴 일 카드": 결과 보기와 보고가 있는 끝난 카드를 접지 않음.
- `docs/features/agent/delegated-work/spec.md` REQ4, DECISION7: 개정 줄.
- `docs/features/agent/delegated-ask/spec.md` 범위: 질문 카드가 일 카드 안 그때까지의 보고 아래에 뜬다.
- `docs/features/browser/user-browser/README.md` "대화 위 화면": PR2-2 가 반영했는지 확인하고 없으면 위 막대 셈을 적는다.

## 검증

```bash
node scripts/docs/move-features.ts
node --test test/repo/doc-files.test.ts
```

**테스트 예외**: 문서만 바꾼다.

## 변경 파일

| 파일 | 변경 |
|---|---|
| `docs/features/agent/multi-task-card/README.md` | 수정 |
| `docs/features/agent/multi-task-card/design.md` | 수정 |
| `docs/features/chat/chat/README.md` | 수정 |
| `docs/features/agent/delegated-work/spec.md` | 수정 |
| `docs/features/agent/delegated-ask/spec.md` | 수정 |
| `docs/features/README.md` | 수정 (영역 목록) |
