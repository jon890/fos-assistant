# 대화 답장 흐름

사용자가 대화의 메시지나 그림을 집어 답장을 보낸 때부터 Control Plane 이 집은 것을 검사해 질문 줄에 적고, 비서가 집은 글과 그림을 실행 입력으로 받아 답할 때까지의 흐름이다.

대조: 2026-12-08 (main e2829eabd)

기능의 핵심과 문서 자리는 [README](README.md) 가, 요구와 결정은 [스펙](spec.md), 구조는 [설계](design.md) 가 갖는다.

```mermaid
---
config:
  look: handDrawn
---
flowchart TD
  pick[메시지나 그림을 집어 답장을 고른다]:::web
  busy{답을 만드는 중인가}:::web
  card[지난 선택 카드의 답만 인용 상자가 붙은 대기 말풍선이 된다]:::web
  send[흐르는 보내기에 reply 를 함께 보낸다]:::web
  check{ReplyTargets 가 대화를 잠그고 집은 것을 검사한다}:::cp
  reject[404, 409, VALIDATION_FAILED 로 거절하고 아무것도 저장하지 않는다]:::cp
  save[질문 줄의 세 칸에 집은 메시지와 사진, 그림을 적는다]:::cp
  input[ReplyInput 이 사용자가 집은 메시지 구역과 줄인 사본을 넣는다]:::cp
  answer[비서가 집은 글과 그림을 보고 답한다]:::hermes
  box[이력의 내 말풍선 위에 인용 상자를 그린다]:::web

  pick --> busy
  busy -- 아니오 --> send --> check
  busy -- 예 --> card
  check -- 통과 --> save --> input --> answer
  check -- 실패 --> reject
  save --> box

  classDef web fill:#dbeafe,stroke:#1d4ed8
  classDef cp fill:#dcfce7,stroke:#15803d
  classDef hermes fill:#fef3c7,stroke:#b45309
  classDef plugin fill:#fce7f3,stroke:#be185d
```

색은 층이다. 파랑은 화면, 초록은 Control Plane, 노랑은 Hermes 와 그 안의 모델이다.

| 단계 | 맡는 층 | 자세한 절 |
| --- | --- | --- |
| 보내기와 검사 | 화면, Control Plane | [보내기와 검사](#보내기와-검사) |
| 실행 입력 | Control Plane | [실행 입력](#실행-입력) |
| 이력의 인용 상자 | Control Plane, 화면 | [이력의 상자](#이력의-상자) |

## 멈춤과 실패

- 집은 메시지가 없거나 다른 대화의 것이면 `MESSAGE_NOT_FOUND`, 집은 사진의 보관 기간이 지났거나 그림 파일이 없으면 `REPLY_SOURCE_UNAVAILABLE` 이고 아무것도 저장하지 않는다.
- 다시 만들기는 질문 줄의 칸으로 같은 구역을 만들고, 그사이 쓸 수 없게 된 사진과 그림은 빼고 쓸 수 없다고 적는다.

## 보내기와 검사

흐르는 보내기(`POST /api/v1/chat/messages/stream`)가 `reply: {messageId, attachmentId?, imagePath?}` 를 받는다. 흐르지 않는 보내기는 `reply` 가 있으면 `VALIDATION_FAILED` 다.
`chat.reply` 의 `ReplyTargets` 가 대화를 잠그고 질문을 저장하기 전에 검사한다.

| 경우 | 결과 |
| --- | --- |
| 없는 메시지, 다른 대화나 다른 사용자의 메시지, 옮긴 줄이 아닌 알림 줄, steer 말풍선, 그 메시지의 것이 아닌 사진이나 그림 | `MESSAGE_NOT_FOUND`(404). 아무것도 저장하지 않는다 |
| 집은 사진의 보관 기간이 지났거나 지워졌다. 집은 그림 파일이 없다 | `REPLY_SOURCE_UNAVAILABLE`(409). 아무것도 저장하지 않는다 |
| 대화 없는 첫 보내기, `@` 맡김과 함께, 사진과 그림을 함께 집었다 | `VALIDATION_FAILED` |

기본 대화의 옮긴 줄(`[옮긴 결과]`, [에이전트 팀](../../agent/agent-team/flow.md) 의 "대화방")은 집을 수 있다. 입력 구역은 쓴 사람을 "다른 대화에서 사람 없이 돈 실행" 으로 적고 글을 `<external-data>` 로 감싼다. 그 대화는 기억의 출처 표시에서 바깥 글을 읽은 대화가 된다([기억](../../memory/memory/flow.md) 의 "출처 표시").

통과하면 질문 줄의 세 칸에 적는다([`ChatMessage`](../../../../backend/core/src/main/java/com/bifos/assistant/chat/conversation/domain/ChatMessage.java)).
답을 만드는 중에는 화면이 답장을 보내지 않는다(스펙 DECISION18).
예외는 지난 선택 카드의 답이다. 대기 글이 가리킨 메시지 번호를 받아 대기 말풍선으로 쌓이고, 인용 상자는 앞 두 줄 대신 카드의 첫 질문 글을 보인다([지난 선택 카드](../open-ask-cards/README.md)).

## 실행 입력

`ReplyInput` 이 사진 참조 구역 뒤, 질문 글 앞에 「[사용자가 집은 메시지]」 구역을 넣는다.

- 쓴 사람(사용자, 비서)과 전문을 `<quoted-message>` 로 감싼다. 답 글은 이력처럼 그림 경로를 가리고 20,000자에서 자른다
- 집은 사진과 그림은 `attachment:<첨부 번호>`, `generated:<제목>` 가리킴과 함께 적는다. 그림 도구는 이 가리킴으로 원본을 받는다
- 집은 사진과 그림의 줄인 사본은 이번 메시지 사진과 한 예산으로 입력 이미지에 넣고 이름표는 「집은 그림 N」 이다. 그림의 자리를 먼저 남기고 이번 메시지 사진, 집은 사진 차례로 담는다. 넣지 못한 것은 입력 이미지라고 적지 않고, 사진이면 `attachment_inspect` 로 열라고 적는다
- 여럿이면 어느 것인지 되묻게 한다
- 다시 만들기는 질문 줄의 칸으로 같은 구역을 만든다. 그사이 쓸 수 없게 된 사진과 그림은 빼고 쓸 수 없다고 적는다

## 이력의 상자

이력의 사용자 메시지에 `reply: {messageId, role, excerpt, available, images}` 가 붙는다. `excerpt` 는 그림 경로를 가린 원래 글의 빈 줄이 아닌 앞 두 줄이다. [비서의 제안으로 시작한 글](../../agent/task-catalog/flow.md)은 머리 `비서의 제안` 과 근거 줄을 떼고 목표 글부터 두 줄이다. 입력창 위의 인용 상자도 같은 글이다. 비서에게 넘기는 글은 머리와 근거까지 든 원문이다. `images` 는 집은 한 장, 또는 메시지 전체를 집었으면 그 메시지의 사진과 그림이고 지워진 것은 `deleted` 다.
