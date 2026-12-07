# Phase 03. 기능 문서에 PR 순서 변경과 진행 상태를 적는다

**Execution profile**: standard

## 목표

설계의 PR 나눔과 스펙 DECISION12 에 PR2 를 먼저 한다는 순서 변경(사용자 2026-12-08)과, PR2 가 맡은 범위와 PR1 로 남긴 범위를 적는다.

**범위 외**: 묶음 집계와 조회 응답(PR1, PR3, PR4).

## 컨텍스트

**요구사항**: REQ9

**근거 문서**: `docs/features/admin/response-time-trends/design.md` 의 "PR2에서 모델 왕복을 보낸다"

## 작업 항목

### 1. 문서

설계의 "PR2에서 모델 왕복을 보낸다" 절에 PR1 로 남긴 범위, 스펙 DECISION12 의 순서 변경, 기능 README 상태.

## 검증

**테스트 예외**: 문서만 바꾼다.

```bash
node scripts/docs/move-features.ts --check
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `docs/features/admin/response-time-trends/design.md` | 수정 |
| `docs/features/admin/response-time-trends/spec.md` | 수정 |
| `docs/features/admin/response-time-trends/README.md` | 수정 |
| `docs/features/admin/response-time-trends/tasks/pr2-model-trace/index.json` | 수정 |
