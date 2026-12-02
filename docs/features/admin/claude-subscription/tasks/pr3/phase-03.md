# Phase 03. 책임 문서

**Execution profile**: standard

## 목표

설계 "다른 기능의 규칙 변경" 의 PR3 줄과 기능 README 를 지금 동작에 맞춘다.

**범위 외**: PR4, PR5 의 문서 줄.

## 컨텍스트

**요구사항**: REQ2, REQ3, REQ13

**근거 문서**: `docs/features/admin/claude-subscription/design.md` "다른 기능의 규칙 변경"

## 작업 항목

### 1. 문서

- `backend/docs/data-schema.md`: `app_user.provider_credentials` 컬럼, "테이블을 추가하는 기준" 의 JSON 칸 예외 문단, 운영 조회 제외 표
- `docs/code-architecture.md` "비밀값을 두는 곳" 에 사용자 구독 토큰 줄
- `docs/features/platform/secret-store/spec.md` DECISION2 의 개정 줄
- `docs/features/admin/claude-subscription/design.md` "provider 선언" 표의 `credential` 칸에 `guide`, "토큰 보관" 의 PR3 지우기
- `docs/features/admin/claude-subscription/README.md` 요구 절
- 층 순서 문서가 있으면 `subscription` 자리

## 검증

```bash
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/docs/data-schema.md` | 수정 |
| `docs/code-architecture.md` | 수정 |
| `docs/features/platform/secret-store/spec.md` | 수정 |
| `docs/features/admin/claude-subscription/design.md` | 수정 |
| `docs/features/admin/claude-subscription/README.md` | 수정 |
