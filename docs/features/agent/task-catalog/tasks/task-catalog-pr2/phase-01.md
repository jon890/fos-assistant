# Phase 01. 맡길 일 탭의 템플릿 화면

**Execution profile**: standard

## 목표

"사용 사례" 탭을 "맡길 일" 로 부르고, 카드를 누르면 단계를 보이는 상세 창을 거쳐 목표 글과 번호 단계를 기본 대화에 보낸다.

**범위 외**: 서버와 계약(PR1 에서 끝났다), 두 절과 맞춤 카드(PR4).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ3

**근거 문서**: `docs/features/agent/task-catalog/spec.md`, `docs/features/agent/task-catalog/design.md` 의 "탭 주소", "시작 글과 비서의 지시"

- 목록 응답 `UseCaseCard.steps` 는 `contracts/control-plane/chat.yaml` 에 이미 있다. 웹 `safeCard` 가 아직 읽지 않는다.
- 곳 이름은 `web/src/components/shell/places.tsx`, 화면 머리는 `web/packages/shared/src/lib/page-head.ts` 의 `useCases`, 페이지 제목은 `web/src/app/use-cases/page.tsx` 의 `metadata`.
- 시작은 지금처럼 `USE_CASE_PROMPT_KEY` 탭 사이 저장소에 글을 두고 `/` 로 간다(`use-use-case-handoff.ts` 가 보낸다).
- 연결하기는 지금 카드의 `/connections/<connectorId>` 링크와 같은 곳으로 간다.
- 창은 `@/components/ui/sheet` 의 `side="bottom"` 을 쓰고 넓은 화면은 가운데 폭을 줄인다.

## 의도 메모

- 카드 자체를 상세 창을 여는 단추로 바꾸고 카드 안의 "시작하기"/"연결하기" 단추는 없앤다(스펙 DECISION2: 상세 창을 거쳐 시작).
- 단계가 빈 카드(배포 순서 사이의 옛 선언)는 단계 절 없이 목표 글만 보이고 `startText` 도 목표 글만 보낸다.

## 작업 항목

### 1. `web/src/lib/use-cases.ts`

`UseCaseCard.steps: string[]` 를 더하고 `safeCard` 가 문자열이고 비지 않은 것만 읽는다. `startText(goal, steps)` 를 더한다. 단계가 없으면 목표 글, 있으면 `<목표>\n\n이렇게 해 줘\n1) a\n2) b`.

### 2. 상세 창 `web/src/components/use-cases/use-case-detail.tsx` 와 `use-case-list.tsx`

아이콘, 제목, 한 줄 설명, 보내는 목표 글, "이렇게 할게요" 번호 단계, "시작하기" 또는 "연결하기". 닫으면 목록 자리 그대로다.

### 3. 이름 바꾸기

곳 이름, 화면 머리, `metadata`, 빈 상태와 읽기 실패 문구, 이 이름을 보는 브라우저 테스트와 스크린샷 투어, `web/docs/code-architecture.md`, single-chat-ui 스펙 DECISION46 개정 줄과 README 의 탭 절.

### 4. 테스트

`web/test/unit/use-cases.test.ts` 에 `steps` 읽기와 `startText`. `web/test/browser/use-cases.spec.ts` 에 상세 창, 연결하기, 시작한 말풍선, 여행 칩.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 로그인한 사용자 | 360px 와 1280px 에서 곳 목록을 읽고 `/use-cases` 로 들어간다 | 대화, 할 일, 맡길 일, 연결, 설정 순서이고 화면 머리가 맡길 일 | 로컬 브라우저 테스트(`shell.spec.ts`, `page-frame.spec.ts`) | worker | 없음 | PR 전 |
| REQ2 | 단계 셋인 쇼핑 카드와 연결이 필요한 카드 응답 | 카드를 누르고 단계를 읽은 뒤 닫고, 연결 필요 카드의 연결하기를 누른다 | 창이 열려 단계 1, 2, 3 이 보이고 닫으면 같은 스크롤 자리, 연결하기는 그 플러그인 연결 화면 | 로컬 브라우저 테스트(`use-cases.spec.ts`), 데스크톱과 모바일 | worker | 없음 | PR 전 |
| REQ3 | 같은 응답 | 상세 창의 시작하기를 누른다 | 기본 대화로 옮기고 내 말풍선에 목표 글과 "1) ..." 단계 | 로컬 브라우저 테스트(`use-cases.spec.ts`) | worker | 없음 | PR 전 |

## 검증

```bash
cd web && pnpm typecheck && pnpm lint && pnpm test:node
cd web && node --test test/unit/use-cases.test.ts
```

```bash
cd web && orch slot heavy -- pnpm test:browser use-cases.spec.ts shell.spec.ts page-frame.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/use-cases.ts` | 수정 |
| `web/src/components/use-cases/use-case-detail.tsx` | 신규 |
| `web/src/components/use-cases/use-case-list.tsx` | 수정 |
| `web/src/components/shell/places.tsx` | 수정 |
| `web/packages/shared/src/lib/page-head.ts` | 수정 |
| `web/src/app/use-cases/page.tsx` | 수정 |
| `web/test/unit/use-cases.test.ts` | 수정 |
| `web/test/browser/use-cases.spec.ts` | 수정 |
