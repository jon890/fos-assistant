# Phase 01. 화면 요약과 요소 다루기 식

**Execution profile**: standard

## 목표

로그인 탭의 화면 요약(`digest`)과, 그 요약의 요소 번호로 요소를 누르고 초점을 주고 비우는 명령을 `login-screen.js` 에 더한다. 판단 호출과 넣기가 이 요약과 번호를 쓴다.

**범위 외**: 판단 호출(phase 02), 카드와 넣기에서 쓰기와 옛 `approval`, `providers` 명령 지우기(phase 03).

## 컨텍스트

**요구사항**: REQ22, REQ28

**근거 문서**: `docs/features/browser/in-chat-login/design.md` 의 "PR8 화면 요약", "PR8 값 넣기와 제출의 경계"

- 식은 CDP `Runtime.evaluate` 로 격리된 실행 공간에서 돈다(`BrowserLoginDriver.isolatedContext`). 명령은 `__COMMAND__` 자리에 JSON 으로 넣는다(`LoginScreenScript.command`).
- 요소 번호 `n` 은 보이는지와 상관없이 후보 선택자에 맞는 요소 전체의 문서 차례다. 같은 문서에서 다른 요소가 숨거나 나타나도 바뀌지 않는다(지금 `approval` 의 단추 번호와 같은 방식). 다루기 명령은 같은 번호의 요소가 같은 서명(태그, 종류, 이름표)이고 같은 문서(`timeOrigin`)일 때만 다룬다.
- 요약은 칸의 값, 선택 상태, `textarea` 와 `contenteditable` 의 안 글을 읽지 않는다. 숨은 요소와 `aria-hidden`, 크기 0 은 넣지 않는다.

## 의도 메모

- 요소 번호를 DOM 속성으로 붙이지 않는다. 페이지 스크립트가 읽고 바꿀 수 있기 때문이다.
- 요약 전체 16KB 상한은 Java 가 글 덩어리를 뒤에서부터 덜어 지킨다. 식은 덩어리 200자, 150개, 요소 200개까지만 돌려준다.

## 작업 항목

### 1. `backend/src/main/resources/browser/login-screen.js`

- `digest`: `{top, url(쿼리와 조각을 뺀 주소), title, timeOrigin, texts[{n, text, within}], elements[{n, tag, type, role, label, autocomplete, name, id, form, href, disabled}], frames[{host, width, height}]}`. `label` 은 설계 "PR8 화면 요약" 의 차례, `href` 는 호스트만, `form` 은 `document.forms` 의 차례(없으면 -1), `within` 은 그 글 덩어리를 품은 가장 가까운 요소 번호다.
- `locate`: `{n, tag, label, origin}` 이 맞으면 요소를 화면 안으로 옮기고 그 가운데의 맨 위 요소가 그 요소나 그 안일 때 좌표를 돌려준다.
- `focus`: 같은 확인 뒤 보이는 쓸 수 있는 `input` 이면 `data-fos-login` 표시를 남기고 초점을 주고 글을 고른다.
- `clear`: 번호 목록의 `input` 값을 비운다.

### 2. `LoginScreenDigest`, `LoginScreenScript`

- `LoginScreenDigest` 에 `url`, `title`, `timeOrigin`, `frames` 와 요소의 새 칸, 글의 `within` 을 더한다. `fingerprint()`(주소, 문서 시각, 숫자를 지운 글, 요소 서명의 해시), `element(n)`, `signature(element)`, `masked(values)`(넣은 값과 글자가 같은 부분을 `[입력한 값]` 으로), 16KB 상한 자르기를 둔다. `toString()` 은 글을 내지 않는다.
- `LoginScreenScript` 에 `DIGEST`, `locate`, `focus`, `clear` 명령과 답 해석을 더한다. 길이와 개수 상한을 다시 자른다.

### 3. 테스트

- `LoginScreenScriptTest`: 요약 답 해석, 상한 자르기, 모양이 다른 답의 거절.
- `LoginScreenDigestTest`: 지문이 숫자만 바뀐 글에 흔들리지 않고 요소가 바뀌면 바뀐다. 가리기와 16KB 자르기.
- `web/test/browser/login-screen-script.spec.ts`: 실제 Chrome 에서 요약이 칸 값과 숨은 요소를 내지 않고, 누르기가 같은 번호와 서명일 때만 좌표를 준다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*LoginScreenScriptTest' --tests '*LoginScreenDigestTest' --tests '*LoginJudgmentReaderTest'
cd web && pnpm test:browser login-screen-script.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/browser/login-screen.js` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/domain/LoginScreenDigest.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/browser/login/application/LoginScreenScript.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/LoginScreenScriptTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/browser/login/LoginScreenDigestTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/browser/login/application/LoginJudgmentReaderTest.java` | 수정 |
| `web/test/browser/login-screen-script.spec.ts` | 수정 |
