# Phase 01. 얇은 줄의 비서 글과 사이트 주소

**Execution profile**: standard

## 목표

넘겨받은 화면의 얇은 줄에 비서가 쓴 한 줄("비서의 안내" 표시와 함께), 넘기기 종류, 지금 화면의 사이트 주소를 보이고, Control Plane 이 낸 넘기기의 정해 둔 글에 서버가 준 사이트 이름을 붙인다.

**범위 외**: 서버의 글 칸과 사이트 계산(3번, 머지됨). 메뉴의 "내 브라우저" 화면 없애기(2번). 보기 화면(답 안 브라우저 카드)의 줄은 바꾸지 않는다.

## 컨텍스트

**요구사항**: REQ7, REQ11

**근거 문서**: `docs/features/browser/handoff-screen/spec.md`(REQ7, REQ11, DECISION19, DECISION21, DECISION22, DECISION30), `docs/features/browser/handoff-screen/design.md`("웹의 비서 글(4번)", DECISION6, DECISION10)

- 넘기기 응답 `HandoffView` 의 `guide`(40자까지, nullable)와 `siteName`(nullable)은 `contracts/control-plane/chat.yaml`, 화면 사건 `screen` 의 `site` 는 `contracts/control-plane/browser.yaml` 의 `BrowserScreenView` 가 정한다. 웹 `Handoff` 타입(`web/src/lib/handoff.ts`)에 두 칸이 이미 있다.
- `guide` 는 비서가 로그인 알림에 쓴 글이라 지금은 `LOGIN` 넘기기에만 생긴다. `LOGIN` 넘기기는 로그인 카드(`web/src/components/chat/login-card.tsx` 의 `LoginScreen`)로 열린다. 넘기기 카드 화면(`web/src/components/chat/handoff-screen.tsx`)도 같은 규칙으로 그린다.
- 얇은 줄은 `web/src/components/browser/screen-bar.tsx`, 정해 둔 글은 `web/src/lib/handoff-stage.ts`, 줄이 받는 화면 상태는 `web/src/components/browser/stage-view.tsx` 의 `ScreenBarContext` 이고 `browser-screen.tsx` 가 `useScreenStream` 의 `screen` 으로 채운다.

## 의도 메모

- 사이트 주소는 `screen` 사건의 `site` 를 읽는다. 첫 사건 전이나 `site` 칸이 없는 사건(옛 서버)은 비워 두고, `site` 가 null 일 때만 "주소를 확인할 수 없어요" 를 보인다(설계의 "열 때마다 경고처럼 깜박이지 않게").
- 넘긴 화면의 주소가 바뀌어 "화면이 바뀌었어요" 글이 뜨면 그 글이 비서 글보다 앞선다. 다 마쳤는지 알리는 지금 동작(REQ6)을 비서 글이 가리지 않게 한다. 이때 "비서의 안내" 표시와 넘기기 종류는 붙이지 않는다.
- 비서 글은 Markdown 없이 React 글자로만 그린다(ADR-009). 카드 제목, 알림, "다 했어요" 글은 바꾸지 않는다(DECISION22).
- 보기 화면(browser-card)에는 사이트 주소를 붙이지 않는다. 스펙 REQ7 은 넘겨받은 화면의 한 줄만 말한다.

## 작업 항목

### 1. `web/src/lib/handoff-stage.ts`

- `stageKind(need)`: 넘기기 종류의 짧은 이름(로그인, 보안 확인, 기기 인증, 자동 접속 확인, 화면 확인, 결제, 결제 인증, 탭 확인, 마지막 단계). 설계 표에 없는 `HUMAN_BROWSER` 는 "직접 쓰기", `CONNECTION` 은 "서비스 연결" 이다.
- `handoffSiteName(handoff)`: `handoff.siteName` 이 있으면 그것, 없으면 플러그인 넘기기는 `connectorTitle`, Control Plane 넘기기(`HUMAN_STEP`, `HUMAN_BROWSER`)는 null.
- `stageGuide(guide, changed)`: 비서 글을 보일지 정한다. 비었거나 공백이면 null, 화면이 바뀌었으면 null.

### 2. `stage-view.tsx`, `browser-screen.tsx`

`ScreenBarContext` 에 `currentSite: string | null | undefined` 를 더한다. `screen` 이 없거나 `site` 칸이 없으면 undefined.

### 3. `screen-bar.tsx`

선택 prop `guide`(비서 글), `kind`(넘기기 종류), `site`(사이트 주소를 보일지)를 받는다. `guide` 가 있으면 한 줄 자리에 그 글을 두고 위에 작게 "비서의 안내"(`data-testid="screen-bar-guide-label"`)를 둔다. 아래 작은 글(`data-testid="screen-bar-meta"`)에 `kind` 와 `ctx.currentSite`(null 이면 "주소를 확인할 수 없어요")를 둔다.

### 4. `handoff-screen.tsx`, `login-card.tsx`

두 진입점이 `guide`, `kind`, `site` 를 넘긴다. 로그인 카드의 `LoginScreen` 은 넘기기의 `guide` 를 받는다.

### 5. 테스트

- `web/test/unit/handoff-stage.test.ts`: `stageKind`, `handoffSiteName` 의 `siteName` 우선, `stageGuide`.
- `web/test/browser/login-card.spec.ts`: 비서 글(40자)이 있는 로그인 넘기기에서 "비서의 안내", 두 줄까지 자르는 글, "로그인", 사이트 주소가 보이고 주소가 바뀐 사건마다 따라 바뀌며, `site` 가 null 이면 "주소를 확인할 수 없어요" 다. 첫 화면 사건 전과 `site` 칸이 없는 사건에서는 그 글이 없다. 카드 제목과 화면 이름은 그대로다(비서 글은 `line` 이 아닌 별도 prop 으로 받는다).
- `web/test/browser/handoff-card.spec.ts`: 비서 글이 없는 넘기기는 정해 둔 글 그대로이고 "비서의 안내" 와 종류가 없으며 사이트 주소는 보인다. Control Plane 넘기기의 `siteName` 이 정해 둔 글에 붙는다.

## 검증

```bash
(cd web && pnpm typecheck && pnpm lint && pnpm format:check)
(cd web && node --test test/unit/handoff-stage.test.ts)
(cd web && orch slot heavy -- pnpm test:browser login-card.spec.ts handoff-card.spec.ts browser-card.spec.ts)
node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ7 | `guide` 가 있는 LOGIN 넘기기와 가짜 화면 사건 | `web/test/browser/login-card.spec.ts` 의 비서 글 테스트를 데스크톱과 모바일로 돌린다 | 한 줄이 비서 글이고 위에 "비서의 안내", 아래에 넘기기 종류 "로그인" 과 사이트 주소가 보인다. `site` 가 바뀌면 따라 바뀌고 null 이면 "주소를 확인할 수 없어요" 다. 카드 제목은 그대로다 | 로컬 Playwright 와 가짜 Control Plane | worker | 없음 | PR 전 |
| REQ7 | `guide` 가 없는 넘기기 | `web/test/browser/handoff-card.spec.ts` 의 비서 글 없는 테스트를 돌린다 | 정해 둔 글 그대로이고 "비서의 안내" 와 넘기기 종류가 없으며, 사이트 주소는 보인다 | 로컬 Playwright 와 가짜 Control Plane | worker | 없음 | PR 전 |
| REQ7 | 운영에 배포한 웹과 서버, 사람 계정의 로그인 넘기기 | 배포 뒤 사람 계정으로 로그인 넘기기를 한 번 왕복시켜 넘겨받은 화면을 연다 | 비서 글이 있으면 "비서의 안내" 와 "로그인" 이, 비서 글과 상관없이 실제 사이트의 등록 도메인이 얇은 줄 아래에 보인다 | 운영 환경, 실제 휴대폰 | 코디네이터 | 배포(이 PR) | PR 뒤 |
| REQ11 | `siteName` 이 있는 HUMAN_STEP 넘기기 | `web/test/unit/handoff-stage.test.ts` 와 `handoff-card.spec.ts` 를 돌린다 | 정해 둔 글에 서버의 사이트 이름이 붙는다 | 로컬 node test 와 Playwright | worker | 없음 | PR 전 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/handoff-stage.ts` | 수정 |
| `web/src/lib/handoff.ts` | 수정(주석) |
| `web/src/components/browser/stage-view.tsx` | 수정 |
| `web/src/components/browser/browser-screen.tsx` | 수정 |
| `web/src/components/browser/screen-bar.tsx` | 수정 |
| `web/src/components/chat/handoff-screen.tsx` | 수정 |
| `web/src/components/chat/login-card.tsx` | 수정 |
| `web/test/unit/handoff-stage.test.ts` | 수정 |
| `web/test/browser/login-card.spec.ts` | 수정 |
| `web/test/browser/handoff-card.spec.ts` | 수정 |
| `docs/features/browser/handoff-screen/README.md` | 수정(구현 상태, 배포 뒤 사람 확인) |
| `docs/features/browser/handoff-screen/design.md` | 수정(`currentSite` 의 undefined) |
| `docs/features/browser/handoff-screen/tasks/guide-screen/index.json` | 삭제 (구현 PR 끝에서) |
| `docs/features/browser/handoff-screen/tasks/guide-screen/phase-01.md` | 삭제 (구현 PR 끝에서) |
