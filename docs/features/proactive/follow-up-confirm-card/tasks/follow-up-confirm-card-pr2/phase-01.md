# Phase 01. 대화의 확인 카드 화면

**Execution profile**: standard

## 목표

대화 화면이 할 일 끝내기 확인 카드를 읽어 그리고, 카드의 두 단추가 할 일을 끝내거나 그대로 두게 한다.
PR1 이 서버 저장과 API 를 더했고, 카드를 만드는 도구 연결(PR3)보다 화면이 먼저 나가야 "카드를 눌러 달라" 는 답에 카드가 없는 때가 생기지 않는다.

**범위 외**: 카드를 만드는 끝내기 도구(PR3), 바깥 글 범위(PR4), "할 일" 화면과 그 API(REQ11 이라 바꾸지 않는다), 서버 코드.

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ4, REQ5, REQ11

**근거 문서**: `docs/features/proactive/follow-up-confirm-card/spec.md`, `docs/features/proactive/follow-up-confirm-card/design.md` 의 "카드 상태", "API", "화면", "실패와 일관성"

- 계약은 이미 있다. `contracts/control-plane/chat.yaml` 의 `GET /api/v1/chat/conversations/{conversationId}/follow-up-confirms`(`FollowUpConfirmView[]`), `contracts/control-plane/proactive.yaml` 의 `POST /api/v1/follow-ups/{id}/confirms/{answerExecutionId}/keep`. 스키마 `FollowUpConfirmView`(`followUpId`, `answerExecutionId`, `state`, `title`, `dueAt`)와 `FollowUpConfirmState`(`ASK`, `KEPT`, `DONE`, `DROPPED`, `MISSING`)는 `contracts/control-plane/common.yaml` 에 있다. web 의 타입은 `pnpm contracts` 가 만드는 `components["schemas"]` 에서 읽는다.
- 따를 패턴은 답 아래 할 일 카드다. `web/src/components/chat/use-room-follow-ups.tsx`(읽는 때: `refreshKey` 와 `ATTENTION_CHANGED_EVENT`), `web/src/components/chat/follow-up-card.tsx`(단추, 오류 `Notice`, 평문 제목), `web/src/lib/follow-up-api.ts`(`followUpRequest` 가 성공 뒤 `ATTENTION_CHANGED_EVENT` 를 낸다).
- 프록시 라우트 패턴은 `web/src/app/api/chat/conversations/[conversationId]/follow-ups/route.ts`(GET)와 `web/src/app/api/chat/conversations/[conversationId]/tasks/[taskId]/stop/route.ts`(숫자 경로 검증, `rejectCrossOrigin`)다. 브라우저는 lib 도우미만 부른다(rule-55).
- 조립 자리는 `web/src/components/chat/use-conversation-todo.tsx` 다. `answerTaskSlots` 의 `followUpsFor` 와 `resultTodos`, `looseCards`, `tasksVersion` 에 확인 카드를 더한다.
- 화면 문구는 rule-58(해요체, 제품 용어)을 따른다. 머리 "할 일을 끝낼까요?" 는 스펙 DECISION3 이 정한 확인 질문이라 질문형을 쓴다.

## 의도 메모

- 기존 `FollowUpCard` 를 넓히지 않고 새 카드를 둔다. 스펙 DECISION3 이 "지금 할 일 카드를 그대로 보이면 끝내자는 질문인지 알기 어렵다" 고 정했다. 할 일 카드의 고치기, 그만둠 단추도 확인 카드에는 없다.
- 끝냄은 새 API 없이 `finishFollowUp` 를 그대로 부른다(설계 DECISION2). 끝냄과 그대로 둠 모두 성공이든 409 든 `ATTENTION_CHANGED_EVENT` 를 내 카드와 할 일 카드, "할 일" 곳의 점이 다시 읽게 한다. 409 를 오류 문구로 남기지 않는다. 다시 읽으면 카드가 실제 상태(끝남, 그만둠)를 보이기 때문이다. 그 밖의 실패는 카드 안에 오류 문구를 보인다.
- 확인 카드는 기본 대화만이 아니라 모든 대화에서 읽는다(설계 "화면"). 위 막대 "확인할 일" 셈에는 넣지 않는다. 할 일 제안 카드도 세지 않는 지금 규칙과 같고, 설계가 셈을 정하지 않았다.
- 빈 목록이면 아무것도 그리지 않는다(설계 "배포 순서").
- 모든 대화에서 읽는 규칙은 브라우저 테스트로 보지 않는다. 지금 웹은 기본 대화가 아닌 대화 주소를 기본 대화로 돌려보내(`web/test/browser/conversation-requests.spec.ts`) 그 화면을 열 수 없다. 훅에 `room` 조건이 없는지를 diff 로 본다.

## 작업 항목

### 1. API 도우미와 프록시 라우트

- `web/src/lib/follow-up-api.ts` 에 `FollowUpConfirm = components["schemas"]["FollowUpConfirmView"]`, `readFollowUpConfirms(conversationId)`(GET `/api/chat/conversations/{id}/follow-up-confirms`), `keepFollowUpConfirm(followUpId, answerExecutionId)`(POST `/api/follow-ups/{id}/confirms/{answerExecutionId}/keep`, 성공 뒤 사건)를 더한다.
- 새 라우트 `web/src/app/api/chat/conversations/[conversationId]/follow-up-confirms/route.ts`(GET, `isConversationId` 검사)와 `web/src/app/api/follow-ups/[id]/confirms/[answerExecutionId]/keep/route.ts`(POST, `rejectCrossOrigin`, `isPublicId`, 양의 정수 검사).

### 2. 카드와 읽기 훅

- `web/src/components/chat/follow-up-confirm-card.tsx`: `data-testid="follow-up-confirm-card"`, `data-confirm-state`. 머리 "할 일을 끝낼까요?", 제목(평문, `MISSING` 이면 없음), 기한(`formatWhen`). `ASK` 면 "끝냄", "끝내지 않기" 단추, 나머지는 상태 글("끝남", "그만둠", "그대로 둠", "찾을 수 없음")만. 요청 결과에는 HTTP 상태가 없으므로 끝냄과 끝내지 않기 모두 `!result.ok` 이고 `result.code` 가 `FOLLOW_UP_STATE_CONFLICT`(409)나 `FOLLOW_UP_NOT_FOUND`(404)면 카드가 `ATTENTION_CHANGED_EVENT` 를 직접 내고 오류 문구를 비운다. 그 밖의 실패는 카드 안에 오류 문구를 보인다.
- `web/src/components/chat/use-follow-up-confirms.tsx`: `useRoomFollowUps` 와 같은 `refreshKey` 와 `ATTENTION_CHANGED_EVENT` 로 읽되 `room` 조건을 두지 않아 모든 대화에서 읽고, `forAnswer(executionId)` 와 `loose`(답이 보이지 않는 `ASK` 만), `version` 을 준다.

### 3. 조립

`use-conversation-todo.tsx` 가 답 아래 슬롯과 결과 메시지 아래(`resultTodos`)에 할 일 카드 뒤로 확인 카드를 더하고, `looseCards` 에 `followUps.loose` 다음으로 확인 카드의 `loose` 를 더하고, `tasksVersion` 에 `version` 을 더한다.

### 4. 브라우저 테스트

`web/test/browser/follow-up-confirm-card.spec.ts`. 확인 카드 목록과 keep, done 을 `page.route` 대역으로 준다(서버 상태 규칙은 PR1 의 backend 통합 테스트가 본다). 사례:
- 다섯 상태: 답 아래 카드가 상태마다 글을 보이고 `ASK` 만 단추가 있다
- 끝냄: 누르면 done API 를 부르고, 다시 읽어 "끝남" 이 되고 단추가 사라진다
- 끝내지 않기: keep API 를 부르고, 다시 읽어 "그대로 둠" 이 된다
- 409: 끝냄과 끝내지 않기가 409 면 오류 문구 없이 다시 읽은 상태를 보이고, 그 밖의 실패는 카드 안에 오류 문구를 보인다
- 숨은 답: 보이지 않는 답 번호의 `ASK` 카드는 대화 맨 아래에 그리고, 같은 답 번호의 `DONE` 카드는 그리지 않는다
- 빈 목록: 카드가 없다

## 검증

```bash
cd web && pnpm lint
cd web && pnpm format:check
cd web && pnpm typecheck
cd web && pnpm test:node
cd web && pnpm test:browser follow-up-confirm-card.spec.ts
cd web && pnpm test:browser room-follow-ups.spec.ts
node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 답 하나가 있는 대화, 그 답 번호의 `ASK` 카드 대역 | `follow-up-confirm-card.spec.ts` 의 다섯 상태 사례 | 답 아래에 "할 일을 끝낼까요?" 와 할 일 제목, 끝냄과 끝내지 않기 단추가 보인다 | 로컬 브라우저 테스트(데스크톱, 모바일), Control Plane 테스트 서버 | worker | 없음 | PR 전 |
| REQ2 | `ASK` 카드 대역, done 과 keep 대역 | 끝냄과 끝내지 않기 사례 | 끝냄은 done API 를 한 번 부르고 카드가 "끝남", 끝내지 않기는 keep API 를 부르고 카드가 "그대로 둠" 이 되며 단추가 없다 | 같음 | worker | 없음 | PR 전 |
| REQ4 | 대역 목록의 제목과 기한 | 다섯 상태 사례 | 카드 제목과 기한이 목록 응답의 값이다. 답 글과 상관없다 | 같음 | worker | 없음 | PR 전 |
| REQ5 | `DONE`, `DROPPED`, `KEPT`, `MISSING` 카드 대역, 409 를 주는 done 대역 | 다섯 상태 사례와 409 사례 | 상태 글만 보이고 단추가 없다. 409 뒤 다시 읽어 "끝남" 이 보인다 | 같음 | worker | 없음 | PR 전 |
| REQ11 | 변경 파일 목록 | `git diff --stat origin/main -- web/src/app/todo web/src/components/todo web/src/app/api/follow-ups/route.ts` 가 빈지 본다 | 바뀐 파일이 없다 | 로컬 | worker | 없음 | PR 전 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `web/src/lib/follow-up-api.ts` | 수정 (확인 카드 타입, 읽기와 그대로 둠 도우미) |
| `web/src/app/api/chat/conversations/[conversationId]/follow-up-confirms/route.ts` | 신규 |
| `web/src/app/api/follow-ups/[id]/confirms/[answerExecutionId]/keep/route.ts` | 신규 |
| `web/src/components/chat/follow-up-confirm-card.tsx` | 신규 |
| `web/src/components/chat/use-follow-up-confirms.tsx` | 신규 |
| `web/src/components/chat/use-conversation-todo.tsx` | 수정 (조립) |
| `web/test/browser/follow-up-confirm-card.spec.ts` | 신규 |
| `docs/features/proactive/follow-up-confirm-card/README.md` | 수정 (현재 상태 문장) |
