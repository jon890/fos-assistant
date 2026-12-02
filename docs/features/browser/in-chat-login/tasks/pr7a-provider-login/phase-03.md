# Phase 03. 문서

**Execution profile**: standard

## 목표

ADR 의 "넣는 곳" 개정 줄과 기능 README 의 간편 로그인 절을 지금 동작으로 맞추고 이 계획 폴더를 지운다.

**범위 외**: `backend/docs/data-schema.md` 의 `login_method`(PR7b).

## 컨텍스트

**요구사항**: REQ20

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "결정 기록 연결", "PR6, PR7 나눔과 순서" 의 고칠 곳 표

## 작업 항목

### 1. `docs/adr/ADR-20261201-saved-login.md` 의 "넣는 곳" 에 설계 DECISION27 과 스펙 DECISION58 의 개정 줄

### 2. `docs/features/browser/in-chat-login/README.md` 에 "간편 로그인" 절과 `method` 입구

### 3. 이 계획 폴더 삭제

## 검증

```bash
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `docs/adr/ADR-20261201-saved-login.md` | 수정 |
| `docs/features/browser/in-chat-login/README.md` | 수정 |
