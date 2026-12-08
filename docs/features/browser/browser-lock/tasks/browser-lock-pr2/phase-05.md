# Phase 05. 지금 동작 문서와 계획서 지우기

**Execution profile**: standard

## 목표

기능 README 와 흐름, 사용자 브라우저 흐름을 PR2 동작으로 고치고 이 계획서를 지운다.

**범위 외**: 코드 변경. 앞 phase 들이 한다.

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ7

**근거 문서**: `docs/features/browser/browser-lock/design.md` 의 "함께 고치는 문서"

## 작업 항목

### 1. `docs/features/browser/browser-lock/README.md` 상태 줄과 설명, `flow.md` 의 띠와 보기 전용.
### 2. `docs/features/browser/user-browser/flow.md` 의 "상태 전이" 와 "대화 위 화면".
### 3. 이 계획 폴더를 지운다.

## 검증

**테스트 예외**: 문서만 바꾼다.

```bash
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `docs/features/browser/browser-lock/README.md` | 수정 |
| `docs/features/browser/browser-lock/flow.md` | 수정 |
| `docs/features/browser/user-browser/flow.md` | 수정 |
