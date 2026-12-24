# Phase 04. 비밀값이 글자로 보일 때만 사진을 막는다

**Execution profile**: standard

## 목표

검색어나 아이디가 든 화면과 점으로 가려진 비밀번호 화면은 찍고, 비밀값이 글자로 드러났거나 확인하지 못한 끼워진 화면이 있으면 찍지 않는다.

**범위 외**: 서버가 넣은 값과 비교하는 검사(설계의 PR 2). 로그인 전용 탭에서 사진을 막는 지금 규칙.

## 컨텍스트

**요구사항**: REQ3

**근거 문서**: `docs/features/browser/assistant-login/design.md` 의 "화면 사진", `docs/features/browser/assistant-login/spec.md` 의 DECISION8

- 지금 `safePhoto` 는 다른 출처의 끼워진 화면을 주소만 보고 지나간다. 그 안의 카드 번호 칸을 보지 못한다.
- 선택자 엔진은 페이지 스크립트와 나뉜 공간에서 돌고, 렌더러가 다른 끼워진 화면에서도 `frame.locator` 로 부를 수 있다.
- 본인 정보를 넣은 결제 창(`data-fos-identity`)을 찍지 않는 지금 규칙은 그대로 둔다.

## 의도 메모

- 검사에 실패하거나 시간이 넘은 화면은 확인하지 못한 것으로 본다. 그 화면이 보이면 찍지 않고, 크기가 없거나 숨었으면 지나간다.
- "비밀번호 보기" 는 문서마다 `type=password` 였던 칸을 기억해 찾는다. 비서의 읽기가 도는 공간(`fos-read`)에서 기억하므로, 그 공간과 선택자 엔진의 공간에서 모두 검사한다. 화면을 읽기 전에 바뀐 칸은 이름표와 자동 완성 종류로 찾는다.
- 나눠 넣는 주민등록번호, 카드 번호, 인증번호 칸은 값만으로 알 수 없다. 짧은 숫자가 든 칸이고 가까운 글에 그 이름이 있으면 비밀 칸으로 본다. 사진에만 쓰고 요소의 잠금(`SECRET_LABEL`)은 넓히지 않는다.
- 끼워진 화면의 주소를 보는 `allowSite` 검사는 남긴다. 화면마다의 검사는 함께 돌리고 시간 상한을 둔다.

## 작업 항목

### 1. 비밀값이 보이는지 보는 함수

`screen-parts.ts` 의 판정을 쓰는 `secretShown` 을 선택자 엔진의 명령으로 더한다. 값이 있는 비밀 칸이 가려지지 않았거나, `type=password` 였던 칸이 글자로 보이거나, 칸의 값이 주민등록번호나 카드 번호 모양이면 참이다.

### 2. `screenshot.ts`

찍기 전과 찍은 뒤에 모든 프레임에서 그 함수를 부른다. `page-read.ts` 의 `inspect`, `secret_filled`, `frames`, `frames_truncated` 와, 결과를 쓰는 곳이 없는 `PageRead` 의 `shotUnsafe` 를 지운다.

### 3. 이 phase 를 검증하는 `browser-image/tests/photo.test.ts`

찍히는 것은 검색어, 아이디, 점으로 가려진 비밀번호다. 찍히지 않는 것은 비밀번호 보기를 켠 칸, 읽은 뒤 바로 보기를 켠 칸, 글자로 보이는 인증번호와 카드 번호, 나눠 넣은 주민등록번호와 카드 번호, 다른 출처의 끼워진 화면 안의 카드 번호, 확인하지 못한 끼워진 화면이다. 합성 값만 쓴다. 웹의 `secret_filled` 테스트는 여기로 옮긴다.

## 검증

```bash
node --test browser-image/tests/photo.test.ts browser-image/tests/reading.test.ts browser-image/tests/service.test.ts browser-image/tests/login.test.ts
pnpm --dir web test:browser page-read-script.spec.ts login-screen-script.spec.ts login-keep-script.spec.ts payment-keypad.spec.ts
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `browser-image/service/screen-parts.ts` | 수정 |
| `browser-image/service/page-read.ts` | 수정 |
| `browser-image/service/screenshot.ts` | 수정 |
| `browser-image/service/screen-service.ts` | 수정 |
| `browser-image/service/agent-tools.ts` | 수정 |
| `browser-image/tests/fixtures/service/responses.json` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/PageReadScript.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/dto/PageRead.java` | 수정 |
| `backend/core/src/testFixtures/java/com/bifos/assistant/browser/application/FakeBrowserScreens.java` | 수정 |
| `browser-image/tests/photo.test.ts` | 신규 |
| `browser-image/tests/reading.test.ts` | 수정 |
| `.github/workflows/browser-image.yml` | 수정 |
| `web/test/browser/page-read-script.spec.ts` | 수정 |
| `backend/core/src/main/resources/mcp/browser-tools.json` | 수정 |
| `docs/features/browser/assistant-login/design.md` | 수정 |
