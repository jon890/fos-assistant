# 지난 선택 카드 열어 두기 기술 설계

[비서의 작업 상태 관리](../../agent/agent-work-loop/design.md) 적용 시 아래의 기존 규칙보다 이 절을 먼저 따른다. 사이트 변경은 서버가 선택을 저장한다. 하루가 지났거나 확인 대상이 바뀐 카드는 선택할 수 없다. 일반 질문의 답은 기존 대화 글로 판단한다. 일반 질문과 사이트 변경 카드 모두 답을 받으면 "선택했어요"와 고른 답을 보여 준다.

covers: `docs/features/chat/open-ask-cards/spec.md`

스펙의 요구와 결정은 [스펙](spec.md) 이 갖는다. 이 문서는 그것을 어느 코드가 어떻게 맡는지를 정한다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 카드 상태를 화면이 정한다. 답할 수 있는 자리의 카드는 답이 저장된 시각(`createdAt`)에서 24시간이 지나기 전이면 열림이다. 뒤에 다른 답이 와도 닫지 않는다(`superseded` 를 없앤다). 기한은 서버 시각으로 재고, 기한이 오면 타이머로 다시 그린다 |
| REQ2 | 지난 카드의 답은 그 답 메시지를 가리키는 답장(`reply.messageId`)으로 보낸다. 돌고 있는 turn 이 없으면 지금의 답장 보내기 길을, 있으면 대기 줄 길(REQ4)을 쓴다. 마지막 카드는 지금처럼 평범한 글이다. 두 카드 모두 카드가 든 답의 번호를 `askMessageId` 로 함께 보낸다. 서버가 하루 한도를 다 쓴 뒤에도 이어 하기로 볼지 정하는 표시다. 확인한 답이면 저장한 글 조각의 `askMessageId` 에 그 번호를 남기고 본문은 같다. 확인한 마지막 카드의 답이 대기 줄에서 기다리거나 카드와 답 사이에 다른 글이 먼저 저장됐으면, 카드가 열린 채 남지 않게 서버가 그 글에 `replyMessageId` 를 적는다([하루 한도 설계](../../admin/usage-daily-quota/design.md#시작-종류)) |
| REQ3 | 카드의 답함은 그 답을 가리키는 내 글(행, 행의 나눈 말풍선, 대기 말풍선)과 알림 줄을 건너뛴 바로 다음 내 글에서 답 꼴을 찾아 정한다(DECISION14). 저장된 칸에서 다시 계산하므로 새로 고쳐도 같다 |
| REQ4 | 대기 글 하나가 가리킨 메시지 번호(`replyMessageId`)를 갖는다. 대기 저장 요청이 그 번호를 받고 보통 답장과 같은 검사(`ReplyTargets`)를 거친다. 대기 말풍선은 그 번호로 인용 상자를 그린다 |
| REQ5 | Hermes 입력에 원래 답 전문이 "사용자가 집은 메시지" 구역으로 들어간다. 비서가 이어 가는지는 품질 묶음 `open-ask-cards` 문항으로 본다. 문항의 차례가 앞 차례의 답을 가리켜 보내도록 묶음 파일에 `replyTo` 칸을 더한다 |
| REQ6 | 답할 수 없는 자리(읽기 전용 대화, 이전 버전을 보는 중, 옮긴 줄)의 카드는 기한을 보지 않고 지금 읽기 전용 모양 그대로 둔다 |
| REQ7 | 합쳐 저장한 사용자 메시지의 글마다 경계(`chat_message.sent_parts`)가 그 글의 `replyMessageId` 를 갖는다. 화면은 나눈 말풍선마다 인용 상자를 그리고, 실행 입력은 그 글마다 구역 하나를 넣는다 |
| REQ8 | 인용 상자는 화면이 원래 답에서 그 답 꼴에 맞는 카드를 찾아 첫 질문 글을 보이고, 누르면 그 카드(`data-ask-index`)로 스크롤한다 |

## 책임과 경계

| 모듈 | 맡는 것 |
| --- | --- |
| 웹 `answer-body.tsx`, `ask-card.tsx` | 카드 상태(열림, 답함, 닫힘, 읽기 전용) 판정과 닫힘 문구 |
| 웹 `message-list.tsx` 와 새 `ask-replies.ts` | 카드마다 답할 수 있는지, 마지막 카드인지, 답함을 찾을 글 목록과 인용 상자의 첫 질문을 정한다 |
| 웹 `message-bubble.tsx`, `queued-bubble.tsx`, `queued-bubbles.ts`, `lib/pending-messages.ts` | 행, 나눈 말풍선, 대기 말풍선 위에 인용 상자를 그리고 대기 글과 경계의 `replyMessageId` 를 옮긴다 |
| 웹 새 `lib/ask-state.ts`, `use-ask-expired.ts` | 기한과 상태 판정, 답 꼴 찾기의 순수 함수와 기한 타이머다 |
| 웹 새 `server-clock.ts` | 서버 응답의 `Date` 머리로 기기 시계와의 차이를 기억하고 서버 시각을 낸다 |
| 웹 `use-conversation-queue.ts` | 카드 답을 보통 보내기(마지막 카드), 답장 보내기(지난 카드, 도는 turn 없음), 대기 줄(지난 카드, 도는 turn 있음) 가운데 하나로 보낸다 |
| backend `chat.conversation` | 대기 글(`PendingMessage`)과 글마다 경계(`SentParts.Part`)에 `replyMessageId` 칸을 더한다 |
| backend `chat.nextturn` | 대기 저장이 가리킨 번호를 `ReplyTargets` 로 검사한다 |
| backend `chat.reply` | `ReplyInput` 이 글마다 가리킨 메시지의 구역을 만든다 |
| backend `chat.turn` | 실행 입력을 만들 때 질문 줄의 답장과 글마다 답장을 함께 넣는다 |
| backend `quality` | 평가 문항 차례의 `replyTo` 로 앞 차례의 마지막 답을 가리켜 답장으로 보낸다 |

새 테이블과 새 컬럼은 없다. 두 칸 모두 이미 있는 JSON 칸(`conversation.pending_messages`, `chat_message.sent_parts`)에 들어간다.
의존 방향은 그대로다. `nextturn` 은 이미 `reply` 뒤에 있다(`SubFeatureOrder`).

## 인터페이스와 데이터

### 대기 저장 요청과 대기 줄

`POST /api/v1/chat/conversations/{id}/pending` 본문에 `replyMessageId`(선택, 숫자)를 더한다.
값이 있으면 `ReplyTargets.resolve` 로 이 대화의 집을 수 있는 메시지인지 보고, 아니면 보통 답장과 같은 `MESSAGE_NOT_FOUND` 로 거절한다. 그 글은 끼워 넣기(steer)를 하지 않는다.
웹 서버 라우트는 `replyMessageId` 가 양의 정수일 때만 넘긴다.

`conversation.pending_messages` JSON 의 글에 `replyMessageId` 칸을 더한다. 버전은 올리지 않고 비었으면 쓰지 않는다. 앞 이미지는 모르는 칸을 버리고 읽는다(이 저장소의 Jackson 기본값).
`PendingMessageView` 응답에도 `replyMessageId` 를 넣는다.

### 합친 사용자 메시지의 경계

`chat_message.sent_parts` 의 글마다 칸에 `replyMessageId` 를 더한다. 비었으면 쓰지 않는다(`NON_NULL`). 버전은 1 그대로다. 앞 이미지는 모르는 칸을 버리고 읽는다.
이력의 `parts` 와 `user` 사건도 같은 레코드라 그 칸이 함께 나간다.
합친 메시지의 `reply_message_id` 컬럼은 채우지 않는다. 글마다 가리킨 것이 다르므로 줄 하나의 답장 상자로 그리지 않는다.

### 실행 입력

`ReplyInput.section(conversationId, reply, partReplies)` 는 질문 줄 답장 구역 뒤에 글마다 구역을 하나씩 붙인다.
같은 메시지를 가리킨 글이 여럿이면 원래 글은 한 번만 넣고 그 글들을 함께 적는다.
글마다 구역은 "사용자가 이 메시지를 가리키며 아래 글 가운데 "글" 을 보냈다" 로 시작하고 원래 답 전문을 `<quoted-message>` 로 넣는다. 그림과 사진은 넣지 않는다. 카드의 답은 질문에 대한 답이라 그림이 필요 없고, 여러 구역의 그림 이름표 번호를 맞추는 일을 피한다.
글마다 가리킨 번호는 새 질문이면 `TurnIntent.Fresh.parts()`, 다시 만들기면 질문 줄의 `sentParts` 에서 꺼낸다. 글 내용은 질문 글을 경계 길이로 잘라 얻는다.

### 화면

카드 상태는 이렇다.

| 상태 | 조건 |
| --- | --- |
| 답함 | 답함을 찾을 글 가운데 하나가 그 카드의 답 꼴이다 |
| 읽기 전용 | 답할 수 없는 자리다. 읽기 전용 대화, 이전 버전을 보는 중(`latestView` 거짓이거나 그 답이 마지막 판이 아님), 흐르는 답, 옮긴 줄이 여기 든다 |
| 닫힘 | 답할 수 있는 자리이고 서버 시각이 `createdAt + 24시간` 이상이다. 문구는 "하루가 지나 닫힌 카드예요" |
| 열림 | 그 밖 |

답함을 찾을 글은 둘이다. 하나는 그 답 번호를 가리키는 내 글이다. 행의 `reply.messageId`, 행 `parts` 의 `replyMessageId`, 대기 말풍선의 `replyMessageId` 가 모두 든다. 다른 하나는 알림 줄을 건너뛴 바로 다음 내 글이다. 나눈 말풍선이면 가리킨 번호가 없는 말풍선 글마다 본다(DECISION8). 한 답의 모든 카드가 이 글들을 본다.

마지막 카드는 마지막 정규 줄인 저장된 답의 카드이고, 도는 turn 과 대기 말풍선이 없을 때다. 그 밖의 답할 수 있는 카드는 지난 카드다.
지난 카드를 누르면 `answerCard(text, replyTo, askMessageId)` 가 도는 turn 이 없고 대기 줄이 멈추지 않았으면 `send` 에 답장(`ReplyTarget`, `cardAnswer` 표시)을, 그 밖에는 `replyMessageId` 를 넣은 대기 저장을 부른다. 멈춘 줄이 있을 때 바로 보내면 멈춘 글을 앞지르기 때문이다. 답장 보내기를 서버가 바쁘다고(`CONVERSATION_BUSY`) 거절하면 `cardAnswer` 인 답장은 대기 저장으로 넘긴다. 입력창의 답장 보내기는 지금처럼 답이 끝난 뒤에만 된다.
대기 저장이 도는 중에 다른 카드를 누르면 지금 입력창 대기와 같이 받지 않고, 카드는 열린 채 남아 다시 누를 수 있다.
카드 답의 대기 말풍선을 취소하면 그 글을 입력창에 되돌리지 않는다. 카드가 다시 열리므로 카드에서 고른다.

인용 상자는 `ReplyPreview` 를 그대로 쓴다. 원래 답이 화면에 있고 그 안의 카드 하나가 글과 답 꼴이 맞으면 상자 글을 그 카드 첫 질문의 `text` 로 바꾸고 그림은 빼며, 누르면 그 카드로 간다. 카드는 새 속성 `data-ask-index`(답 안의 카드 순번)로 찾는다. 원래 답이 아직 없으면 행은 서버의 `excerpt` 를, 나눈 말풍선과 대기 말풍선은 "지난 선택 카드에 한 답" 을 보이고 누르면 원래 답을 열어 그 자리로 간다.

서버 시각은 이력 첫 쪽 응답의 `Date` 머리에서 기기 시계와의 차이를 얻는다. 머리가 없으면 차이는 0이다. 기한 타이머는 남은 시간 뒤 한 번 다시 그리고, 창이 다시 보일 때도 다시 잰다.
위 막대와 옆 패널(`activeAsk`)은 지금처럼 마지막 카드만 세고, 기한이 지난 카드는 세지 않는다(DECISION15).

## 실패와 일관성

- 지난 카드 답의 대기 저장이 실패하면 지금 대기 저장 실패와 같은 오류 문구를 보이고 카드는 열린 채 남는다.
- 대기 말풍선을 취소하면 화면이 그 말풍선을 지우고, 카드는 답함을 찾을 글을 잃어 기한 안이면 다시 열린다. 다른 창은 `pending` 사건으로 줄을 다시 읽어 같아진다.
- 두 창에서 같은 카드에 답하면 둘 다 간다(DECISION11). 서버는 막지 않는다.
- 배포 순서는 backend 와 웹이 한 이미지 묶음이라 따로 정하지 않는다. 앞 이미지로 되돌리면 대기 줄과 `sent_parts` 의 새 칸을 버리고 읽는다. 그 글은 답장 정보 없이 평범한 글로 간다.
- 나눠 받은 기록에서 인용 상자를 눌러 원래 답 주변만 받으면, 그 답을 가리키는 내 글이 빈 구간에 남아 카드가 잠시 열림으로 보일 수 있다. 빈 구간을 채우면 답함이 된다. 기한 안의 카드는 대부분 끝부분에 있어 받아들인다.
- 도는 turn 이 없을 때 지난 카드에 답하면 지금의 답장 길을 써서 그 답의 그림도 함께 들고, 대기 줄 길은 그림을 넣지 않는다(DECISION4). 카드 답에는 그림이 쓰이지 않아 두 길의 차이를 받아들인다.

## 따뜻한 동반자 PR4 와의 관계

같은 화면을 고치는 브랜치 `ui-redesign-pr4` 가 `answer-body.tsx`, `message-bubble.tsx`, `user-bubble.tsx` 를 조금 고친다. 이 PR 은 카드 상태와 답장 속성만 바꾸고 모양은 건드리지 않는다. 먼저 머지된 쪽에 맞춰 다른 쪽이 합친다.

## 다른 기능의 규칙 변경

| 바뀌는 규칙 | 고칠 파일 |
| --- | --- |
| 선택 카드 닫힘이 생기는 때 | `docs/features/chat/warm-companion/README.md`, `docs/features/chat/warm-companion/design.md` 의 상태 표 |
| 답이 도는 중 답장 금지(chat-reference DECISION18)의 예외 | `docs/features/chat/chat-reference/README.md` |
| 인용 상자의 글(chat-reference DECISION17)의 예외 | `docs/features/chat/chat-reference/README.md` |
| 질문 카드가 갈리는 지점 네 줄 | `docs/features/chat/chat/README.md` |
| 대기 줄 JSON 의 새 칸 | `docs/adr/ADR-048-…` 의 저장 자리 표, `backend/docs/data-schema.md` 의 `pending_messages` |
| `sent_parts` 의 새 칸 | `docs/features/chat/instant-bubble/design.md` 의 칸 표, `backend/docs/data-schema.md` 의 `sent_parts` |
| 위 막대와 패널의 묻는 카드 판정 | `docs/features/browser/user-browser/design.md` 의 "묻는 카드" |
| 평가 묶음 차례의 칸 | `docs/features/admin/agent-quality/design.md` 의 "묶음 파일" |

## 검증 전략

| ID | 경계 | 확인 |
| --- | --- | --- |
| REQ1, REQ6 | 웹 단위 테스트 | 카드 상태 판정 함수(기한 전후, 답할 수 없는 자리)와 서버 시각 차이 |
| REQ1, REQ3, REQ8 | 브라우저 테스트(360px, 넓은 화면) | 새 답이 와도 앞 카드가 눌러지고, 누르면 인용 상자가 붙고 카드가 답함이 되며, 새로 고쳐도 같고, 상자를 누르면 카드로 간다. 기한 지난 카드의 닫힘 문구는 이력 응답의 저장 시각을 25시간 전으로 바꿔 본다. 기기 시계를 돌리면 서버 시각 차이에 상쇄된다 |
| REQ2, REQ4, REQ7 | backend 통합 테스트(가짜 Hermes) | 지난 카드 답장과 대기 글 둘의 실행 입력에 원래 답 전문이 글마다 구역으로 든다. `sent_parts` 에 글마다 번호가 남는다. 대기 저장의 남의 번호 거절 |
| REQ4, REQ7 | 웹 단위 테스트 | 대기 말풍선과 나눈 말풍선의 가리킨 번호로 답함을 찾는다. 취소하면 다시 열림 |
| REQ5 | 품질 묶음 `open-ask-cards` | 배포 뒤 코디네이터가 돌린다 |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 글마다 가리킨 번호를 둘 곳 | 기존 JSON 칸(`pending_messages`, `sent_parts`)의 새 칸 | 작성자 | 테이블을 늘리지 않는다는 저장소 결정을 따른다. 글마다 경계가 이미 그 칸에 있어 같은 수명이다 |
| DECISION2 | 서버 시각을 얻는 방법 | 이력 응답의 `Date` 머리로 기기와의 차이를 잰다 | 작성자 | 새 API 를 두지 않는다. 초 단위 오차는 24시간 기한에 영향이 없다 |
| DECISION3 | 인용 상자의 첫 질문을 정하는 자리 | 화면이 원래 답에서 카드를 찾는다. 원래 답이 없으면 대신 글을 보인다 | 작성자 | 답 꼴 판정(`recoverAnswers`)이 화면에 있고, 서버에 같은 해석을 또 두면 두 곳이 어긋난다. 기한 안의 카드는 대부분 화면에 있다 |
| DECISION4 | 글마다 구역의 그림 | 넣지 않는다 | 작성자 | 카드 답은 질문의 답이다. 구역마다 그림 이름표 번호를 맞추지 않아도 된다 |
| DECISION5 | 이전 버전을 보는 중 카드 | 모든 카드를 읽기 전용으로 둔다 | 작성자 | 지금도 이전 버전을 보는 동안 마지막 카드를 누르지 못한다. 보는 판과 다른 판의 일을 이어 가지 않게 한다 |
