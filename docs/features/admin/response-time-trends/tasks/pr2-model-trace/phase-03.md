# Phase 03. session 별 완전성을 판정하고 문서를 맞춘다

**Execution profile**: standard

## 목표

실행 하나의 왕복 사건을 session 별로 읽어 중복을 빼고 예상 수와 연속 순번으로 완전성을 판정한다. 설계와 스펙에 PR 순서 변경을 적는다.

**범위 외**: 묶음 집계와 조회 응답(PR1, PR3, PR4).

## 컨텍스트

**요구사항**: REQ9

**근거 문서**: `docs/features/admin/response-time-trends/design.md` 의 "PR2에서 모델 왕복을 보낸다"

## 작업 항목

### 1. `ModelRoundTrips`

실행 번호로 session 별 요약(왕복 목록, 종료 표식 유무, 예상 수, 완전한가, 루트인가)을 돌려준다.

### 2. 문서

설계의 PR 나눔, 스펙 DECISION12, 기능 README 상태.

## 검증

```bash
cd backend && ./gradlew :app:test --tests '*ModelRoundTrips*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `docs/features/admin/response-time-trends/design.md` | 수정 |
| `docs/features/admin/response-time-trends/spec.md` | 수정 |
| `docs/features/admin/response-time-trends/tasks/pr2-model-trace/index.json` | 수정 |
