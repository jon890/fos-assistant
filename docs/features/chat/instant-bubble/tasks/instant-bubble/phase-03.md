# Phase 03. 대기 글을 대화 맨 아래 말풍선으로 그리고 행 말풍선을 나눠 읽음을 보인다

**Execution profile**: standard

## 목표

입력창 위 대기 칸 대신 목록 맨 끝, 도는 답과 턴 오류 줄 아래에 대기 말풍선을 그리고, 마지막 말풍선 아래에 상태 글("답이 끝나면 읽어요", 멈췄으면 "멈춰 뒀어요" 와 "보내기")을 둔다. 행 말풍선을 경계대로 나누고 읽음 자리에 "읽음" 을 둔다. 읽기 전 말풍선의 메뉴에는 "보내기 취소" 하나만 둔다.

**범위 외**: 내 말풍선의 색과 모양(따뜻한 동반자 PR4). steer 를 켠 설치의 화면은 지금 그대로다(스펙 DECISION6).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ4, REQ5, REQ6, REQ7, REQ9

**근거 문서**: `docs/features/chat/instant-bubble/spec.md`, `docs/features/chat/instant-bubble/design.md`("화면", "따뜻한 동반자 PR4 와의 관계")

- 목록은 `web/src/components/chat/message-list.tsx`(390줄), 말풍선은 `message-bubble.tsx`, 입력창 위 상자는 `pending-queue.tsx`, 연결은 `conversation-session-view.tsx`(400줄)다. 화면 TS 파일 상한이 400줄이라 새 부품은 새 파일로 뺀다.
- 길게 누르기 메뉴는 `reply-menu.tsx` 의 `useReplyMenu` 다. 항목을 고르게 넓혀 "보내기 취소" 만 두는 모드를 더한다.
- phase 2 의 `sentBubbles`, `readMarkerTarget`, 화면이 아는 대기 글(`QueuedState`)을 쓴다.
- 기존 브라우저 테스트 `web/test/browser/chat-queue.spec.ts` 는 입력창 위 대기 칸(`pending-queue`, `pending-item`, `pending-release`)을 본다. 새 자리에 맞춰 고친다.

## 의도 메모

- 사람 말풍선 상자를 `message-bubble.tsx` 안의 부품 하나(`UserBubbleBox`)로 모아 대기 말풍선도 같은 부품을 쓴다. PR4 가 클래스를 고치면 둘 다 바뀐다.
- 저장된 행 말풍선은 등장 움직임이 없고(`unsaved` 일 때만), 대기 말풍선도 처음 나타날 때만 움직인다. 바뀌는 순간 보이는 변화는 상태 글뿐이다.
- 입력창은 다시 만들어지지 않는다(rule-69). 대기 말풍선은 목록 안에 있어 입력창 트리와 무관하다.

## 작업 항목

### 1. 말풍선과 상태 글

- `message-bubble.tsx`: 사람 말풍선 상자를 `UserBubbleBox` 로 모은다. 사용자 행은 `sentBubbles(turn)` 로 말풍선 여러 개를 그린다. 길게 누르기 메뉴는 말풍선마다 걸어 복사는 그 말풍선의 글, 답장은 행 전체를 집는다(설계 DECISION8). 스킬 칩은 첫 말풍선, 버전 넘기기와 첨부는 마지막 말풍선에 둔다. 각 말풍선은 자기 `sentAt` 을 시각으로 보인다. 맡김 줄 아래에 "읽음" 을 둔다(`readMarker` 속성).
- `web/src/components/chat/queued-bubble.tsx`(신규): 대기 말풍선 묶음. 마지막 말풍선 아래 상태 글 하나. `held` 면 "멈춰 뒀어요" 와 "보내기"(읽기 전용 대화는 단추 없음), 아니면 "답이 끝나면 읽어요". 확인 읽기로 읽음 표시한 말풍선은 상태 글 대신 읽음 자리 규칙을 따른다. 메뉴는 휴대폰 길게 누름, PC 는 말풍선 위 단추로 "보내기 취소" 하나다.
- `reply-menu.tsx`: 항목 목록을 받는 모드를 더한다.

### 2. 목록과 연결

- `message-list.tsx`: 목록 끝(턴 오류 줄 뒤)에 대기 말풍선을 그리고, 빈 목록 판정에 대기 말풍선을 넣는다. 읽음 자리를 `readMarkerTarget` 로 정해 그 행에만 `readMarker` 를 넘긴다. 대기 말풍선이 생기면 맨 아래로 내린다(`tailVersion` 에 넣는다).
- `message-list-types.ts`: 대기 말풍선과 취소, 보내기 콜백 속성.
- `pending-queue.tsx`: steer 글(`messageId` 가 찬 글, `steering`)만 그린다. "보내기" 는 보통 대기 글이 없을 때만 상자에 둔다.
- `conversation-session-view.tsx`: 상자에 steer 글만, 목록에 대기 말풍선을 넘긴다. 줄이 400을 넘지 않게 목록에 넘기는 대기 말풍선 속성을 `web/src/components/chat/queued-list-props.ts`(신규) 로 뺀다. `message-list.tsx` 도 400을 넘으면 대기 말풍선 그리기를 `queued-bubble.tsx` 에 둔다.
- 나눠 받은 기록은 맨 끝 범위를 늘 갖고 있어 목록 끝이 최신이다. 그래서 대기 말풍선과 "읽음" 은 앞쪽 기록을 보는 중에도 목록 끝 기준으로 그린다. 목록의 `latestView` 는 고른 버전이 최신인지라 답이 흐르는 동안 거짓이므로 이 판정에 쓰지 않는다.

### 3. 브라우저 테스트

- `web/test/browser/chat-queue.spec.ts`: 답이 도는 중 "창가로" 를 보내면 도는 답 아래 대기 말풍선이 생기고 입력창 위 상자가 없다. 둘을 보내면 마지막 말풍선에만 "답이 끝나면 읽어요". 차례가 열리면 마지막 말풍선 아래 "읽음" 으로 바뀌고 말풍선 둘이 그대로이며, 새로 고친 뒤에도 같다. "보내기 취소" 로 글이 입력창에 돌아온다. 중지하면 "멈춰 뒀어요" 와 "보내기". 상한을 넘긴 글은 말풍선 없이 입력창에 남는다. 휴대폰 폭에서 길게 누르면 "보내기 취소" 하나뿐이다.
- `chat-queue.spec.ts` 의 멈춤 사례를 넓힌다: 멈춘 동안 새 글을 보내면 뒤에 붙고, 멈춘 말풍선마다 "보내기 취소" 가 있다. 실행 한도로 멈춘 경우는 같은 `held` 라 따로 사례를 두지 않는다.
- `chat-queue.spec.ts` 에 다시 생성 사례: 말풍선 둘 뒤의 답을 다시 생성해도 말풍선 둘이 그대로다.
- `web/test/browser/ask-card.spec.ts`: 대기 줄이 멈춘 동안(목록의 카드는 답이 돌지 않을 때만 누를 수 있다) 질문 카드의 답을 고르면 대기 말풍선으로 생긴다.
- `web/test/browser/read-only-conversation.spec.ts`, `web/test/browser/composer-send-flow.spec.ts`: 대기 칸(`pending-item`, `pending-release`)을 보던 단언을 대기 말풍선으로 바꾼다. 읽기 전용 대화는 지금처럼 취소만 되고 "보내기" 는 없다.
- 휴대폰과 PC 스크린샷을 저장소 밖 임시 폴더에 남긴다(PR 본문에 경로).

### 4. 문서

- `docs/features/chat/instant-bubble/README.md`: `상태:` 줄과 지금 동작 요약. `node scripts/docs/move-features.ts` 로 영역 목록을 다시 만든다.
- `docs/features/chat/chat/README.md` 의 "응답 중에 보낼 때": 대기 말풍선과 읽음 자리.
- 끝난 계획서 `docs/features/chat/instant-bubble/tasks/instant-bubble/` 를 이 phase 커밋에서 지운다.

## 검증

```bash
cd web && node --test test/unit/queued-bubbles.test.ts test/unit/pending-queue-visibility.test.ts
cd web && pnpm typecheck
cd web && pnpm lint
cd web && pnpm format:check
cd web && HEAVY_SLOTS=2 orch slot heavy -- pnpm test:browser test/browser/chat-queue.spec.ts test/browser/ask-card.spec.ts test/browser/chat-steer.spec.ts test/browser/chat-reply.spec.ts test/browser/read-only-conversation.spec.ts test/browser/composer-send-flow.spec.ts
node scripts/checks/check-file-length.mjs
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/components/chat/message-bubble.tsx` | 수정 |
| `web/src/components/chat/queued-bubble.tsx` | 신규 |
| `web/src/components/chat/reply-menu.tsx` | 수정 |
| `web/src/components/chat/message-list.tsx` | 수정 |
| `web/src/components/chat/message-list-types.ts` | 수정 |
| `web/src/components/chat/pending-queue.tsx` | 수정 |
| `web/src/components/chat/conversation-session-view.tsx` | 수정 |
| `web/test/browser/chat-queue.spec.ts` | 수정 |
| `web/test/browser/ask-card.spec.ts` | 수정 |
| `web/test/browser/read-only-conversation.spec.ts` | 수정 |
| `web/test/browser/composer-send-flow.spec.ts` | 수정 |
| `web/src/components/chat/queued-list-props.ts` | 신규 |
| `docs/features/chat/instant-bubble/README.md` | 수정 |
| `docs/features/chat/chat/README.md` | 수정 |
| `docs/features/chat/README.md` | 수정 |
