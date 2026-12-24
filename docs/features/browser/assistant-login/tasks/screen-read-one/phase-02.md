# Phase 02. 요소마다 지금 눌리는지와 까닭을 준다

**Execution profile**: standard

## 목표

비서와 로그인 판단이 닫힌 탭 안의 단추나 팝업 아래의 단추를 누를 수 있는 것으로 보지 않게 한다. 이름이 빈 링크와 단추는 이웃한 글로 채운다.

**범위 외**: 끼워진 화면(phase 03). 어느 탭을 열지 고르는 규칙.

## 컨텍스트

**요구사항**: REQ2

**근거 문서**: `docs/features/browser/assistant-login/design.md` 의 "화면 읽기"

- 지금 `covered` 는 단추와 일부 링크에만, 화면을 절반 넘게 덮을 때만 붙는다. `blocked_by` 가 이 칸을 대신하므로 `covered` 는 지운다. 조작 결과의 `status: covered` 는 다른 것이라 그대로 둔다.
- `PageReadScript.parse` 는 정한 칸만 옮긴다. 새 칸을 더하지 않으면 모델에 가지 않는다.
- `BrowserPurchaseGrant` 의 `exactOf` 는 팝업을 닫은 뒤에도 같은 단추로 보려고 `covered` 를 빼고 비교한다. 새 칸도 뺀다.
- 결제 판단의 입력(`PaymentScreens.slim`)은 `ref`, `kind`, `label`, `human_only` 만 옮겨 새 칸이 들어가지 않는다.

## 의도 메모

- `filled` 칸은 만들지 않는다. 설계가 입력값 읽기의 `value_present`, `value_empty` 로 알리고 새 칸을 만들지 않기로 했다.
- 모델에는 눌리지 않을 때만 `pressable: false` 와 `blocked_by` 를 준다. 요소가 150개인 화면에서 모든 줄에 `true` 를 붙이면 읽기마다 입력이 커진다. 도구 설명에 "표시가 없으면 눌린다" 를 적는다.
- 굴려서 보이게 할 수 있는지는 자르는 조상마다 굴릴 수 있는 거리로 셈한다. 실제로 굴리지 않는다. 화면이 움직이면 사이트가 반응하고 사람이 보는 화면도 바뀐다.
- 고정 머리글처럼 좁고 떠 있는 것은 누르기가 화면을 굴려 피하므로 덮은 것으로 보지 않는다. 다만 화면을 굴릴 수 없어 피하지 못하면 덮인 것이다.
- `disabled` 는 `:disabled`(꺼진 `fieldset` 포함), `aria-disabled`, `inert`, 누르기를 받지 않는 요소(`pointer-events: none`)다. 크기가 있는 `overflow: hidden` 상자는 누르기가 굴릴 수 있어 접힌 것으로 보지 않는다.
- 0원 미리보기의 `dialog` 규칙과 누르기가 실패한 뒤의 덮은 요소 찾기는 좁은 덮개도 본다. `blockOf` 의 `still` 로 나눠 결제 판정을 바꾸지 않는다.
- 숨은 체크 상자는 누르기가 `label` 을 누르므로 `label` 의 자리로 본다.
- 판단 재사용의 지문에는 눌리지 않는 요소를 넣는다. 사용자가 탭을 연 뒤 앞 판단을 다시 쓰지 않게 한다. 누를 요소가 같은지 보는 비교(`undigited`)에는 넣지 않는다.
- 주소로 바로 가는 링크는 덮이거나 접혀도 그 주소로 옮겨 열 수 있다. 도구 설명에 적는다.

## 작업 항목

### 1. `screen-parts.ts` 의 `blockOf(el, point)`

`disabled`, `folded`, `covered` 또는 빈 글을 돌려준다. `page-read.ts` 의 `clipped`, `coverOf` 를 대신한다.

### 2. 두 읽기의 결과

`page-read.ts` 는 읽기의 모든 요소에 `pressable` 을, 눌리지 않으면 `blocked_by` 를 준다. 이름이 비면 `caption` 으로 채운다. `login-screen.ts` 의 요소에는 `pressable` 만 더한다.

### 3. Control Plane

`PageReadScript` 와 `PageRead` 는 두 칸을 옮긴다. `LoginScreenDigest.Element` 는 눌리지 않을 때만 `pressable: false` 를 모델 입력에 낸다. `login-judge.txt` 에는 "지금 눌리지 않으면 그것을 여는 탭이나 펼치기를 먼저 고른다" 와 칸의 뜻만 더한다.

### 4. 도구 설명

`agent-tools.ts` 의 `covered` 문장을 바꾸고 `node scripts/dev/generate-browser-tools.ts` 로 생성물을 다시 만든다.

### 5. 이 phase 를 검증하는 `browser-image/tests/pressable.test.ts`

높이 0 이고 `overflow: hidden` 인 탭 안의 단추, 탭을 연 뒤의 같은 단추, 팝업에 덮인 단추, 안쪽을 굴리면 보이는 단추, 꺼진 단추, 이웃 글 이름, 이름 후보가 둘인 링크, 숨은 체크 상자를 본다. `payment-preview.test.ts` 에는 `role` 없는 작은 고정 창이 결제 단추를 덮은 경우를 더한다. 두 읽기가 같은 화면에서 같은 요소에 같은 판정을 주는지 보는 테스트를 하나 둔다. Java 는 새 칸이 모델 요소와 판단 입력에 가는지 본다.

## 검증

```bash
node --test browser-image/tests/pressable.test.ts browser-image/tests/covered.test.ts browser-image/tests/login.test.ts browser-image/tests/agent-tools.test.ts browser-image/tests/payment-preview.test.ts browser-image/tests/stacked-popup.test.ts
cd backend && ./gradlew :core:test --tests '*PageReadScriptTest' --tests '*LoginScreenDigest*' --tests '*BrowserPurchaseGrantTest' --tests '*LoginJudge*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `browser-image/service/screen-parts.ts` | 수정 |
| `browser-image/service/page-read.ts` | 수정 |
| `browser-image/service/login-screen.ts` | 수정 |
| `browser-image/service/agent-tools.ts` | 수정 |
| `browser-image/tests/pressable.test.ts` | 신규 |
| `browser-image/tests/covered.test.ts` | 수정 |
| `browser-image/tests/payment-preview.test.ts` | 수정 |
| `.github/workflows/browser-image.yml` | 수정 (새 테스트를 이미지 안에서도 돌린다) |
| `backend/core/src/main/resources/mcp/browser-tools.json` | 수정 |
| `backend/core/src/main/resources/browser/login-judge.txt` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/PageReadScript.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/application/dto/PageRead.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/BrowserPurchaseGrant.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/domain/LoginScreenDigest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/browser/login/application/LoginReads.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/PageReadScriptTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/browser/login/LoginScreenDigestTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/BrowserPurchaseGrantTest.java` | 수정 |
