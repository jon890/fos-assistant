# Phase 03. 지금 동작 문서

**Execution profile**: standard

## 목표

토큰 반영, 지우는 중, 사용자 정리의 사본 지우기를 기능 README 와 설계, Hermes 계약 문서에 맞춘다.

**범위 외**: 코드 변경(phase 02 가 끝냈다).

## 컨텍스트

**요구사항**: REQ13

**근거 문서**: `docs/features/admin/claude-subscription/design.md` 의 "provider 선언" 과 "토큰 반영".

**테스트 예외**: 문서만 바꾼다. 코드 동작은 phase 01, 02 의 테스트가 지킨다.

## 작업 항목

### 1. 기능 README

"토큰 넣기" 절의 지우기와 정리 줄, 요구 첫 단락의 "profile 에 쓰는 장치가 아직 없다" 를 지금 동작으로 고친다.

### 2. 설계와 계약 문서

설계 `pluginSettings` 줄에 정한 key 와 `{profileHome}` 자리, Hermes 계약 문서 "우리가 더하는 것" 에 provider 플러그인 적재 자리를 적는다.

## 검증

```bash
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `docs/features/admin/claude-subscription/README.md` | 수정 |
| `docs/features/admin/claude-subscription/design.md` | 수정 |
| `hermes/docs/hermes-contract.md` | 수정 |
