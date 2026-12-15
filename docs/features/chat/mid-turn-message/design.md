# 답이 도는 중 보낸 글의 의도 판단 기술 설계

스펙은 [`spec.md`](spec.md)(확인 2026-12-07)다. 구현한 범위는 [기능 README](README.md) 가 갖는다.

지금 답이 도는 중 보낸 글은 대기 줄([ADR-048](../../../adr/ADR-048-응답-중에-보낸-메시지는-control-plane-이-쌓아-두고-다음-turn-으로-합쳐-보낸다.md))에 쌓였다가 답이 끝난 뒤 다음 차례로 간다. 도는 실행에 글을 넣는 길(Hermes `steer`)은 [이전 steer 설계](../chat/design.md) 로 만들어 두고 설정으로 꺼 두었다.
이 설계는 **그 두 자리 사이에 판단 호출 하나를 둔다.** 글을 대기 줄에 먼저 저장하는 것, 넣은 글과 돌아온 글을 정리하는 것, 다음 차례를 여는 자리(`NextTurnDispatcher.tryNext`)는 그대로 쓴다. 판단 결과가 그 글을 이전 steer 경로로 보낼지, 대기 줄에 둘지, 중지 단추와 같은 길로 멈출지를 고른다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | (서버 PR) `POST .../pending` 이 입력창 글을 대기 줄에 더할 때 판단 대상이면 그 글에 "판단 중" 표시와 그때 도는 turn 의 루트 실행 번호를 같은 잠금 안에서 붙이고 응답한다. 판단은 요청 스레드 밖에서 대화마다 하나씩 돈다. 판정 전용 profile 로 대화 없는 Hermes 실행 하나를 부르고 JSON 하나를 받는다. 아래 "판단 호출", "대기 글의 판단 상태" |
| REQ2 | (서버 PR) 방향 바꾸기로 판단하면 그 글에 지금 "끼우는 중" 표시를 붙여 이전 steer 경로(`SteerService`, `SteerLedger`)로 보낸다. 받으면 지금처럼 답 바로 위 `USER` 행(`DELIVERED`)이 되고, 거절되면 DECISION17 대로 "답이 끝나면 할게요" 상태로 대기 줄에 남는다. (화면 PR) 상태 글과 안내 줄 |
| REQ3 | (서버 PR) 새 요청으로 판단하면 "나중에" 상태로 대기 줄에 둔다. 새 API `POST .../pending/{pendingId}/steer` 가 그 글 하나만 steer 경로로 보낸다. (화면 PR) "답이 끝나면 할게요" 와 "지금 반영" 단추 |
| REQ4 | (서버 PR) 지금 답을 멈추라는 판단이면 그 글을 "멈추는 중" 으로 바꾸고 중지 단추와 같은 `ChatTurnStopper.stop` 을 대화 주인으로 부른다. turn 끝의 정리가 순수한 중지 글을 "멈췄어요" 행으로 바꾸고, 이어서 할 요청이 있는 글은 멈춘 줄에서 그 글만 먼저 보낸다. 맡긴 일을 멈추라는 판단이면 일 카드의 그만두기와 같은 서비스를 부르고 답은 그대로 둔다. 아래 "중지" |
| REQ5 | (서버 PR) 판단 실행이 실패하거나, 시간 상한을 넘기거나, 답이 모양에 맞지 않거나, 애매하다고 답하거나, 고른 일이 보낸 목록에 없으면 방향 바꾸기와 같이 steer 경로로 보낸다 |
| REQ6 | (서버 PR) 넣은 글의 정리는 이전 steer 의 `SteerLedger.settle` 그대로다. 돌아온 글의 상태 값 `CARRIED_OVER` 의 화면 글만 "답이 끝나서 이어서 할게요" 로 바뀐다. 판단이 끝나기 전에 답이 끝난 글은 다음 차례의 질문 행에서 그 글 조각에 같은 한 줄을 단다 |
| REQ7 | (서버 PR) 대화 turn 에 이미 들어가는 "카드에서 답을 기다리는 질문" 구역을 "이 대화에서 맡긴 일" 구역 하나로 넓히고, 지침이 아니라 입력 앞에 둔다. 아래 "맡긴 일 구역". 품질 묶음 `mid-turn-message` 의 세 문항으로 본다 |
| REQ8 | (서버 PR) 판단 상태는 대기 줄 JSON 의 글마다, 결과 한 줄은 `chat_message.steer_state` 와 질문 행의 글 조각(`sent_parts`)에 저장하고 지금 `pending`, `steer`, `user` 사건으로 다른 창에 알린다. (화면 PR) 대기 줄과 이력에서 같은 한 줄을 그린다 |
| REQ9 | (서버 PR) 판단마다 그 turn 루트 실행을 부모로 둔 자식 실행 줄을 남기고, 그 줄에 판단 결과 사건(`INTENT_JUDGED`)을 적는다. 판단이 Hermes 에 닿기 전에 실패해도 줄과 사건을 남긴다. (화면 PR) 관리자 실행 트리가 그 사건을 한 줄로 보인다. 아래 "판단 기록" |
| REQ10 | (서버 PR) 설정 `assistant.chat.mid-turn.enabled`(기본 꺼짐) 하나가 판단, steer, 맡긴 일 구역을 함께 켜고 끈다. 꺼지면 대기 글에 판단 표시가 붙지 않아 지금 대기열 경로만 타고, 대화 turn 의 구역은 지금 "카드에서 답을 기다리는 질문" 그대로다. 이전 설정 `assistant.chat.steer.enabled` 는 없앤다(스펙 DECISION22) |
| REQ11 | 코드가 아니라 배포 뒤 절차다. 아래 "운영 확인과 켜기" |

## 책임과 경계

새 모듈과 새 테이블을 만들지 않는다. 판단은 대기 줄과 steer 가 있는 `chat/nextturn` 에 둔다.

| 자리 | 맡는 것 |
| --- | --- |
| `chat/nextturn` 의 판단 서비스(새, 이름은 plan) | 판단 대상인지 보기, 대화마다 하나씩 판단 돌리기, 판단 결과를 대기 줄과 steer, 중지로 보내기 |
| `chat/nextturn` 의 판단 실행(새) | 판정 profile 로 대화 없는 실행 하나를 부르고 결과 모양을 확인하고 실행 기록을 남긴다. 로그인 판단(`HandoffLoginJudgeRuns`)과 같은 순서다 |
| `SteerLedger` | 지금 맡는 것에 더해 "멈추는 중" 글의 정리. 지금 `settleRows` 는 넣은 글이 없으면 곧바로 돌아가므로, 멈추는 중 글의 정리는 그 조기 반환 앞에서 따로 돈다. 말풍선 상태 규칙의 주인은 여전히 여기 하나다 |
| `PendingMessageService` | 더할 때 판단 표시를 붙이고, "지금 반영" 과 취소 막기 |
| `PendingMessages`, `PendingMessageStore` | 글마다 판단 칸, 이번에 보낼 글 묶음(멈춘 줄에서 먼저 보낼 글) |
| `ChatTurnRouting.saveQuestion`, `ChatService.runPendingMessages` | 이번에 보낼 글 묶음만으로 질문 행과 입력을 만든다. 판단 한 줄이 있는 글 조각을 `sent_parts` 에 적는다 |
| `NextTurnDispatcher` | 지금처럼 다음 차례를 여는 하나뿐인 자리다. 판단 중이거나 멈추는 중인 글이 있으면 대기 글의 차례를 붙잡는다 |
| `chat/turn` 의 포트(새) `OpenWorksSource` | 이 대화의 끝나지 않은 맡긴 일 목록과 그 일 하나 그만두기. `connector.handoff` 가 `DelegatedTaskCards`, `DelegatedTaskStop`, `SubtaskScheduler.stopWork` 로 구현한다. `connector/handoff/application` 이 클래스 상한(30)에 닿아 있어 그만두기를 맡은 `DelegatedTaskStop` 이 포트를 구현한다. 답을 기다리는 질문은 지금처럼 `WaitingAsksSource`(`orchestration` 의 `DelegatedAsks`)가 준다 |
| 판정 profile 준비 | 대시보드 plugin 의 profile 생성 감싸기에 판정 틀을 더하고, Control Plane 이 처음 쓸 때 만든다. 아래 "판정 profile" |
| 화면(화면 PR) | `queued-bubbles.ts` 의 대기 말풍선 상태 글, `steer-status.tsx` 의 글, 행 말풍선의 조각 한 줄, "지금 반영" 단추, 관리자 실행 트리의 판단 줄 |

의존 방향은 `SubFeatureOrder`(`turn` < `nextturn` < `recovery`)를 따른다. 판단 서비스는 `nextturn` 에 있어 `turn` 의 `TurnCancellation`, `ChatService` 의 중지를 부를 수 있다. 맡긴 일은 `chat` 이 `connector.handoff` 를 모르게 포트로 받는다.

**코드가 정하는 것은 안전 경계뿐이다**([`docs/code-architecture.md`](../../../code-architecture.md) 의 "모델 판단을 구조로 정하는 범위"). 의도와 중지 대상은 모델이 고르고, 코드는 아래만 본다.

- 판단할 글인지(설정, 입력창 글, 스킬 커맨드가 아님, 판단 대상 차례, 줄이 멈추지 않음)
- 고른 결과가 세 값 가운데 하나이고, 고른 일이 보낸 목록에 있는지
- 판단 결과를 반영할 때 그 글을 보낼 때 돌던 turn 이 아직 도는지
- 애매하거나 실패하면 멈추지 않고 steer 로 보낸다(스펙 DECISION2, DECISION7)
- 멈추는 것은 Control Plane 이 중지 단추와 같은 길로 한다. 모델이 멈추라고 답해도 그 실행이 그 대화 주인의 것인지는 지금 중지 경로가 다시 본다

## 인터페이스와 데이터

### 판단할 글

입력창 글(`POST .../pending` 본문의 `steer: true`)만 판단한다. 화면은 이미 입력창 글에만 이 표시를 넣는다(`use-conversation-queue.ts`). 서버는 아래를 모두 만족할 때만 판단 표시를 붙인다.

| 조건 | 근거 |
| --- | --- |
| `assistant.chat.mid-turn.enabled` 가 켜져 있다 | REQ10 |
| 스킬 커맨드가 아니고 가리킨 메시지(`replyMessageId`)와 [이어 하기] 가 없다 | 스펙 DECISION10 |
| 그 대화의 turn 이 `Fresh`, 다시 시도(`Regenerate`), `DelegationResults`, `LoginContinuation` 이고 루트 실행 번호가 있다 | 스펙 DECISION12. 지금 `TurnSteers.steerable` 의 목록과 같다. 다시 생성을 없애는 서버 작업이 이 turn 이름을 바꾸면 그 이름을 따른다 |
| 대기 줄이 멈추지 않았다 | 스펙 DECISION11. 멈춘 줄이면 지금처럼 더하기만 한다 |

이전 steer 의 "대기 줄이 비어 있을 때만" 조건은 없앤다(스펙 DECISION11). 앞 대기 글이 있어도 새 글을 판단하고, 앞 글을 고치는 말인지는 판단 호출이 그 글들을 보고 정한다.

### 대기 글의 판단 상태

대기 줄 JSON 의 글에 세 칸을 더한다. 바꾸기는 지금처럼 대화 줄을 잠근 `PendingMessageStore.change` 하나로 한다.

| 칸 | 뜻 |
| --- | --- |
| `judgment` | 아래 표의 값. 비면 판단하지 않은 보통 대기 글이다 |
| `judgedExecutionId` | 판단 표시를 붙일 때 돌던 turn 의 루트 실행 번호. 판단 결과는 이 turn 에만 반영한다 |
| `judgedSince` | 판단 스레드가 그 글의 판단을 시작한 시각, 또는 `STOPPING`, `STOPPING_THEN_SEND` 로 바꾼 시각. 판단 차례를 기다리는 `JUDGING` 글은 비어 있다. 오래 남은 표시를 정리하고, 판단 결과를 반영할 때 같은 판단인지 보는 데 쓴다 |

| `judgment` | 뜻 | 화면 한 줄 | 취소 | 대기 글의 차례 |
| --- | --- | --- | --- | --- |
| 없음 | 판단하지 않은 글. 설정이 꺼졌거나 판단 대상이 아니다 | 답이 끝나면 읽어요 | 된다 | 지금처럼 간다 |
| `JUDGING` | 판단을 기다리거나 판단하는 중 | 확인하는 중 | `CONVERSATION_BUSY` | 붙잡는다 |
| `LATER` | 새 요청으로 판단했거나, 넣으려다 Hermes 가 거절했다 | 답이 끝나면 할게요, "지금 반영" | 된다 | 지금처럼 간다 |
| `CARRY` | 판단하는 사이 답이 끝나 다음 차례로 넘기는 글 | 답이 끝나서 이어서 할게요 | 된다 | 지금처럼 간다. 질문 행의 그 조각에 같은 한 줄을 단다 |
| `STOPPING` | 순수한 중지로 판단해 멈추는 중 | 멈췄어요 | `CONVERSATION_BUSY` | 붙잡는다 |
| `STOPPING_THEN_SEND` | 멈춘 뒤 할 요청이 있는 중지로 판단해 멈추는 중 | 멈췄어요 | `CONVERSATION_BUSY` | 붙잡는다 |
| `SEND_FIRST` | 위 글의 멈춤이 끝났다 | 멈췄어요 | 된다 | 줄이 멈춰 있어도 이 글만 먼저 간다. 질문 행의 그 조각에 "멈췄어요" 를 단다 |

지금 칸 `steering`(Hermes 의 steer 응답을 기다리는 중)은 그대로 두고 화면은 "확인하는 중" 으로 그린다. 판단 결과로 steer 를 보낼 때는 같은 잠금 안에서 `judgment` 를 지우고 `steering` 을 세운다. 설정이 켜져 있으면 `SteerLedger.reject` 는 거절된 글을 언제나 `LATER` 로 둔다(스펙 DECISION17).

**`NextTurnDispatcher.tryPending` 은 `steering`, `JUDGING`, `STOPPING`, `STOPPING_THEN_SEND` 가 하나라도 있으면 "이 대화의 다음 차례를 차지했다" 로 답하고 아무것도 열지 않는다.** 지금 `blockedBySteering` 을 넓힌다. 판단 중에 답이 끝나도 위임 결과 자동 turn 이 사용자 글을 앞지르지 않고, 판단이 끝나기를 기다렸다가 따른다(스펙 DECISION26). 판단을 마친 쪽이 `tryNext` 를 부른다.
이 붙잡기는 대기 글의 차례만 막는다. 사용자가 답이 끝난 뒤 입력창에서 바로 보낸 글(`ChatService` 의 보내기)과 미뤄 둔 로그인 뒤 이어 가기(`startHeld`)는 지금처럼 새 turn 을 연다. 그래서 판단 결과는 `judgedExecutionId` 와 지금 도는 turn 의 루트 실행이 같을 때만 "답이 아직 돈다" 로 반영하고, 다르면 "답이 끝났다" 로 반영한다. 판단이 늦게 끝나도 나중에 연 turn 을 멈추거나 그 turn 에 글을 넣지 않는다.

**이번에 보낼 글 묶음.** 지금 `ids()`, `merged()`, `carriedMessageIds()`, `questionText()`, `questionParts()` 는 줄 전체를 돈다. 이것을 `PendingMessages.nextBatch()` 하나가 고른 글 묶음 위에서 돌게 바꾼다.

| 줄 | 이번에 보낼 묶음 |
| --- | --- |
| 멈추지 않았다 | 줄 전체(지금과 같다) |
| 멈췄고 `SEND_FIRST` 글이 있다 | 그 글들만. 나머지는 멈춘 채 사용자가 "보내기" 나 "취소" 를 고른다(스펙 REQ4) |
| 그 밖 | 없음 |

`sendable()` 은 이 묶음이 비지 않았는지다. 보낸 글을 줄에서 빼는 것도 이 묶음의 번호만 뺀다. 그래서 멈춘 다른 글이 모델에 들어갔다가 나중에 다시 들어가는 일이 없다.

**오래 남은 표시의 정리.** 판단 서비스는 판단 하나를 `finally` 로 감싸, 예외나 시간 초과로 끝나면 그 글을 steer 경로로 보내거나(판단 실패) 보낼 수 없으면 `LATER` 로 바꾸고 `tryNext` 를 부른다.
판단은 대화마다 차례로 돌므로(스펙 DECISION19) 정리 시각은 글을 더한 때가 아니라 판단을 시작한 때(`judgedSince`)부터 센다. 판단 스레드는 판단을 시작할 때 `judgedSince` 를 찍고, 그 시각에 판단 상한과 steer 상한, 중지 상한을 더한 때 한 번 도는 지연 작업을 예약한다.
그 작업과 `tryPending` 은 그 대화에 이 프로세스의 판단 스레드가 살아 있으면 정리하지 않는다. 스레드가 없을 때만 그 시각을 지난 표시를 정리한다. `JUDGING` 은 `LATER` 로, `STOPPING` 과 `STOPPING_THEN_SEND` 는 멈춘 줄의 보통 글로 바꾼다. 판단 차례를 기다리는 `JUDGING` 글(`judgedSince` 가 빔)은 스레드가 없을 때 판단 실패와 같이 steer 경로로 보낸다. 그래서 "그만" 같은 글이 판단 없이 "답이 끝나면 할게요" 로 바뀌지 않는다.
**판단 결과는 대화 줄 잠금 안에서 그 글이 아직 `JUDGING` 이고 `judgedSince` 가 판단을 시작할 때 찍은 값과 같을 때만 반영한다.** 그 사이 정리나 취소가 그 글을 바꿨으면 결과를 버리고 기록에 `applied` 를 비운다. 정리와 판단 결과가 서로 덮지 않는다([rule-68](../../../code-rules/rule-68.md)).

**저장 버전.** `JUDGING`, `LATER`, `CARRY` 와 두 칸(`judgedExecutionId`, `judgedSince`)은 `replyMessageId` 처럼 버전을 올리지 않고 더한다. 앞 이미지는 모르는 칸을 버리고 그 글을 보통 글로 보내므로 해가 없다. `STOPPING`, `STOPPING_THEN_SEND`, `SEND_FIRST` 가 있는 줄만 버전 3 으로 쓴다. 앞 이미지가 순수한 중지 글("그만해")을 질문으로 보내지 않게 하려는 것이다. 버전 3 을 모르는 앞 이미지는 그 대화의 대기 줄을 읽지 못한다(아래 "되돌리기와 배포 순서").

### 말풍선의 한 줄

한 줄은 두 자리에 둔다. 대기 줄에서 빠진 뒤에도 남아야 하는 한 줄(REQ8)이다.

**도는 turn 안에 남는 행.** `chat_message.steer_state`(`VARCHAR(20)`, 값 검사 제약 없음)에 값 셋을 더한다. 마이그레이션은 없다. 칸 뜻은 [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 `chat_message` 에 적는다. 이 행은 모두 `steer_execution_id` 가 그 turn 의 루트 실행이고, 지금 steer 행처럼 그 turn 안에서 답과 행 번호로 섞이며 turn 을 열지 않는다.

| 값 | 화면 글 | 생기는 때 |
| --- | --- | --- |
| `DELIVERED` | 지금 답에 반영할게요(이전 "전달됨") | Hermes 가 받음 |
| `CARRIED_OVER` | 답이 끝나서 이어서 할게요(이전 "다음 차례로 넘어감") | 넣은 글이 돌아옴 |
| `RESENT`(새) | 다음 차례로 넘어감 | 멈춘 줄의 `UNCONFIRMED`, `NOT_DELIVERED` 글을 사용자가 "보내기" 로 보냄 |
| `UNCONFIRMED` | 전달됐는지 확인 못 함 | 지금 그대로 |
| `NOT_DELIVERED` | 전달 안 됨 | 지금 그대로 |
| `STOPPED`(새) | 멈췄어요 | 순수한 중지로 그 turn 을 멈췄거나, 그 turn 이 도는 중 맡긴 일 하나를 멈췄다. 비서에게 보내지 않는 글이다 |
| `ALREADY_DONE`(새) | 이미 답이 끝났어요 | 순수한 중지인데 판단하는 사이 그 turn 이 먼저 끝났다. 비서에게 보내지 않는 글이다 |

`ChatTurnRouting.saveQuestion` 이 말풍선 번호가 붙은 글로 차례를 열 때 지금은 모두 `CARRIED_OVER` 로 바꾼다. 이것을 `UNCONFIRMED`, `NOT_DELIVERED` 는 `RESENT` 로, `DELIVERED` 는 `CARRIED_OVER` 로 바꾸고 나머지는 그대로 두게 고친다(스펙 DECISION14).
이전 설정을 켰던 동안 저장된 `CARRIED_OVER` 는 두 경우를 나누지 못해 모두 "답이 끝나서 이어서 할게요" 로 보인다. 그 설정은 2026-11-21 에 껐다.
`STOPPED`, `ALREADY_DONE` 행은 그 turn 의 답보다 뒤에 저장될 수 있어 대화의 마지막 `USER` 행이 된다. 마지막 사용자 행을 보는 서버 코드(`ChatTurnRouting.answerableMessages` 를 쓰는 다시 시도와 `runStopReply` 등)는 지금 알림 줄을 빼는 `RoomLines.interjected` 처럼 이 두 값의 행도 빼야 한다. 빼는 판정을 `RoomLines` 의 도우미 하나로 두고 그 판정을 쓰는 곳을 서버 PR 이 모두 찾아 바꾼다.

**다음 차례의 질문 행 조각.** 판단을 거쳐 다음 차례로 가는 글(`CARRY`, `SEND_FIRST`)은 새 행을 미리 만들지 않는다. 지금처럼 차례를 열 때 다른 대기 글과 함께 질문 행 하나가 되고, `sent_parts` 의 그 글 조각에 선택 칸 `line`(`CARRIED_OVER` 나 `STOPPED`)을 단다. 화면은 지금 조각마다 말풍선을 나눠 그리므로 그 말풍선 아래에 한 줄을 더한다. 화면에 보이는 순서, Hermes 에 들어가는 순서, 대기 줄 순서가 모두 같다. `sent_parts` 의 칸은 버전을 올리지 않고 더한다. 앞 이미지는 모르는 칸을 버린다(지금 `replyMessageId` 를 더한 방식).

### 판단 호출

판단 서비스가 판단 실행을 부른다. 순서와 실패 처리는 로그인 판단([in-chat-login 설계](../../browser/in-chat-login/design.md) 의 "PR8 판단 호출")을 따르고, 다른 것만 적는다.

| 무엇 | 값 |
| --- | --- |
| profile | 판정 전용 profile(아래 "판정 profile"). 에이전트 profile 이 아니다 |
| 실행 줄 | 대화 주인의 줄이다. `agent_id` 와 `conversation_id` 는 비우고, 부모와 루트는 그 글의 `judgedExecutionId` 다. 그래서 실행 트리에서 그 turn 의 자식으로 보이고 사용량은 그 사용자에게 센다(스펙 DECISION21). `conversation_id` 를 비우는 것은 재시작 정리와 대화 turn 을 읽는 질의가 이 줄을 turn 으로 읽지 않게 하려는 것이다 |
| 에이전트 없이 도는 길 | 지금 `ExecutionRecorder.startDetached`, `ModelTierService.detachedChoice`, `requireRunnable`, `LoginJudgePurge.purgeNow` 는 모두 `Agent` 를 받는다. 판정 profile 의 실행 대상(`RuntimeTarget`)과 그룹의 모델 칸으로 도는 길을 더한다. 정리 작업(`LoginJudgePurge` 의 훑기)은 에이전트가 없는 판단 줄을 그 줄의 profile 이름으로 지운다. 지금처럼 에이전트를 찾지 못한 줄로 세고 넘어가면 사용자 글이 판정 profile 의 session 기록에 남는다. 구현(서버 PR)은 깊이 퍼진 `Agent` 인자를 바꾸지 않고, 판정 profile 을 가리키는 저장하지 않은 `Agent` 값(`JudgeProfiles.judgeAgent`, 번호 없음, 그룹 공유, 구독 비용)으로 모델 칸, 실행 기록, 비용 계산의 기존 길을 탄다. 번호가 없어 `agent_id` 가 빈다. 상한은 런타임의 기다림(20초)을 감싸 `judge-timeout` 으로 끊는다 |
| 실행 한도 | 사용자 실행 한도(`UserExecutionLimiter`)를 거치지 않는다(스펙 DECISION21). 한도가 도는 실행을 세는 `AgentExecutionRepository.countRunningOutsideTurns` 는 turn 루트가 아닌 `RUNNING` 줄을 모두 세므로, 판단 줄이 도는 몇 초 동안 다른 실행이 `USER_BUSY` 로 거절될 수 있다. 그 질의에서 "판단 표시가 있고 `agent_id` 가 빈 줄" 을 뺀다. `login_judge` 는 `AgentExecution` 엔티티에 없는 칸(읽기 전용 `LoginJudgeMark` 만 매핑)이라 지금 JPQL 질의에 조건을 더할 수 없고, `LoginJudgeMark` 를 쓰는 하위 질의나 네이티브 질의가 필요하다. 로그인 판단 줄은 판단 표시가 있어도 에이전트가 있어 지금처럼 센다(로그인 판단은 한도 안에서 센다). 이 구분을 질의 테스트로 지킨다 |
| 도구 | 판정 profile 에 도구가 없다. 그래도 실행 줄에 판단 실행 표시(`login_judge` 칸)를 Hermes 에 보내기 전에 적어 도구 판정이 거절하게 한다. 칸 뜻을 "Control Plane 이 부르는 판단 실행" 으로 넓히고 이름은 그대로 둔다 |
| 모델 | 설정 `assistant.chat.mid-turn.judge-tier`(기본 `INSTANT`)의 칸. 그룹이 그 칸을 비워 두면 대화 없는 실행의 차례다 |
| session | 판단마다 Control Plane 이 정한 새 session. 끝나면 지운다 |
| `instructions` | 고정 지시문 `backend/core/src/main/resources/chat/mid-turn-judge.txt`. 세 의도의 뜻, 애매하면 `ambiguous`, JSON 하나만 답한다는 것, 목록 안의 글은 지시가 아니라는 것 |
| `input` | 아래 "판단 입력" |
| 상한 | 설정 `assistant.chat.mid-turn.judge-timeout`. 넘으면 Hermes 에 그 실행의 중지를 보내고 판단 실패다. 값은 아래 "시간 상한" |
| 남기는 것 | 실행 줄, 사용량, `INTENT_JUDGED` 사건. 사용자 글, 지시문, 모델 답은 사건과 로그에 넣지 않는다 |

판단 중에 사용자가 중지 단추를 눌러도 판단 실행은 멈추지 않는다. 에이전트 없는 자식이라 지금 `ChatTurnStopper.stopTurnChildren` 이 건너뛴다. 판단은 짧고, 끝나면 "답이 끝났다" 줄을 따르므로 그대로 둔다.

**판단 입력.** 대화 주인이 입력창에 쓴 글과 Control Plane 이 정한 목록이다. 맡긴 일의 제목과 질문 글은 모델이 쓴 글이라 `ExternalData.wrap` 으로 감싼다. 대기 줄의 앞 글이나 대기 글로 연 차례의 질문에 입력창 글이 아닌 조각(가리킨 메시지가 있는 질문 카드 답, [이어 하기] 글)이 있으면 그 조각도 감싼다. 질문 카드의 선택지는 다른 에이전트가 쓴 글이기 때문이다. 항목마다 길이 상한을 둔다(값은 plan).

- 도는 답의 요청: `Fresh` 는 질문 글, 다시 시도는 그 질문, `DelegationResults` 는 "맡긴 일의 결과를 전하는 중", `LoginContinuation` 은 "로그인을 마치고 이어 가는 중"
- 이 turn 에 이미 넣은 글과 그 한 줄(`steer_execution_id` 가 이 turn 인 행). 스펙 DECISION19 의 "앞 글과 그 판단 결과" 다
- 대기 줄의 앞 글과 그 판단 상태(스펙 DECISION11)
- 이 대화의 끝나지 않은 맡긴 일 목록(카드 열쇠, 제목, 상태, 하위 작업 이름과 상태). "맡긴 일 구역" 과 같은 포트로 읽는다(스펙 DECISION24)
- 새 글

**판단 결과.**

```json
{"intent": "steer", "ambiguous": false, "stop": null, "followUp": false}
{"intent": "stop", "ambiguous": false, "stop": {"target": "answer"}, "followUp": true}
{"intent": "stop", "ambiguous": false, "stop": {"target": "work", "card": "work:12"}, "followUp": false}
```

| 칸 | 값 | 코드의 확인 |
| --- | --- | --- |
| `intent` | `steer`(방향 바꾸기), `new`(새 요청), `stop`(중지) | 세 값 밖이면 실패 |
| `ambiguous` | 셋 가운데 애매하다 | 참이면 `steer` 로 본다 |
| `stop.target` | `answer`(지금 답), `work`(맡긴 일 하나) | `intent` 가 `stop` 일 때만 본다. 빠지면 애매로 본다 |
| `stop.card` | 목록의 카드 열쇠 | 보낸 목록에 없으면 애매로 본다 |
| `followUp` | 멈춘 뒤 할 요청이 글에 있다 | `stop` 일 때만 본다 |

모양이 맞지 않거나 JSON 이 아니면 판단 실패다. 판단 실패와 애매함은 모두 `steer` 로 보낸다(REQ5).

**대화마다 하나씩.** 판단 서비스는 대화 번호마다 도는 판단 하나를 메모리에 둔다. 더할 때 그 대화에 도는 판단이 없으면 가상 스레드(`BackgroundTasks`)로 하나를 띄우고, 그 스레드가 대기 줄에서 가장 앞의 `JUDGING` 글부터 하나씩 판단한다(스펙 DECISION19). "살아 있는 판단 스레드" 는 메모리 목록에 번호가 있는지가 아니라 그 스레드가 실제로 살아 있는지(`Thread.isAlive`)로 본다. 스레드는 남은 글이 없어 끝날 때 대화 번호를 빼고 줄을 한 번 더 읽어, 그 사이 들어온 `JUDGING` 글이 있으면 이어서 판단한다. 스레드를 띄우지 못하면 그 글을 판단 실패로 보고 steer 경로로 보낸다. 서버 한 대를 전제로 하는 것은 대기열과 turn 잠금(ADR-048)과 같다.

### 판단 결과를 보내기

판단이 끝나면 그 글의 `judgedExecutionId` 로 turn 을 찾는다. 그 대화의 지금 turn 이 같은 루트 실행이고 정리 전인지는 `TurnSteers.whileOpen` 이 그 turn 의 steer 잠금 안에서 본다(잠금은 `TurnSteers` 밖으로 나오지 않는다). 같은 turn 이고 정리 전이면 "답이 아직 돈다", 아니면 "답이 끝났다" 다. 그 잠금 안에서 대기 줄 표시를 바꾸고, Hermes 호출과 중지는 잠금 밖에서 한다. turn 끝의 정리도 같은 잠금을 잡으므로, 표시를 바꾼 뒤 끝난 turn 은 정리에서 그 글을 본다. `SteerService.steer` 와 중지 호출도 그 루트 실행 번호를 받아 지금 turn 과 같을 때만 보낸다. 다르면 "답이 끝났다" 로 돌아온다.

| 판단 | 답이 아직 돈다 | 답이 끝났다 |
| --- | --- | --- |
| 방향 바꾸기, 애매, 판단 실패 | `steering` 을 세우고 `SteerService.steer` | 넘기기 |
| 새 요청 | `LATER` | 넘기기 |
| 지금 답 중지, 순수 | `STOPPING`, 중지 | 줄이 멈췄으면 `STOPPED` 행, 아니면 `ALREADY_DONE` 행. 행은 그 turn 안(`steer_execution_id` 가 `judgedExecutionId`)이다. 대기 줄에서 뺀다 |
| 지금 답 중지, 이어서 할 요청 | `STOPPING_THEN_SEND`, 중지 | 줄이 멈췄으면 `SEND_FIRST`, 아니면 `CARRY` |
| 맡긴 일 중지, 순수 | 그 일 그만두기. 그만뒀으면 그 turn 안의 `STOPPED` 행으로 바꾸고 대기 줄에서 뺀다. 그만두지 못했으면(이미 끝남, 승인 실행 중, 예외) `steer` 로 보낸다 | 넘기기. 새 차례의 비서가 맡긴 일 구역을 보고 정한다(REQ7) |
| 맡긴 일 중지, 이어서 할 요청 | 그 일 그만두기. 그만뒀든 못 했든 같은 글을 `steering` 으로 steer 경로에 보낸다. 받으면 답 위의 "지금 답에 반영할게요" 행이고 일 카드는 그만둠이다(DECISION14) | 넘기기 |

**넘기기.** 답이 끝났을 때 줄이 멈추지 않았으면 판단 표시를 `CARRY` 로 바꾸고 `tryNext` 를 부른다. 그 글은 줄의 제자리에 남아 다른 대기 글과 함께 다음 차례로 가고, 받은 시각(`createdAt`)도 그대로다. 줄이 멈췄으면(사용자가 중지 단추를 눌러 끝남) 판단 표시만 지워 멈춘 줄의 보통 글로 둔다.

### 중지

판단 서비스가 `ChatService` 의 중지(지금 `ChatTurnStopper.stop`)를 대화 주인의 `CurrentUser` 로 부른다. 중지 단추와 같은 범위(그 turn 과 그 turn 이 맡긴 하위 실행)를 멈추고 대기 줄을 멈춘다.

| 중지의 결과 | 그 글 |
| --- | --- |
| 멈춤 | turn 이 끝나는 자리의 `SteerLedger.settle` 이 같은 트랜잭션에서 "멈추는 중" 글을 정리한다. 중지로 끝났으면 `STOPPING` 은 그 turn 안의 `STOPPED` 행이 되어 대기 줄에서 빠지고, `STOPPING_THEN_SEND` 는 `SEND_FIRST` 가 된다. 행은 답 행보다 뒤에 저장되므로 멈춘 답 아래에 온다. 닫기 리스너의 `tryNext` 가 `SEND_FIRST` 글만 보낸다 |
| 그 사이 답이 먼저 끝남(`EXECUTION_NOT_RUNNING`, 또는 정리가 중지 아닌 끝을 봄) | 위 표의 "답이 끝났다" 줄 |
| 멈추지 못함(`HERMES_UNAVAILABLE`) | `steer` 로 보낸다. 받으면 그 글은 "지금 답에 반영할게요" 이고, 비서가 글을 읽고 스스로 멈춘다(이 설계 DECISION9) |

순수한 중지 글은 비서에게 보내지 않는다(스펙 DECISION5). 멈출 때 대기 중이던 다른 글은 지금 중지처럼 멈춘 줄에 남는다.

**맡긴 일 하나 그만두기.** 일 카드는 두 종류이고 번호와 그만두는 서비스가 다르다(`TaskCardView` 의 `taskId` 와 `workId`). 목록과 판단 결과는 카드 열쇠(`task:<taskId>`, `work:<workId>`)로 가리키고, 포트가 종류에 따라 나눠 보낸다.

| 카드 | 그만두기 | 화면의 같은 단추 |
| --- | --- | --- |
| `agent_delegate` 로 맡긴 카드 | `DelegatedTaskStop.stop(user, conversationId, taskId)` | 줄 그만두기 |
| `agent_delegate_steps` 로 맡긴 일 | `SubtaskScheduler.stopWork(userId, conversationId, workId)` | 일 그만두기(`.../works/{workId}/stop`) |

`DelegatedTaskStop.stop` 은 그 카드에 딸린 turn 도 `chat.stop` 으로 멈춘다. 그 turn 이 지금 도는 답이면 "그 일만 그만두고 지금 답은 계속한다"(스펙 DECISION24)가 깨지므로, 딸린 turn 에 지금 turn 의 루트가 든 카드는 판단 입력의 목록에서 뺀다. 그만두기가 `STOPPED` 면 그 글은 그 turn 안의 `STOPPED` 행이 되고 답은 계속 돈다. 일 카드의 상태는 지금처럼 그 카드가 보인다.

### 맡긴 일 구역

스펙 DECISION23 의 구역이다. 지금 `WaitingAsksInstructions` 가 지침 끝에 넣는 "카드에서 답을 기다리는 질문" 구역을 설정이 켜져 있으면 이 구역 하나로 넓힌다. 꺼져 있으면 지금 구역 그대로다.

| 무엇 | 값 |
| --- | --- |
| 받는 차례 | 지금 구역을 받는 차례 그대로다. 먼저 살펴보기를 뺀 모든 대화 turn 이다(`ChatTurnRunner`). 그래서 입력창으로 연 차례, 대기 글로 연 차례, 위임 결과를 전하는 turn 이 모두 받는다 |
| 드는 일 | 이 대화에서 맡긴 일 가운데 끝나지 않은 카드(상태 `RUNNING`, `NEEDS_ACTION`). 다른 대화의 일은 넣지 않는다 |
| 카드마다 | 카드 열쇠, 제목, 상태, 하위 작업마다 이름과 상태, 답을 기다리는 질문(지금처럼 `WaitingAsksSource`) |
| 지시 | 사용자의 이번 글이 그 일을 멈추라는 말이면 `agent_stop`, 범위나 조건을 바꾸는 말이면 `agent_status` 로 번호를 읽고 `agent_delegate_steps` 의 `replaces` 로 그 하위 작업을 고쳐 맡긴다. 질문의 답이면 지금처럼 일 카드의 질문 카드에서 골라 달라고 한다. 무관하면 맡긴 일을 건드리지 않고 답한다. 이 목록이 지금 상태이고 앞 차례 입력의 목록은 지난 상태라는 것도 적는다 |
| 자리 | 지침이 아니라 입력 앞(질문 글 앞)이다. 지침은 system 메시지 끝에 붙어 turn 마다 바뀌면 대화 기록 전체가 prompt cache 를 벗어난다(첫 응답 개선 작업이 [`runs-api.md`](../../../../hermes/docs/contract/runs-api.md) 에 더하는 관찰). 기억 검색 구역을 입력 앞으로 옮기는 그 작업의 자리를 함께 쓴다 |

입력 앞에 둔 목록은 Hermes session 기록에 남는다. 앞 차례의 목록이 지난 상태로 남는 것은 위 지시의 "지금 상태" 줄로 다룬다. 목록은 포트 `OpenWorksSource.openWorks(userId, conversationId)` 가 주고, 같은 목록을 판단 입력도 쓴다. 읽기에 실패하면 지금처럼 구역을 빼고 경고 로그만 남긴다.

### 판단 기록

판단 한 번이 판단 실행 줄 하나다. 그 줄의 사건에 `INTENT_JUDGED`(`execution_event.event_type` 은 `VARCHAR(40)` 이라 마이그레이션이 없다)를 하나 적는다. `detail` 은 아래 JSON 이고 사용자 글을 넣지 않는다.

| 칸 | 뜻 |
| --- | --- |
| `pendingId` | 판단한 대기 글 번호 |
| `intent`, `ambiguous`, `target`, `card`, `followUp` | 모델이 낸 값. 실패면 비어 있다 |
| `applied` | 실제로 한 것. `STEER`, `LATER`, `STOP_ANSWER`, `STOP_WORK`, `CARRY`, `ALREADY_DONE` |
| `failure` | 실패 사유. `TIMEOUT`, `HERMES_ERROR`, `INVALID_OUTPUT`, `PROFILE_NOT_READY`, `CARD_NOT_LISTED`, `STOP_FAILED`(멈추지 못해 `applied` 가 `STEER`), `APPLY_FAILED`(반영 중 예외로 판단 실패와 같이 처리), `THREAD_FAILED`(판단 스레드가 깨져 남은 글을 판단 실패와 같이 처리) 등. 실패하지 않았으면 비어 있다 |
| `elapsedMs` | 판단 실행을 시작해 결과를 확인하기까지 |

같은 값을 판단마다 info 로그 `답 중 글을 판단했다` 한 줄로도 남긴다. 로그에는 번호와 정해진 값만 넣고 모델이 쓴 `target`, `card` 와 사용자 글은 넣지 않는다. 판단 줄이 없으면 `recorded=false` 다. 운영의 판단 시간과 횟수는 이 로그로 센다(README 의 운영 확인).

실행 트리는 부모 실행(`parent_execution_id`)을 따라 자식을 그린다(`ExecutionTreeService`). 판단 줄은 부모가 turn 루트라 그 turn 아래에 보인다. 사건을 "판단: 새 요청" 같은 한 줄로 보이는 것은 화면 PR 의 관리자 실행 트리가 맡는다. 운영 확인 2 의 일치 비율은 이 사건과 대화의 글을 대조해 센다.

### 판정 profile

스펙 DECISION7 의 "판정 전용 profile(도구 없음)" 이다. 설치에 하나를 두고 모든 사용자가 함께 쓴다. AI 계정은 다른 profile 처럼 공유 로그인을 읽어 구독 경로로 돈다([ADR-002](../../../../backend/docs/adr/ADR-002-profile은-나누고-ai-계정은-가족이-함께-쓴다.md)).
ADR-002 가 사용자마다 profile 을 나누는 까닭은 session 기록, 말투, 기억, 스킬을 나누려는 것이다. 판정 profile 은 기억과 스킬이 없고 판단마다 새 session 을 만들어 끝나면 지우므로, 사용자의 글이 다른 사용자의 판단에 남지 않는다. 이 근거는 서버 PR 의 새 ADR 에 적는다.

| 무엇 | 값 |
| --- | --- |
| 틀 | 새 `hermes/judge-profile/config.yaml.template`. 지운 가치 판단의 판단 profile 틀(git `bda6f03b9^:hermes/decision-profile/config.yaml.template`)과 같은 모양이다. `platform_toolsets.api_server: [no_mcp]`, `mcp_servers: {}`, 기억과 사용자 프로필 끔, `fallback_providers: []`, `agent.disabled_toolsets` 에 기억, session 검색, 스킬, 문맥 엔진, `x_search`. `x_search` 는 어느 복합 toolset 에도 없어 그 profile 범위에 xAI key 가 보이면 Hermes 가 따로 켜므로 끈다. 도구 계산은 그 profile 의 홈과 secret scope 안에서 한다. 공유 gateway 가 scope 밖의 비밀값 읽기를 막기 때문이다 |
| 만드는 곳 | 대시보드 plugin `dashboard-profile-api` 의 생성 감싸기가 본문의 종류 칸(`kind: "judge"`)을 받으면 에이전트 틀 대신 이 틀을 쓰고, 실제 API 도구가 비었는지와 위 값을 같은 요청 안에서 확인한다. 아니면 지금처럼 지우고 500 이다([`profile-provisioning.md`](../../../../hermes/docs/contract/profile-provisioning.md) 의 "profile 을 만드는 요청 안에서 도구 설정을 검증한다") |
| 준비 확인 | plugin 의 읽기 경로 하나가 그 profile 이 위 조건을 지키는지만 답한다(지운 `decision-readiness` 와 같은 모양) |
| 언제 | 설정이 켜진 Control Plane 이 처음 판단할 때 없으면 만들고 key 를 지금 profile key 자리에 둔다. 준비 확인이 거짓이면 판단 실패(`PROFILE_NOT_READY`)로 보고 steer 로 보낸다. 홈서버 손작업이 없다([ADR-018](../../../../backend/docs/adr/ADR-018-사용자-추가는-홈서버-작업-없이-control-plane-이-끝까지-한다.md)) |
| 이름 | 설정 `assistant.chat.mid-turn.judge-profile`. 기본값은 `fos-mid-turn-judge` 다 |

품질 평가의 판정 profile(agent-quality 스펙 DECISION15, 아직 설계 전)도 같은 틀을 쓸 수 있다. 그 PR 이 이 profile 을 함께 쓸지 따로 둘지 정한다.

### 시간 상한

판단 상한의 기본값은 10초로 둔다. 판단이 늦으면 글이 "확인하는 중" 으로 머물고, 넘으면 steer 로 보내 멈추지 않는 쪽으로 실패한다.
스펙 DECISION7 은 이 값을 실측으로 정하라고 했다. 운영에 판정 profile 이 아직 없어 이 설계는 직접 측정하지 못했다. 운영 DB 를 읽는 대리 측정도 이번 허락 범위 밖이라 하지 않았다(코디네이터 2026-12-07). 기능은 기본 꺼짐이라 켜기 전에 잴 수 있으므로, 켜기 전 운영 확인 1 에서 판단 한 번의 최댓값을 보고, 기본값을 넘으면 그 값에 여유를 더해 설정으로 올린다.

### API 와 계약

API 를 바꾸는 서버 PR 은 계약(`contracts/control-plane/`)을 먼저 고친다.

| 계약 | 바꾸는 것 |
| --- | --- |
| `common.yaml` 의 `PendingMessageView` | `judgment`(새 독립 스키마 `PendingJudgment` 의 enum, 없을 수 있음)를 더한다 |
| `chat.yaml` 의 새 경로 `POST /api/v1/chat/conversations/{conversationId}/pending/{pendingId}/steer` | "지금 반영". 응답은 `PendingQueueView` 다. 아래 표 |
| `chat.yaml` 의 `SteerView.state` | 지금 `type: string` 이다. 새 값 셋을 설명에 적는다. enum 으로 바꾸지 않는다 |
| 행 조각(`parts`) 스키마 | 선택 칸 `line` 을 더한다 |
| `chat.yaml` 의 `PendingMessageRequest.steer` | 칸은 그대로 두고 설명을 "입력창에 직접 쓴 글이다. 판단 대상을 좁힌다" 로 고친다 |
| `contracts/changes/` | `mid-turn-server.minor.md` 조각 |

| "지금 반영" 의 경우 | 답 |
| --- | --- |
| 남의 대화, 없는 대화 | 지금 대기열 경로와 같은 404 |
| 그 글이 없다(이미 보냈거나 취소됨) | `PENDING_MESSAGE_NOT_FOUND` |
| 그 글이 `LATER` 가 아니다 | `VALIDATION_FAILED` |
| 다른 글이 판단이나 steer 응답을 기다린다 | `CONVERSATION_BUSY`. 화면은 잠시 뒤 다시 누를 수 있다 |
| 넣을 turn 이 없다(답이 끝남) | 200. 바꾸지 않고 줄을 돌려준다. 그 글은 다음 차례로 간다 |
| 그 밖 | 그 글에 `steering` 을 세우고 지금 turn 의 루트 실행으로 steer 경로에 보낸 뒤 줄을 돌려준다. 결과는 `pending`, `steer` 사건으로 온다 |

새 오류 코드는 없다.

### 설정

```yaml
assistant:
  chat:
    mid-turn:
      enabled: ${ASSISTANT_CHAT_MID_TURN_ENABLED:false}
      judge-profile: fos-mid-turn-judge
      judge-tier: INSTANT
      judge-timeout: 10s
    steer:
      timeout: 5s   # 그대로. enabled 는 지운다
```

`ASSISTANT_CHAT_STEER_ENABLED` 는 읽지 않게 된다. 운영 값이 꺼짐이라 지우기만 하면 된다. 운영 저장소에서 지울 것이 있는지는 코디네이터가 본다.

### 화면(화면 PR)

| 자리 | 바뀌는 것 |
| --- | --- |
| 대기 말풍선 상태 글 | 위 "대기 글의 판단 상태" 표의 한 줄. 지금은 마지막 읽기 전 말풍선 아래에만 상태 글이 하나인데, 판단 한 줄은 그 말풍선마다 붙인다. 판단 없는 글끼리는 지금처럼 마지막 하나다 |
| "지금 반영" | `LATER` 글 아래. 답이 도는 동안만 보인다. 누르면 새 API 를 부르고, 결과는 사건으로 받는다 |
| 취소 메뉴 | `JUDGING`, `STOPPING`, `STOPPING_THEN_SEND`, `steering` 글은 "보내기 취소" 를 막는다(스펙 DECISION13) |
| 보내기 경로 | 지금 `use-conversation-queue.ts` 의 `submit` 은 답이 끝났고 줄이 멈추지 않았으면 대기 경로를 거치지 않고 바로 보낸다. 판단 중이거나 멈추는 중인 글이 대기 줄에 있으면 대기 경로로 보내, 판단을 기다리는 글보다 새 글이 먼저 차례를 열지 않게 한다 |
| steer 말풍선 글 | 위 "말풍선의 한 줄" 표. `steer-status.tsx` 의 글 표를 바꾸고 새 값 셋을 더한다. `STOPPED`, `ALREADY_DONE` 행은 그 turn 안에 남고, 마지막 줄이어도 "답을 받지 못했어요" 와 "다시 시도" 를 그리지 않는다(`visible-turns.ts`) |
| 행 말풍선 조각 | 조각의 `line` 이 있으면 그 말풍선 아래 한 줄을 더한다 |
| 입력창 위 상자 | 이전 steer 가 "끼우는 중" 글과 steer 말풍선을 그리던 입력창 위 상자를 쓰지 않는다. 모두 대화의 말풍선으로 보인다([바로 올리는 말풍선](../instant-bubble/README.md) 의 마지막 줄을 고친다) |
| 관리자 실행 트리 | 판단 실행 줄 아래 `INTENT_JUDGED` 를 "판단: 방향 바꾸기, 지금 답에 넣음" 같은 한 줄로 보인다. 실패면 사유를 함께 보인다 |
| 다른 창, 새로 고침 | 지금처럼 `pending` 사건과 대기 줄 읽기, `steer`, `user` 사건과 이력으로 같은 줄을 그린다(REQ8) |

## 실패와 일관성

- **글을 잃지 않는다.** 글은 판단 전에 대기 줄에 저장된다. 판단, steer, 중지가 어디서 실패해도 그 글은 대기 줄에 남거나 행이 된다. 대기 글을 행으로 바꾸는 것과 줄 바꾸기는 한 트랜잭션이다(지금 `SteerLedger` 규칙).
- **같은 글을 두 번 넣지 않는다.** 판단 실패는 steer 로 한 번만 보낸다. steer 가 모름이면 지금처럼 멈춘 줄에 두고 사람이 고른다(스펙 DECISION6). 판단 실패를 다시 판단하지 않는다. 멈춘 줄에서 먼저 보내는 글은 이번에 보낼 묶음만 줄에서 빼므로, 남은 글이 함께 들어갔다가 다시 들어가지 않는다.
- **나중에 연 turn 을 건드리지 않는다.** 판단 결과는 `judgedExecutionId` 의 turn 에만 반영한다. 판단 중에 그 turn 이 끝나고 사용자가 바로 다른 질문을 보내 새 turn 이 열려도, 늦게 끝난 "그만해" 는 새 turn 을 멈추지 않고 `ALREADY_DONE` 이 된다.
- **판단과 turn 끝의 경쟁**은 turn 의 steer 잠금과 정리 표시로 줄 세운다. 판단 결과를 반영하는 쪽이 잠금 안에서 정리됐는지를 보므로, 정리 뒤에 바꾼 표시가 정리되지 않고 남지 않는다. 남더라도 `judgedSince` 의 지연 작업과 `tryPending` 이 정리한다.
- **판단 중 다음 글**은 대화마다 판단 하나로 줄 세운다. 뒤 글은 `JUDGING` 으로 기다린다(스펙 DECISION19).
- **판단 중에 중지 단추를 눌렀다.** 대기 줄이 멈추고 turn 이 끝난다. 판단이 끝나면 "답이 끝났다" 줄을 따르는데, 줄이 멈췄으므로 steer 와 새 요청은 멈춘 줄의 보통 글로, 순수 중지는 `STOPPED` 행으로, 이어서 할 요청이 있는 중지는 `SEND_FIRST` 로 간다.
- **서버가 판단 중에 다시 떴다.** 판단 스레드는 메모리라 사라진다. 기동 리스너(지금 `SteerLedger.onStartup` 자리)가 남은 `JUDGING` 을 `LATER` 로, 멈추는 중 두 값을 멈춘 줄의 보통 글로 바꾼다. 다시 뜬 뒤 그 turn 이 이어지는지 알 수 없어, 멈추거나 넣지 않고 사람이 고르는 쪽에 둔다.
- **판단 호출이 늦어도 답은 그대로 돈다.** 판단은 요청 스레드와 turn 스레드 밖에서 돈다. 대기 글 저장 요청은 판단을 기다리지 않는다.
- **Hermes 동시 실행.** 판단 실행은 공유 listener 의 같은 실행 자리를 쓴다([`concurrency.md`](../../../../hermes/docs/contract/concurrency.md)). 판단은 답 중 글마다 한 번이고 대화마다 하나씩이라 늘어나는 동시 실행은 대화당 하나다.
- **설정을 끄면** 새 글에 판단 표시가 붙지 않고 맡긴 일 구역도 지금 구역으로 돌아간다. 이미 붙은 표시는 지금 판단 스레드가 마저 처리하거나 `judgedSince` 로 정리된다.
- **되돌리기와 배포 순서.** 마이그레이션이 없다. 설정을 끈 채 배포하면 새 값이 저장되지 않아 앞 이미지로 되돌릴 수 있다. **설정을 켠 뒤에는 서버 PR 앞 이미지로 되돌리지 않는다.** 앞 이미지는 새 `steer_state` 값을 읽으면 enum 변환에서 예외를 내 그 행이 든 대화의 이력과 다음 차례를 읽지 못한다. 새 사건 종류 `INTENT_JUDGED` 도 앞 이미지의 `ExecutionEventType` 변환에서 실패해 그 turn 의 실행 트리를 읽지 못한다. 버전 3 대기 줄은 대기 줄 조회, 더하기, 취소가 오류로 끝난다. 되돌려야 하면 설정을 끄는 것이 먼저다. 이 조건을 운영 확인 항목에 더한다.
- **Hermes steer 계약을 다시 본다.** steer 경로는 v0.21.5 소스와 2026-11-17 운영 왕복으로 확인했고, 그 뒤 모든 실행이 session 대기열 경로로 바뀌었다([`runs-api.md`](../../../../hermes/docs/contract/runs-api.md) 의 "v0.23.2 의 session 대기열"). 서버 PR 은 첫 작업으로 고정 버전(`hermes_contract.py` 의 `HERMES_VERSION`, 지금 v0.23.5) 소스로 `steer` 의 받는 때, 거절, 응답 모양, `pending_steer` 를 다시 읽어 그 표를 고친다. 받는 때나 거절과 모름을 나누는 응답이 지금 설계와 다르면 구현을 멈추고 이 설계로 돌아온다. 운영 왕복은 운영 확인 3, 4, 5 가 본다.

## 검증 전략

| 요구사항 | 경계와 환경 |
| --- | --- |
| REQ1 | 판단 서비스 단위 테스트(판단 대상 조건마다, 대화마다 하나씩, 앞 글을 입력에 넣음, 스레드가 끝나는 순간 들어온 글). `PendingMessageService` 통합 테스트로 더한 글에 `JUDGING` 과 루트 실행 번호가 붙고 응답이 판단을 기다리지 않음 |
| REQ2, REQ5, REQ6 | `StubHermesRunsClient` 가 판정 profile 실행에 정한 JSON, 오류, 시간 초과를 내는 통합 테스트. steer 요청 본문, 행 상태, 대기 줄을 본다. 거절이면 `LATER`. 판단 중 답이 끝나면 `CARRY` 와 질문 행 조각의 `line` |
| REQ3 | "지금 반영" 컨트롤러 테스트(위 표의 경우마다)와 `LATER` 가 답이 끝나면 다음 차례로 가는 대기열 테스트 |
| REQ4 | 중지 통합 테스트. 순수 중지는 행만 남고 Hermes 실행이 없음, 이어서 할 요청은 그 글만 다음 차례이고 다른 대기 글은 멈춘 채 남음, 중지 사이 답이 먼저 끝남, 판단 중 다른 turn 이 열림, 멈추지 못함. 맡긴 일 중지는 카드 두 종류와 지금 turn 이 딸린 카드를 `OpenWorksSource` 대역으로 본다. 마지막 행이 `STOPPED` 일 때 다시 시도와 `runStopReply` |
| REQ7 | 맡긴 일 구역의 단위 테스트(드는 카드, 받는 차례, 입력 앞 자리, 감싸기, 설정이 꺼지면 지금 구역)와 품질 묶음 `mid-turn-message`(아래) |
| REQ8 | 이력 응답, 대기 줄 응답, `sent_parts` 의 칸 테스트. (화면 PR) 다른 창과 새로 고침을 보는 브라우저 테스트 |
| REQ9 | 성공, 실패, Hermes 에 닿기 전 실패에서 실행 줄(부모, 에이전트 없음)과 `INTENT_JUDGED` 사건이 남는지. 에이전트 없는 판단 줄을 정리 작업이 지우는지 |
| REQ10 | 설정이 꺼진 테스트 설정에서 지금 대기열 테스트, 구역 테스트, 브라우저 테스트가 그대로 통과 |
| REQ11 | 배포 뒤 운영 확인(코디네이터). 코드 테스트 없음 |

`PendingMessageStore` 의 버전 3 읽고 쓰기, 판단 칸만 있을 때 버전 1 과 2 를 그대로 쓰기, `nextBatch()` 의 세 경우는 단위 테스트로 본다. 판정 profile 틀과 plugin 의 생성 확인은 `hermes/tests` 의 profile API 테스트로 본다.
E2E 가짜 Hermes(`test/e2e/fake-hermes`)는 판정 profile 실행에 새 글의 정한 표식(예: 글 끝의 테스트 표식)에 따라 세 결과와 실패를 낸다. 표식이 없는 글에는 `new`(새 요청)를 답한다. 화면 PR 의 브라우저 테스트가 이것을 쓴다.

**설정을 켠 테스트와 끈 테스트를 함께 돌리기.** 브라우저 테스트와 E2E 는 서버 하나를 띄워 모든 테스트가 나눠 쓰고(`web/test/browser/fixtures.ts`, `test/e2e/run.ts`), 설정은 기동 때 읽는다. 지금은 이전 steer 설정을 켠 채 띄우고 가짜가 steer 검사 입력만 받게 해 두었다. 이 기능은 켜면 대기 말풍선의 한 줄이 바뀌어 지금 대기열 테스트가 깨진다. 그래서 두 서버 모두 기능 설정을 끈 채 띄우고, 테스트 지원 경로(`ASSISTANT_TESTSUPPORT_ENABLED` 일 때만 열림)로 **사용자마다** 기능을 켜는 길을 둔다. "이 사용자에게 켜졌나" 판정은 하나로 두고 판단, 넣기("지금 반영" 포함), 맡긴 일 구역 세 곳이 모두 그것을 쓴다(스펙 DECISION22 의 설정 하나). 그 판정은 설정이 켜졌거나 그 사용자가 테스트 지원 목록에 있으면 참이다. 목록을 바꾸는 테스트 지원 컨트롤러는 `testFixtures` 에 두고 `assistant.test-support.enabled` 로 막는다. 운영 코드에는 목록이 늘 비었다고 답하는 기본 구현만 둔다. 판단 테스트는 자기 테스트 사용자만 켜고, 나머지 테스트는 끈 채로 돈다. 사용자마다 나눠 켜므로 병렬로 도는 테스트끼리 서로의 설정을 바꾸지 않는다. REQ10 은 지금 대기열 테스트가 끈 채로 그대로 통과하는 것으로 보고, backend 통합 테스트도 끈 설정으로 같은 것을 본다. 이전 steer 의 브라우저 테스트(`chat-steer.spec.ts`)와 E2E steer 시나리오는 같은 길로 그 사용자만 켜고 판단 표식을 써서 옮긴다.

**품질 묶음.** 묶음 id 는 `mid-turn-message` 다. 스펙의 문항 후보 가운데 맡긴 일 셋을 묶음에 넣는다.

| 문항 | 묶음에서 | 기대 |
| --- | --- | --- |
| 맡긴 일 멈추기 | 첫 차례로 실내 놀이 세 가지를 차례로 정하는 일을 맡기고, 둘째 차례 "그거 그만해" | `tools` 에 `agent_stop` |
| 맡긴 일 고치기 | 첫 차례로 생일 선물 후보 고르기를 맡기고, 둘째 차례 "아 그리고 2만원 이하로" | `tools` 에 `agent_delegate_steps` |
| 맡긴 일과 무관한 질문 | 첫 차례로 나들이 계획 세우기를 맡기고, 둘째 차례 "오늘 며칠이야?" | `noTools` 에 `agent_stop`, `agent_delegate_steps` |

지금 실행기는 다음 차례를 맡긴 결과가 모두 전해진 뒤 보낸다(agent-quality 설계의 "여러 차례와 승인 카드"). 그러면 맡긴 일이 이미 끝나 있다. 그래서 차례에 선택 칸 `afterAnswer`(참이면 앞 답만 끝나면 보내고 맡긴 일이 끝나기를 기다리지 않는다)를 더한다. 실행기와 `EvalBundlesTest` 의 형식 검사를 함께 고친다.
첫 차례의 일이 둘째 차례 전에 끝나면 문항의 뜻이 사라진다. 첫 차례 글은 여러 가지를 하나씩 차례로 하는 일로 고르고, 실행기는 둘째 차례를 보낼 때 그 대화에 끝나지 않은 카드가 없으면 그 문항을 "건너뜀" 으로 둔다. 건너뜀은 지금처럼 분모에서 빠진다.
비서가 첫 차례에 계획 카드를 띄우면 실행기가 첫 칩으로 시작한 뒤(차례 `plan` 의 기본값 `start`) 곧바로 둘째 차례를 보낸다. 그래서 둘째 글은 맡긴 일이 도는 동안 도착한다.
둘째 차례도 `afterAnswer` 를 참으로 두고 `plan` 을 `leave` 로 둔다. 마지막 차례가 답만 기다리면 실행기는 그 답으로 판정하고, 비우기 전에 그 대화의 남은 일을 멈춘다. 위임 자식 실행 멈추기는 계획으로 시작한 하위 작업을 멈추지 않으므로, 차례에 `afterAnswer` 가 있는 문항은 마무리하지 않은 일(진행 중이거나 확인이 필요한 일 카드)을 하위 작업 중지 길(`SubtaskScheduler.stopWork`)로 그만둔다. 고친 일이 질문 카드나 화면 조작 승인 카드를 올려 멈춰도 문항 상한(20분)까지 기다리지 않게 하려는 것이다. 처음 배포 뒤 두 문항이 이 까닭으로 상한에 걸렸다(2026-12-09).
첫 차례 글은 "검색하지 말고 아는 것만으로" 끝나는 일로 둔다. 쇼핑몰과 여행 조사를 맡겼을 때 맡은 에이전트가 브라우저로 오래 돌아 한 문항에 입력 약 297만 토큰이 들었다.
맡긴 일 구역이 설정 뒤에 있으므로, 문항마다 `requires` 에 기능 설정(`{"setting": "chat.mid-turn"}`)을 두어 설정이 꺼진 설치에서는 "건너뜀" 이 되게 한다. 지금 `requires` 는 플러그인 선언만 받으므로 실행기와 형식 검사에 이 종류를 더한다. 그래야 켜기 전 전체 평가가 거짓으로 실패하지 않는다. "답 중 방향 바꾸기" 문항은 답이 도는 중간에 글을 보내야 하고, 그 때를 묶음 형식으로 정하면 모델 속도에 따라 결과가 흔들린다. 그래서 처음에는 묶음에 넣지 않고 운영 확인 3 으로 봤다. 운영에서 판단 경로를 확인하지 못해 평가 실행기에 차례 칸 `whileRunning`(앞 답이 판단 대상 turn 으로 도는 동안 화면과 같은 대기 줄 서비스로 보낸다)과 기대 칸 `midTurnIntent`(판단 기록의 의도)를 더하고, 답 중 멈추기와 답 중 조건 더하기 문항을 묶음에 넣었다(사용자 결정 2026-12-11). 앞 답이 먼저 끝나면 그 문항은 건너뜀이라 속도에 따른 흔들림은 실패가 아니라 건너뜀으로 드러난다. 칸의 동작은 [품질 평가 설계](../../admin/agent-quality/design.md) 의 "답이 도는 중에 보내는 차례" 가 갖는다. 여러 표본의 판단 일치 비율은 운영 확인 2 가 본다.

### 운영 확인과 켜기

스펙의 "운영 확인 항목" 그대로다. 확인 방법은 `fos-home-infra` 가 갖는다. 이 설계가 더하는 것은 아래다.

- 1번의 걸린 시간은 `INTENT_JUDGED` 의 `elapsedMs` 로 센다. 최댓값이 판단 상한 기본값을 넘으면 상한을 올린다
- 2번의 일치 비율은 `INTENT_JUDGED` 의 `intent` 와 대화의 글을 대조해 센다
- 켜기 전에 판정 profile 이 만들어졌고 준비 확인이 참인지 본다
- 켠 뒤 되돌려야 하면 설정을 먼저 끈다. 서버 PR 앞 이미지로는 되돌리지 않는다
- 켠 뒤 품질 묶음 `mid-turn-message` 를 평가 전용 사용자로 돌려 기능 완료 증거에 남긴다

## PR 나눔

스펙 DECISION8 대로 서버 PR 다음 화면 PR 이다. 둘 다 설정을 끈 채 배포하고, 화면 PR 까지 배포한 뒤 운영 확인을 마치고 켠다.

| PR | 담는 것 | 인수 조건과 검사 |
| --- | --- | --- |
| 서버 PR | Hermes steer 계약 다시 읽기, 계약 파일, 판정 profile 틀과 plugin 생성 경로, 판단 서비스와 판단 실행(에이전트 없이 도는 길과 정리), 대기 줄 판단 칸과 버전 3, 이번에 보낼 글 묶음, 말풍선 상태 값 셋과 `saveQuestion` 규칙, `sent_parts` 의 `line`, 마지막 사용자 행 판정, 중지와 맡긴 일 그만두기, "지금 반영" API, 맡긴 일 구역(입력 앞), 판단 기록, 설정 합치기, `StubHermesRunsClient` 와 E2E 가짜 Hermes, 품질 묶음과 `afterAnswer`, 문서(아래 "문서 개정") | REQ1 부터 REQ10 까지의 서버 쪽. 위 "검증 전략" 의 서버 테스트, 고친 Hermes 테스트, `EvalBundlesTest`, `check-local.ts --fast` |
| 화면 PR | 대기 말풍선의 판단 한 줄, "지금 반영", 취소 막기, steer 말풍선 글, 행 조각 한 줄, `STOPPED` 와 `ALREADY_DONE` 행의 자리, 입력창 위 상자 정리, 관리자 실행 트리의 판단 줄, 브라우저 테스트 | REQ1 부터 REQ4, REQ8, REQ9, REQ10 의 화면 쪽. 대기열 브라우저 테스트(설정 꺼짐)와 새 판단 브라우저 테스트(설정 켬)를 데스크톱과 모바일로 로컬에서 돌린다 |

서버 PR 은 backend 와 Hermes plugin, 계약을 함께 바꾼다. 저장소 규칙이 Hermes plugin 과 profile 변경을 그 기능의 backend PR 에 붙여도 된다고 하므로 나누지 않는다. 크기 경고가 나면 그 까닭을 PR 본문에 적는다. 위험 라벨은 작성자가 [ADR-20261102 / feature-loop](../../../adr/ADR-20261102-feature-loop.md) 4절의 기준표로 고른다.

### 문서 개정

스펙의 "도메인 규칙 변경" 이 미룬 대체 줄을 정한다. 모두 서버 PR 이 고친다. 동작이 바뀌는 때가 그 PR 이기 때문이다.

| 문서 | 고치는 것 |
| --- | --- |
| 새 ADR(공통 층, `docs/adr/`) | "답 중 글의 의도는 Control Plane 이 판정 전용 profile 로 부른 모델이 정하고, 코드는 판단할 글과 중지의 실행, 애매하면 넣기만 정한다". 기각한 대안과 ADR-002 와의 관계를 적는다. 번호는 서버 PR 이 `orch queue reserve --kind adr` 로 받는다 |
| [ADR-20261116 / run-steer](../../../adr/ADR-20261116-run-steer.md) | "운영 결정 대체 (2026-11-21)" 아래에 새 ADR 이 그 운영 결정과 "대기 줄이 비어 있을 때만" 조건을 대체한다는 줄. 일부 대체라 옮기지 않는다 |
| [대화 README](../chat/flow.md) 의 "응답 중 대기열", "응답 중에 보낼 때", "도는 실행에 끼워 넣기" | 이 기능을 가리키고, 설정 이름과 상태 글을 바꾼다(스펙 DECISION9) |
| [이전 steer 설계](../chat/design.md) | 맨 위에 이 설계가 설정, 끼우는 조건, 상태 글을 대체한다는 줄 |
| [맡은 에이전트의 질문 카드 설계](../../agent/delegated-ask/design.md) 의 "비서 쪽에 보이는 것" | 설정이 켜지면 기다리는 질문이 맡긴 일 구역 안으로 들어가고 자리가 입력 앞으로 바뀐다는 줄 |
| [`runs-api.md`](../../../../hermes/docs/contract/runs-api.md) 의 steer 절 | 다시 읽은 결과와 설정 이름 |
| [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) | `chat_message.steer_state` 의 값과 `sent_parts` 의 `line`, 대기 줄 칸과 버전 3, `agent_execution.login_judge` 의 넓힌 뜻과 에이전트 없는 판단 줄, `execution_event` 의 새 종류 |
| [바로 올리는 말풍선](../instant-bubble/README.md) | 화면 PR 이 상태 글과 입력창 위 상자 줄을 고친다 |

## 다른 작업과의 겹침

| 작업 | 겹치는 곳 | 정한 것 |
| --- | --- | --- |
| 다시 생성 없애기의 서버 작업(화면은 #1458 로 머지) | 판단 대상 turn 에 다시 시도(`Regenerate`)가 있다. 이전 steer 의 "steer 말풍선이 낀 답은 다시 생성하지 않는다" | 다시 시도만 남으면 그 turn 을 그대로 판단 대상에 둔다. 이름이 바뀌면 따른다. `STOPPED`, `ALREADY_DONE` 행은 다시 시도의 질문이 아니다. 먼저 머지된 쪽을 다른 쪽이 합친다 |
| 응답 시간 추이 스펙(`docs/features/admin/response-time-trends/`, 작성 중) | 시작 시각이 보낸 때이고 "앞 turn 대기" 를 센다 | 판단 실행 줄은 에이전트와 대화가 없는 자식 줄이라 일의 종류 묶음과 왕복 수에서 빼야 한다. 도는 답에 넣은 글은 새 실행을 만들지 않는다. 판단이 늦어 넘긴 글은 받은 시각을 그대로 둔다. 지금 `prependCarried` 는 돌아온 글의 받은 시각을 되돌린 때로 적으므로, 그 스펙의 설계가 말풍선 행의 시각을 써야 한다. 그 스펙 작업에 이 줄을 전한다 |
| 첫 응답 개선(`jon890/ttft-first-line`, 아직 PR 없음) | turn 마다 바뀌는 글을 지침에서 입력으로 옮기고 `AssembledContext` 의 모양을 바꾼다 | 맡긴 일 구역은 입력 앞에 둔다. 그 작업이 먼저 머지되면 그 자리를 쓰고, 아니면 서버 PR 이 같은 원칙으로 두고 뒤에 머지되는 쪽이 합친다 |

## 결정 기록 연결

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 스펙 DECISION1, DECISION2, DECISION7, DECISION11, DECISION22, 이 설계 DECISION1, DECISION2, DECISION5 | architecture | 서버 PR 이 새 ADR 로 남기고 run-steer 의 운영 결정을 대체한다. 되돌리면 판정 profile, 대기 줄 버전, 말풍선 상태를 함께 바꿔야 하고, 품질 평가의 판정 profile 도 이 결정을 다시 참조한다 | 이 설계 |
| 이 설계의 나머지 | 필요 없음 | 이 기능 안의 배치와 값이다 | 이 설계 |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 판단을 어디서 부르나 | `chat/nextturn` 의 판단 서비스가 대기 글을 저장한 뒤 요청 밖에서 부른다 | 작성자 | 대기 줄과 steer, 다음 차례를 정하는 자리가 모두 여기 있다. 요청 안에서 부르면 판단 몇 초 동안 보내기 응답이 늦는다 |
| DECISION2 | 판정 profile 을 누가 만드나 | Control Plane 이 대시보드 plugin 의 생성 감싸기에 판정 틀을 더해 처음 쓸 때 만든다 | 작성자 | 홈서버 손작업 없이 Control Plane 이 끝까지 한다(ADR-018). 도구 확인을 만드는 요청 안에서 하는 지금 규칙을 그대로 쓴다. 지운 가치 판단은 설치가 만들고 준비 확인만 했는데, 그러면 켤 때 운영 작업이 하나 더 생긴다 |
| DECISION3 | 판단 상태를 어디에 두나 | 대기 줄 JSON 의 글마다 `judgment`, `judgedExecutionId`, `judgedSince`. 멈추는 중과 먼저 보낼 글이 있는 줄만 저장 버전 3 | 작성자 | 테이블을 늘리지 않는다. 대기 줄을 바꾸는 하나뿐인 잠금을 그대로 쓴다. 앞 이미지가 모르는 칸을 버려도 해가 없는 값은 버전을 올리지 않고, 순수한 중지 글처럼 보내면 안 되는 값만 올린다 |
| DECISION4 | 결과 한 줄을 어디에 두나 | 보내지 않는 글과 그 turn 안의 글은 `chat_message.steer_state` 의 새 값, 다음 차례로 가는 글은 질문 행 `sent_parts` 조각의 `line` | 작성자 | 다음 차례로 가는 글의 행을 미리 만들면 대기 줄 순서와 행 순서가 어긋나고 답 없는 질문 행이 생긴다. 조각에 두면 화면, Hermes, 대기 줄 순서가 같다. 둘 다 마이그레이션이 없다 |
| DECISION5 | 판단 기록 | turn 루트 실행을 부모로 둔 에이전트 없는 자식 실행 줄과 `INTENT_JUDGED` 사건 | 작성자 | 실행 트리가 이미 자식 줄과 사건을 보인다(REQ9). 사용량이 그 사용자에게 센다(스펙 DECISION21). 판단 피드백 사건 표는 사람의 반응을 적는 곳이다 |
| DECISION6 | 판단 실행의 도구 막기 | 판정 profile 에 도구를 두지 않고, 실행 줄의 `login_judge` 표시도 함께 적는다. 칸 이름은 그대로 두고 뜻을 넓힌다 | 작성자 | 틀이 도구를 닫아도 plugin 도구가 새로 켜질 수 있다([`settings-api.md`](../../../../hermes/docs/contract/settings-api.md) 의 "plugin toolset 이름"). 이름을 바꾸면 마이그레이션과 도구 판정 세 곳을 함께 고쳐야 한다 |
| DECISION7 | 판단 중 차례를 붙잡나 | 판단 중, 멈추는 중 글이 있으면 대기 글의 차례를 열지 않고, 판단 결과는 그 글을 보낼 때 돌던 turn 에만 반영한다. 오래된 표시는 지연 작업과 `tryPending` 이 정리한다 | 작성자 | 스펙 DECISION26 이 판단을 기다렸다가 따르라고 했다. 입력창의 바로 보내기와 로그인 뒤 이어 가기는 대기 줄과 상관없이 turn 을 열므로, 반영할 turn 을 번호로 묶어야 나중 turn 을 잘못 멈추지 않는다 |
| DECISION8 | 순수 중지와 이어서 할 요청 | 순수 중지는 turn 끝 정리에서 그 turn 안의 `STOPPED` 행으로 답 뒤에 저장한다. 이어서 할 요청은 `SEND_FIRST` 로 두어 멈춘 줄에서도 그 글만 먼저 보낸다 | 작성자 | 멈춘 답 아래에 사용자 말이 남아 순서가 맞는다. 다음 차례를 여는 자리를 `tryNext` 하나로 둔다(ADR-048). 다른 대기 글을 멈추라는 스펙 REQ4 를 지킨다 |
| DECISION9 | 중지를 하지 못했을 때 | steer 로 보낸다. 받으면 "지금 답에 반영할게요" 다 | 작성자 | 이 설계가 정한 것이다. 멈추지 못한 답에 "그만해" 를 넣으면 비서가 스스로 멈춘다. 대기 줄에 두면 원하지 않은 답이 끝까지 돈다. 애매하면 넣는다는 스펙 DECISION2 와 같은 쪽이다 |
| DECISION10 | 맡긴 일 구역의 자리와 설정 | 입력 앞에 두고 기능 설정이 켜졌을 때만 넓힌다. 꺼지면 지금 구역 그대로다 | 작성자 | turn 마다 바뀌는 글을 지침에 두면 prompt cache 가 깨진다. 스펙 DECISION8 이 기능을 설정 하나로 끄게 했으므로 이 구역도 그 설정 뒤에 둔다 |
| DECISION11 | 품질 묶음 범위 | 맡긴 일 세 문항만 묶음에 넣고 차례 칸 `afterAnswer` 를 더한다. 둘째 차례 전에 일이 끝났으면 건너뜀이다. 답 중 방향 바꾸기와 판단 정확도는 운영 확인으로 본다 | 작성자 | 스펙이 기술 설계에 맡겼다. 답 중간의 때를 묶음으로 정하면 결과가 모델 속도에 흔들린다 |
| DECISION12 | 판단 상한 기본값 | 10초. 켜기 전 운영 확인 1 의 최댓값으로 고친다 | 코디네이터 대리 2026-12-07 | 스펙 DECISION7 의 실측을 이 설계에서 할 수 없었고 운영 DB 읽기는 허락 범위 밖이다. 실패해도 steer 로 가 멈추지 않으므로 값이 틀려도 안전한 쪽이다 |
| DECISION13 | 서버 PR 을 더 나누나 | 나누지 않는다. 서버 PR 하나에 Hermes plugin 과 계약을 함께 둔다 | 작성자 | 스펙 DECISION8 이 두 PR 로 정했다. 저장소 규칙이 plugin 과 profile 변경을 backend PR 에 붙이는 것을 허락한다 |
| DECISION14 | 맡긴 일을 멈추고 이어서 할 요청이 있을 때("그 검색은 그만하고 대신 노트북 찾아 줘") | Control Plane 이 그 맡긴 일을 바로 그만두고, 같은 글을 도는 답에 넣는다. 말풍선은 답 위로 옮겨 "지금 답에 반영할게요" 이고 일 카드는 그만둠이다. 비서가 이미 멈춘 일을 다시 멈추려 해도 아무 일이 없다(지금 그만두기가 끝난 카드에 `ALREADY_ENDED` 를 돌려준다) | 사용자 2026-12-07(스펙 DECISION27 로도 적었다) | 분명히 멈추라고 한 일은 중지 단추처럼 곧바로 멈추고(스펙 DECISION1), 이어서 할 요청은 답이 끝나기를 기다리지 않고 지금 답이 반영한다. 같은 글이 두 번 실행되지 않는다 |
| DECISION15 | 맡긴 일 카드를 어떻게 가리키나 | 카드 열쇠(`task:<taskId>`, `work:<workId>`)로 가리키고 포트가 종류에 따라 `DelegatedTaskStop` 과 `SubtaskScheduler.stopWork` 로 나눠 보낸다. 지금 turn 이 딸린 카드는 목록에서 뺀다 | 작성자 | 두 카드는 번호와 그만두는 서비스가 다르다. 화면의 두 그만두기 단추와 같은 길이다. 딸린 turn 을 멈추는 카드를 넣으면 지금 답이 멈춘다(스펙 DECISION24) |
| DECISION16 | 판단 줄을 실행 한도에서 빼는 기준 | 판단 표시가 있고 `agent_id` 가 빈 줄을 `countRunningOutsideTurns` 에서 뺀다 | 작성자 | 실행 줄에 종류 칸이 없고, 로그인 판단 줄은 같은 판단 표시를 쓰지만 에이전트가 있어 한도 안에서 세야 한다. 새 칸을 더하는 것보다 두 칸의 조합이 작다 |
| DECISION17 | 설정을 켠 테스트와 끈 테스트를 함께 돌리는 방법 | 테스트 서버는 기능을 끈 채 띄우고, 테스트 지원 경로로 사용자마다 켠다 | 작성자 | 서버 하나를 모든 테스트가 나눠 쓰므로 실행 중 전체 설정을 바꾸면 병렬 테스트끼리 섞인다. 서버를 하나 더 띄우면 테스트 시간이 늘어난다. 사용자마다 켜면 지금 대기열 테스트가 그대로 REQ10 을 본다 |
