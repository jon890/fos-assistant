# Phase 03. 위 막대 얼굴, 탭 바와 옆 막대의 알약, 떠 있는 입력창

**Execution profile**: standard

## 목표

휴대폰 기본 대화의 위 막대에 얼굴과 앱 이름을 보이고, 골라진 탭과 옆 막대의 곳에 옅은 주색 알약을 두며, 입력창에 떠 있는 그림자를 준다.

**범위 외**: 탭 이름과 순서, 숨기는 곳, 키보드 위에 붙는 동작(스펙 DECISION15).

## 컨텍스트

**요구사항**: REQ9, REQ11

**근거 문서**: `docs/features/chat/warm-companion/design.md` 의 "대화 화면(PR4)" 표 "위 막대", "입력창", "탭 바와 옆 막대" 행

- 위 막대는 `web/src/components/shell/mobile-top-bar.tsx`, 제목과 보관함 여부는 `web/src/components/shell/app-shell.tsx` 가 정한다. 상태 줄(`data-status-line`)이 있으면 `group-has-[[data-status-line]]/top:hidden` 으로 제목이 숨는다.
- 지금 기본 대화(`purpose === "ROOM"`)의 위 막대 제목은 `conversation-session.tsx` 가 넘긴 기본 비서 이름이다. 스펙 REQ9 와 `docs/features/chat/single-chat-ui/README.md` 의 "위 막대 한 줄" 은 앱 이름이라 정했으므로 기본 대화에서는 앱 이름을 보인다.
- 탭 바와 옆 막대는 `web/src/components/shell/places.tsx` 의 `PlaceNav` 다. 입력창 상자는 `web/src/components/chat/composer.tsx` 의 `composer-shell` 이다.

## 의도 메모

- 얼굴은 에이전트 아바타 스펙이 비서 캐릭터로 바꿀 예정이라 `shell/assistant-face.tsx` 부품 하나로 둔다. 이모지가 아닌 인라인 SVG(28px 원, `bg-primary-soft`, 눈과 웃는 입을 `currentColor` 선, `aria-hidden`)다.
- 얼굴과 앱 이름을 한 묶음으로 두어 상태 줄이 보이는 동안 함께 숨긴다.

## 작업 항목

### 1. `web/src/components/shell/assistant-face.tsx` 신규

- `AssistantFace({ className })`, `data-testid="assistant-face"`.

### 2. `mobile-top-bar.tsx` 와 `app-shell.tsx`

- `MobileTopBar` 에 `face: boolean`. 켜면 제목 앞에 얼굴을 두고, 얼굴과 제목을 감싼 묶음에 `group-has-[[data-status-line]]/top:hidden` 을 단다.
- `app-shell.tsx`: 기본 대화(`onChat && purpose === "ROOM"`)면 제목을 앱 이름으로 둔다. `face` 는 대화 곳이고, 보관함 대화가 아니고, 보이는 제목이 앱 이름일 때만 켠다. 사용 사례, 연결, 설정 화면은 켜지 않는다.

### 3. `places.tsx`

- 탭 바: 바탕 `bg-card` 와 위 테두리, 탭은 `min-h-11 py-1 gap-0.5`. 아이콘을 `h-7 w-11 rounded-full` 상자로 감싸고 골라진 탭만 `bg-primary-soft`, 글자는 `text-foreground font-semibold`, 고르지 않은 탭은 `text-muted-foreground`.
- 옆 막대: 골라진 곳의 줄 전체에 `rounded-full bg-primary-soft` 와 `text-foreground font-semibold`. 고르지 않은 곳의 마우스 올림은 지금처럼 `text-foreground`.
- 골라진 표시로 `data-selected-pill` 을 알약 요소에 단다.

### 4. `composer.tsx`

- `composer-shell` 에 `shadow-float` 를 더한다. 모서리 `rounded-2xl`, 테두리 `border-input`, 원형 보내기 단추는 그대로다.

### 5. 기존 테스트의 위 막대 제목

- `web/test/browser/shell.spec.ts`, `web/test/browser/agent-team-room.spec.ts`, `web/test/browser/composer-start-agent.spec.ts` 의 휴대폰 위 막대 제목 단언을 앱 이름("검사용 비서")과 얼굴이 보이는 것으로 바꾼다.

## 검증

```bash
cd web && pnpm typecheck
cd web && pnpm lint
cd web && HEAVY_SLOTS=2 orch slot heavy -- pnpm test:browser test/browser/shell.spec.ts test/browser/agent-team-room.spec.ts test/browser/nav.spec.ts test/browser/mobile-composer.spec.ts test/browser/composer-start-agent.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/shell/assistant-face.tsx` | 신규 |
| `web/src/components/shell/mobile-top-bar.tsx` | 수정 |
| `web/src/components/shell/app-shell.tsx` | 수정 |
| `web/src/components/shell/places.tsx` | 수정 |
| `web/src/components/chat/composer.tsx` | 수정 |
| `web/test/browser/shell.spec.ts` | 수정 |
| `web/test/browser/agent-team-room.spec.ts` | 수정 |
| `web/test/browser/composer-start-agent.spec.ts` | 수정 |
