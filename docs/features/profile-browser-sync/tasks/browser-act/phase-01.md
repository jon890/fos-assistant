# Phase 01. 읽기 식의 쓰기 판정과 켜짐·고르기 칸

**Execution profile**: standard

## 목표

읽기 식이 요소마다 `free_click`, `toggle`, `checked`, `selected`, `options` 를 정하고, 서버가 그 칸을 정한 길이로만 옮긴다. 승인 없는 누르기와 켜짐 상태 판정의 바탕이다.

**범위 외**: 새 도구와 실행(phase 02, 03).

## 컨텍스트

**요구사항**: REQ17, REQ21, REQ27

**근거 문서**: `docs/features/profile-browser-sync/design.md` 의 「두 번째 PR 쓰기 판정과 승인 없는 동작」, 「두 번째 PR 체크 칸, 스위치, 고르기 칸 읽기」, `backend/docs/adr/ADR-20261201-browser-write-approval.md`

- 읽기 식은 `backend/src/main/resources/browser/page-read.js` 하나다. 서버 해석은 `PageReadScript.parse` 다.
- 사이트 이름이나 사이트별 분기를 넣지 않는다. 판정은 요소의 성질로만 한다.

## 작업 항목

### 1. `page-read.js`

- 고르는 식에 `[role=switch]`, `summary` 를 더한다.
- `toggle`: checkbox·radio `input`, `role` 이 `checkbox`·`radio`·`switch`. `checked`: input 은 `checked`, 나머지는 `aria-checked` 가 `true`·`false` 일 때만.
- `select`: `selected`(80자), `options`(칸 하나 100개, 화면 400개, 넘으면 `options_truncated`).
- `free_click`: 사람 몫·꺼짐·제출 단추·`toggle`·`aria-pressed`·`role` 이 `option`·`tab` 이 아니고, (다른 문서로 가는 `http(s)` 링크이고 `aria-expanded` 가 없음) 이거나 (`aria-expanded` 단추나 `summary`).
- 명령 `op: click` 에 `free` 가 참이면 `free_click` 도 그대로일 때만 누른다.

### 2. `PageReadScript.parse`

새 칸을 옮긴다. 막는 링크(`blocked`)로 바꾼 요소는 `free_click` 을 지운다. 상한은 서버도 다시 자른다.

### 3. 테스트

`web/test/browser/page-read-script.spec.ts` 에 판정·켜짐·고르기 칸 사례를, `PageReadScriptTest` 에 서버 옮기기와 `blocked` 링크의 `free_click` 제거를 더한다.

## 검증

```bash
cd backend && ./gradlew test --tests 'com.bifos.assistant.browser.application.PageReadScriptTest'
cd web && pnpm exec playwright test test/browser/page-read-script.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/browser/page-read.js` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/PageReadScript.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/application/PageReadScriptTest.java` | 수정 |
| `web/test/browser/page-read-script.spec.ts` | 수정 |
