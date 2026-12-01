# Phase 03. ADR 과 책임 문서

**Execution profile**: standard

## 목표

비밀번호를 암호문으로 보관하고 꺼낼 때마다 기록하는 결정을 루트 ADR 로 남기고, 표와 비밀값 자리, 기능 파일을 지금 동작에 맞춘다.

**범위 외**: 설계 문서의 결정 자체는 바꾸지 않는다. 구현이 설계와 달라진 점만 그 절에 고친다.

## 컨텍스트

**요구사항**: REQ6, REQ15

**근거 문서**: `docs/features/in-chat-login/design.md` 의 「결정 기록 연결」, `docs/adr/INDEX.md` 의 작성 규칙

## 의도 메모

- ADR 은 backend 와 web 에 걸쳐 루트 `docs/adr/ADR-20261201-saved-login.md` 에 둔다.

## 작업 항목

### 1. ADR

`docs/adr/ADR-20261201-saved-login.md` 와 `docs/adr/INDEX.md` 의 줄.

### 2. 책임 문서

- `backend/docs/data-schema.md`: 머리 표, 「사용자 브라우저 표」 의 `browser_saved_login` 절
- `docs/code-architecture.md`: 「비밀값을 두는 곳」 에 저장한 로그인 줄
- `docs/features/in-chat-login.md`: 지금 동작(목록 API, 저장 판정, 기록)
- `docs/features/user-browser.md`: 「로그인 유지」 의 Chrome 저장 비밀번호 파일 지우기와 설정 값

## 검증

```bash
node --test test/repo/doc-files.test.ts test/repo/adr-index.test.ts test/repo/doc-code-references.test.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `docs/adr/ADR-20261201-saved-login.md` | 신규 |
| `docs/adr/INDEX.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/code-architecture.md` | 수정 |
| `docs/features/in-chat-login.md` | 수정 |
| `docs/features/user-browser.md` | 수정 |
