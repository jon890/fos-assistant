# Phase 02. 메인 내비게이션의 "할 일" 곳과 점

**Execution profile**: standard

## 목표

탭 바와 옆 막대를 대화, 할 일, 사용 사례, 연결, 설정 다섯 곳으로 만들고, 사용자의 열린 할 일이 하나라도 있으면 "할 일" 곳에 점을 붙인다.

**범위 외**: `/todo` 화면의 내용(phase 03). 위 막대 "할 일" 단추와 옆 패널(PR2).

## 컨텍스트

- 곳 목록은 `web/src/components/shell/places.tsx` 의 `PLACES`, 곳 판정은 `place-of.ts` 의 `placeOf`. 탭 바는 `grid-cols-4`.
- 지금 "할 일" 단추의 점 모양은 `use-conversation-todo.tsx` 의 `entry`(`size-2 rounded-full bg-primary`).
- 할 일 요청 도우미 `web/src/lib/follow-up-api.ts` 는 성공하면 `ATTENTION_CHANGED_EVENT` 를 보낸다. 점 provider 는 이 사건을 듣고 다시 읽는다.
- 서버 `GET /api/v1/follow-ups` 는 `PROPOSED` 와 `OPEN` 을 준다(`FollowUpService.list`). 웹 경로 `web/src/app/api/follow-ups/route.ts` 에는 POST 만 있다. 서버 라우트 규칙은 rule-55.
- 화면 틀 `web/src/components/shell/app-shell.tsx` 의 `AppShell` 이 provider 를 감싼다(`NotificationsProvider` 와 같은 자리).
- 열린 PR #1234(지난 대화 없애기)가 `place-of.ts` 와 `app-shell.tsx` 를 고친다. 먼저 머지된 쪽 위에 합친다.

**요구사항**: REQ1

**근거 문서**: `docs/features/chat/todo-screen/design.md` 의 "메인 내비게이션과 점(PR1)", 설계 DECISION8, DECISION9

## 의도 메모

- 점 provider 는 기본 대화의 할 일 읽기(`useRoomFollowUps`)가 알린 열린 수도 받아 따로 요청하지 않는다. 기본 대화 hook 은 아직 패널 때문에 대화 단위로 읽으므로 그 결과의 `OPEN` 수를 알린다.
- 점은 숫자 없이 붙이고, 링크 이름은 "할 일, 볼 것이 있어요" 로 알린다(지금 단추와 같은 말).

## 작업 항목

### 1. `places.tsx`, `place-of.ts`

`PlaceKey` 에 `todo`, `PLACES` 둘째에 `{ key: "todo", href: "/todo", label: "할 일", icon: ListTodo }`. 탭 바 `grid-cols-5`. `placeOf` 는 `/todo` 와 그 아래를 `todo` 로 본다. `PlaceNav` 가 `dots` 를 받아 아이콘 옆에 점을 그리고 `aria-label` 을 바꾼다.

### 2. `web/src/components/shell/todo-dot.tsx`(새)

`TodoDotProvider({ enabled })` 와 `useTodoDot()`, `useReportOpenFollowUps()`. 처음에 `readFollowUps()` 로 읽고, `ATTENTION_CHANGED_EVENT` 에 다시 읽는다. 알린 수가 오면 그 값으로 점을 정한다.

### 3. `follow-up-api.ts` 의 `readFollowUps()`, `app/api/follow-ups/route.ts` 의 GET

### 4. `app-shell.tsx` 가 provider 로 감싸고 `PlaceNav` 두 곳에 점을 준다. `use-room-follow-ups.tsx` 가 읽은 `OPEN` 수를 알린다

### 5. 테스트

- `web/test/node/place-of.test.ts`: `/todo`, `/todo/x` 가 `todo`.
- 브라우저 테스트 `shell.spec.ts`, `warm-chat-screen.spec.ts`, `loading.spec.ts`, `motion.spec.ts` 의 네 곳 전제를 다섯 곳으로(phase 04 에서 실행).

## 검증

```bash
cd web && node --test test/node/place-of.test.ts
cd web && pnpm typecheck
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/shell/places.tsx` | 수정 |
| `web/src/components/shell/place-of.ts` | 수정 |
| `web/src/components/shell/todo-dot.tsx` | 신규 |
| `web/src/components/shell/app-shell.tsx` | 수정 |
| `web/src/components/chat/use-room-follow-ups.tsx` | 수정 |
| `web/src/lib/follow-up-api.ts` | 수정 |
| `web/src/app/api/follow-ups/route.ts` | 수정 (GET) |
| `web/test/node/place-of.test.ts` | 수정 |
