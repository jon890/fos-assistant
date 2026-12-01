# Phase 01. 읽기 식의 쓰기 판정과 켜짐 상태·고르기 칸 읽기

**Execution profile**: deep

## 목표

읽기 식이 요소마다 카드 없이 눌러도 되는지(`free_click`)와 켜짐 상태, 고르기 칸의 선택지를 돌려주고, 요소 하나를 다루는 식이 고르기와 문단 나눔을 하게 한다. 서버는 그 칸을 정한 길이로만 옮기고 대상을 이름으로 다시 찾는다.

**범위 외**: 그 칸을 쓰는 실행(phase 02)과 도구(phase 03).

## 컨텍스트

**요구사항**: REQ17, REQ27

**근거 문서**: `docs/features/profile-browser-sync/design.md` 의 「두 번째 PR 쓰기 판정과 승인 없는 동작」, 「두 번째 PR 체크 칸, 스위치, 고르기 칸 읽기」, 「두 번째 PR 한 카드 안에서 화면 구성이 바뀔 때」, 「두 번째 PR 문단 나눔과 고르기」, `backend/docs/adr/ADR-20261201-browser-write-approval.md`

- 읽기 식은 `backend/src/main/resources/browser/page-read.js` 하나다. `__COMMAND__` 가 있으면 요소 하나를 다룬다.
- 서버 해석은 `PageReadScript.parse` 이고, 페이지가 준 값은 정한 칸만 정한 길이로 옮긴다.
- 실제 Chrome 테스트는 `web/test/browser/page-read-script.spec.ts` 가 서버 없이 식을 돌린다.

## 의도 메모

- 링크의 목적지(`href`)는 모델에 주지 않는다. `PageRead` 에 `links`(번호에서 주소로) 칸을 따로 두고 `free_click` 링크만 담는다. 요소 표에 넣으면 읽기 도구가 그대로 내보낸다.
- 이름 열쇠는 승인 때 `plan` 에 적지 않고 실행 시작 때 승인 지문을 확인한 화면(`approvedRead`)에서 다시 얻는다. 승인 지문이 대상의 이름과 같은 이름 요소 수까지 묶으므로 같은 값이다. 설계 문장은 phase 05 가 고친다.
- 요소 목록 전체를 비교하는 줄에는 `checked`, `selected` 를 넣지 않는다(설계 DECISION14).
- 문단 나눔 명령은 이름을 대조하지 않는다. 비었을 때만 이름표(`data-placeholder`)를 두는 편집기는 첫 조각을 넣은 뒤 이름이 바뀐다. 대신 그 번호의 편집기에 초점이 그대로 있는지 본다.

## 작업 항목

### 1. `page-read.js`

- 고르는 식에 `[role=switch]`, `summary` 를 더한다.
- `toggle`, `checked`, `free_click`, `selected`, `options`, `options_truncated` 를 설계 표대로 붙인다. 선택지 상한은 칸 하나 100개, 한 화면 400개다. 선택지 이름은 `clip`(80자)이다.
- `free_click`: 사람 몫, 꺼짐, 양식 제출, `toggle`, `aria-pressed`, `role` 이 `option`, `tab` 이면 붙이지 않는다. 링크는 `http`, `https` 이고 조각을 뗀 주소가 지금 문서와 다를 때만, 단추(`kind: button`)는 `aria-expanded` 속성이 있거나 `summary` 일 때만 붙인다.
- 명령: `free: true` 면 다시 센 요소에 `free_click` 이 있을 때만 누른다. `op: select` 는 이름이 `option` 인 선택지가 정확히 하나일 때 값을 넣고 `input`, `change` 사건을 낸다. `op: paragraph` 는 그 편집기에 초점이 있을 때 `document.execCommand("insertParagraph")` 를 부르고, 편집기가 문서에 남아 있고 `text`(앞 조각)가 비지 않았으면 그 글이 남아 있을 때만 `ok` 다.

### 2. `PageReadScript`, `PageRead`

- `parse` 가 `toggle`, `checked`(불), `free_click`, `selected`(80자), `options`(100개, 80자), `options_truncated` 를 옮긴다. 막는 링크로 바꾼 요소와 사람 몫 요소는 `free_click` 을 지운다. `free_click` 링크의 주소를 `links` 에 담는다.
- `command(ref, op, kind, label)` 에 `free`, `option`, `text` 를 받는 겹(오버로드)을 더한다.
- `PageRead.identity` 의 대상 줄은 `toggle` 대상이면 `checked` 를 더한다. 전체 목록 줄에는 넣지 않는다.
- `PageRead.locate(PageRead approved, String ref)`: 승인 때 이름이 하나뿐이던 대상은 지금 그 이름 요소가 하나일 때 그 번호를, 여럿이던 대상은 지금처럼 `identity` 가 같을 때만 그 번호를 돌려준다. 사람 몫 판정과 `toggle` 대상의 `checked` 도 같아야 한다.

### 3. 테스트

- `PageReadScriptTest`: 새 칸을 옮기고 길이를 자르는지, 막는 링크가 `free_click` 을 잃는지, `links` 가 요소 표에 없는지, `identity` 에 `checked` 가 대상 줄에만 드는지, `locate` 가 앞 단계 때문에 다른 요소가 사라져도 이름이 하나뿐인 대상을 찾고 이름이 같은 대상은 목록이 바뀌면 찾지 않는지 본다.
- `page-read-script.spec.ts`: 다른 문서 링크, 같은 문서 조각 링크, `href="#"` 링크, `aria-expanded` 단추와 링크, `summary`, 양식 제출 단추, `aria-pressed` 단추, 체크 칸, 스위치 역할 요소, 고르기 칸의 판정과 값, 고르기 명령이 `change` 를 내는지, 문단 나눔이 Enter 로 보내는 가짜 편집기를 보내지 않고 문단을 둘로 만드는지, `beforeinput` 문단 나눔에 글을 비우는 편집기에서 `ok: false` 인지 본다.

## 검증

```bash
cd backend && ./gradlew test --tests '*PageReadScriptTest' --tests '*PageReadSurrogateTest'
cd web && pnpm exec playwright test --config "$TMPDIR/page-read-playwright.config.ts" test/browser/page-read-script.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/browser/page-read.js` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/PageReadScript.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/application/dto/PageRead.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/application/PageReadScriptTest.java` | 수정 |
| `web/test/browser/page-read-script.spec.ts` | 수정 |
