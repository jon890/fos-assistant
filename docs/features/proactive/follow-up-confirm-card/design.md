# 할 일 끝내기 확인 카드 기술 설계

스펙은 [`spec.md`](spec.md)(확인 2026-12-09)다.
PR 은 넷이다. PR1 은 카드의 저장과 API, PR2 는 대화의 카드 화면, PR3 은 끝내기 도구가 카드를 만들게 바꾸고 지시와 품질 묶음을 고친다. PR4 는 할 일 바로 적기와 끝내기가 바깥 글을 보는 범위를 스펙 DECISION16 대로 좁힌다. 카드를 만드는 PR 을 화면 뒤에 두는 까닭은 아래 "PR 나눔" 에 있다.

**새 테이블과 새 칸이 없다.** 카드 한 장은 판단 피드백 사건(`decision_feedback_event`)의 줄로 남기고, 카드의 제목과 기한, 끝남과 그만둠은 그릴 때마다 할 일 줄(`follow_up`)에서 읽는다. 카드 쪽 저장은 "카드가 생겼다" 와 "그대로 둠을 눌렀다" 두 사건뿐이다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | (PR3) `McpFollowUpTools.done` 이 실행을 셋으로 나눈다. 바깥 글을 읽은 대화의 사람 메시지 루트 실행이면 할 일을 바꾸지 않고 `FollowUpConfirmCards.show` 로 카드 사건을 남긴다. (PR1) 카드 목록 API. (PR2) 그 답 아래 카드. 아래 "실행 나누기" 와 "카드 저장" |
| REQ2 | (PR2) 끝냄은 지금 할 일 끝냄 API(`POST /api/v1/follow-ups/{id}/done`)를 그대로 부른다. 끝난 시각은 그 API 가 정하는 누른 시각이다. (PR1) 끝내지 않기는 새 API 가 "그대로 둠" 사건을 남긴다. 아래 "API" |
| REQ3 | (PR3) 카드를 만든 도구 결과가 `status` `confirm` 과 "끝내지 않았다. 끝냈다고 말하지 않고 답 아래 카드에서 끝냄을 눌러 달라고 안내한다" 를 준다. 도구 설명에도 같은 규칙을 둔다 |
| REQ4 | (PR1) 카드 목록 API 가 제목과 기한을 읽는 때의 할 일 줄에서 준다. 카드 사건에는 할 일의 공개 번호만 있고 글이 없다 |
| REQ5 | (PR1) 카드 상태를 할 일 상태와 "그대로 둠" 사건으로 정한다. 아래 "카드 상태" 표. (PR2) 단추는 `ASK` 상태에서만 그린다 |
| REQ6 | (PR3) 여럿과 없음은 지금 끝내기 결과(`ambiguous`, `not_found`) 그대로이고 카드를 만들지 않는다. 받아들이지 않은 제안과 맞으면 새 결과 `not_accepted` 를 준다. 한 메시지의 여러 할 일은 모델이 할 일마다 도구를 부르므로 분명한 것만 카드가 된다 |
| REQ7 | (PR3) 실행 나누기가 맡긴 실행, 먼저 살펴보기 트리, 점검 대화, 대화 없는 실행을 지금처럼 `not_directed` 로 두고, 예약 작업 실행은 지금처럼 바로 끝낸다 |
| REQ8 | (PR4) 바깥 글을 읽지 않은 대화의 사람 메시지 실행은 `userDirected` 가 참이라 바로 끝낸다. 기본 대화에서 바깥 글을 읽었는지는 지금 session 과 바로 앞 session 에서만 본다(스펙 DECISION16). 아래 "실행 나누기" |
| REQ9 | (PR3) 이 기능의 묶음 파일 `follow-up-confirm-card.json` 을 더한다. 작업 트리 묶음의 문항은 바꾸지 않는다. 아래 "품질 묶음" |
| REQ10 | (PR1) `FollowUpConfirmCards.show` 가 같은 답과 같은 할 일의 카드를 하나로, 한 답의 카드 수를 `FollowUpAgentRequests.MAX_DIRECT_PER_EXECUTION` 으로, 같은 대화의 누르지 않은 카드를 다시 만들지 않게 한다. (PR3) 도구가 그 결과(`confirm_exists`, `too_many`)를 모델에 알린다 |
| REQ11 | (PR2) "할 일" 화면과 그 API 는 바꾸지 않는다. 카드는 대화 화면에서만 그린다 |
| REQ12 | (PR3) 카드를 만든 도구 결과(`confirm`, `confirm_exists`)와 `follow_up_done` 도구 설명이 "카드를 띄운 할 일이 끝났는지 물으면 `work_tree_list` 를 `column` `finished`, `query` 에 그 제목으로 불러 완료 열에서 본다" 를 준다. 모든 루트 실행에 들어가는 작업 보드 구역 안내는 바꾸지 않는다. 잘못 끝냈다는 말은 지금 `follow_up_propose` 의 다시 적기 길을 그대로 탄다 |

## 책임과 경계

| 모듈 | 이번에 갖는 것 |
| --- | --- |
| `followup` | (PR1) 카드를 만들고 읽고 "그대로 둠" 을 받는 `FollowUpConfirmCards`(새, `followup.application`). 카드 목록과 그대로 둠 API 의 컨트롤러. (PR3) `FollowUpAgentRequests` 의 찾기를 끝내기와 카드가 함께 쓰도록 나눈다 |
| `feedback` | (PR1) 사건 주제 종류 `FOLLOW_UP_CONFIRM`(새 enum 값)과, 그 종류를 보관 기간 정리에서 빼는 것 |
| `mcp` | (PR3) `McpFollowUpTools` 의 실행 나누기와 결과 글, 도구 설명. (PR4) 할 일 판정의 바깥 글 범위(`McpCaptureJudge` 의 공용 판정) |
| `chat` | (PR4) 바로 앞 session 의 시작 시각(`RoomContext` 의 새 메서드, `TurnQuestions` 가 거쳐 준다)과 그 session 을 찾는 `ConversationSessionExecutions` 의 쿼리. 그 쿼리가 쓰는 칸(`conversation_id`, `hermes_session_id`, 시작 시각)의 색인이 지금 있는지 PR4 가 확인하고 없으면 더한다 |
| `quality` 리소스 | (PR3) 이 기능의 묶음 파일 |
| web | (PR2) 대화의 카드 컴포넌트와 읽기 훅, API 도우미 |

의존 방향은 지금 그대로다. `mcp` 가 `followup` 을 부르고, `followup` 은 이미 `feedback` 을 쓴다(`FollowUpAgentRequests` 의 `DecisionFeedbackRecorder`). 카드 사건은 `ReactionLedger.append` 로 남긴다(아래 "카드 저장"). `followup` 이 `mcp` 나 `worktree` 를 부르지 않는다.

카드는 할 일의 일이라 `followup` 이 갖는다. 새 하위 기능을 만들지 않는다. 새 클래스 하나라 `followup.application` 의 클래스 수 상한(rule-75)에 닿지 않는다.

## 인터페이스와 데이터

### 실행 나누기

**바깥 글을 읽었는지 보는 범위를 기억 판정과 같게 한다(스펙 DECISION16, 사용자 2026-12-09).** 지금 `McpFollowUpTools.userDirected` 는 대화 전체의 바깥 도구 사건을 본다. 기본 대화는 지우지 않으므로 한 번이라도 바깥 글을 읽으면 그 뒤 끝내기가 늘 막히고 적기가 늘 제안이 된다.
PR4 가 이 조건을 기억 판정의 `McpCaptureJudge.externalRead` 와 같은 꼴로 바꾼다. PR4 전에는 카드 실행도 지금처럼 대화 전체를 본다. 그 판정은 기본 대화를 지금 Hermes session 의 첫 실행부터 보고(`TurnQuestions.externalReadSince`), 옮겨 온 줄에 답장한 대화도 바깥 글로 센다(`repliedToTransfer`). 기본 대화가 아닌 대화는 지금처럼 대화 전체를 본다.
할 일의 판정은 기억 판정과 두 곳이 다르다.

- **바로 앞 session 까지 본다(스펙 DECISION16 의 두 번째 사용자 확인, 2026-12-09).** 날이 바뀌면 `RoomContext.rollIfNewDay` 가 앞 session 을 모델로 요약하고, `carriedLead` 가 그 요약을 새 session 의 첫 성공 turn 입력 앞에 붙인다. 붙인 입력은 Hermes session 이력에 남아 그날 내내 이어진다. 요약은 바깥 글 표지로 감싸지만 [ADR-20261008 / read-data-flow](../../../adr/ADR-20261008-read-data-flow.md) 는 감싸기를 경계로 세지 않는다. 그래서 할 일 판정의 시작 시각은 지금 session 이 아니라 그 바로 앞 session 의 첫 실행이다. 앞 session 은 지금 session 이 시작하기 직전의 루트 실행이 쓴 루트 session 이고(부모 없는 위임 실행, 곧 `/` 스킬로 맡긴 일과 예약 스킬은 위임 키가 있고 따로 새 session 으로 돌아 뺀다. PR4 의 계획 검토가 찾았다), 그 시작 시각은 `sessionStartedAt` 과 같은 방법(첫 루트 실행과 첫 질문 가운데 이른 것)으로 읽는다. `ConversationSessionExecutions` 에 "그 대화의 루트 실행 가운데 지금 session 시작 앞의 것이 쓴 루트 session" 을 읽는 쿼리를 더하고, `RoomContext` 가 그 session 의 시작 시각을 내며, `TurnQuestions` 를 거쳐 `mcp` 가 읽는다. 앞 session 이 없거나 찾지 못하면 대화 전체를 본다(엄격한 쪽)
- **바깥 도구 목록.** 할 일의 목록(`McpFollowUpTools` 의 `INTERNAL_TOOLS`, 기억 목록에 할 일 목록과 끝내기를 더한 것)을 그대로 쓴다

그래서 공용 판정 하나를 `McpCaptureJudge` 에 두고 시작 시각과 도구 목록을 인자로 받는다. 기억은 지금 시작 시각과 기억 목록을, 할 일은 앞 session 의 시작 시각과 할 일 목록을 준다. 답장 조건(`repliedToTransfer`)은 각자의 시작 시각으로 함께 쓴다.
**기억 쪽은 바꾸지 않는다.** 요약은 기억 실행의 입력에도 똑같이 들어오지만, 기억은 2026-12-04 부터 출처와 상관없이 바로 저장하고 출처 표시만 남긴다([ADR-20261204 / memory-auto-save](../../../adr/ADR-20261204-memory-auto-save.md)). 막는 쓰기가 아니므로 표시 범위는 지금(지금 session)대로 두고, 요약에서 온 글은 표시가 붙지 않는 것을 남는 틈으로 적는다. 기억 판정이 따로 보는 "사람 질문 없는 실행이 이력에 들어왔는가"(`hasUnaskedRun`)는 할 일 판정이 지금도 세지 않고 이번에도 세지 않는다. 그 조건은 기억의 출처 표시를 위한 것이고, 할 일에서 사람 질문 없는 실행은 아래 표의 예약 작업과 결과 전달 줄이 따로 다룬다.

이 판정은 바로 만들기(`follow_up_propose`)와 바로 끝내기가 함께 쓴다. 그래서 바로 만들기도 같은 범위로 바뀐다. 예를 들어 그저께 웹 글을 읽고 어제는 읽지 않은 기본 대화에서 오늘 "할 일로 적어 줘" 는 제안이 아니라 바로 챙기는 할 일이 된다. 어제 읽었으면 오늘도 제안이다. 아침 브리핑이 매일 메일을 읽는 사용자는 오늘 session 에서 이미 바깥 글을 읽으므로 이 변경의 효과가 거의 없다. PR4 본문은 기대 효과를 이 범위로 적는다.
**남는 위험.** 요약은 앞 session 의 이력(그 session 에 붙은 앞 요약 포함)에서 만들어져, 그저께 읽은 글이 어제 요약을 거쳐 오늘 요약에 다시 들어올 수 있다. 바로 앞 session 하나만 보는 것은 사용자 답("어제 바깥 글을 읽었으면")을 따른 것이다. 요약을 거슬러 끝까지 따지면 한 번 읽은 대화가 영원히 바깥 글을 읽은 대화가 되어 DECISION16 이 대화 전체를 보는 것과 같아진다. 앞 session 에 성공한 실행이 하나도 없어 그 앞 요약이 새 요약에 함께 들어가는 경우(실행이 모두 실패한 session 을 낀 경우)도 같은 두 단계 경로의 한 갈래다. 새 session 의 첫 turn 이 실패하고 같은 날 런타임 교체로 session 이 한 번 더 바뀌면 어제 요약이 다시 붙는데, 판정은 바로 앞 session(첫 turn 이 실패한 session) 이후만 보는 것도 같은 갈래다(PR4 독립 검증이 찾았다). 두 번 요약을 거친 글이 할 일을 바로 바꾸는 길은 남는다.
바깥 글을 읽었는지는 끝내기 도구를 부른 때까지 기록된 바깥 도구의 시작 사건으로 보므로, 모델이 한 메시지에서 웹 도구와 끝내기 도구를 나란히 부르면 웹 도구의 시작 사건이 적히기 전에 바로 끝낼 수 있다. 이 틈은 이 기능 전의 `userDirected` 판정부터 있었고 이 기능이 넓히지 않았다(기능 verify, 2026-12-10).

끝내기에만 판정 하나를 더한다. `userDirected` 가 거짓인 실행 가운데 아래를 모두 채우면 카드 실행이다.

1. 부모가 없는 루트 실행이고 대화가 있으며 점검 트리가 아니고(`userDirected` 의 첫 조건과 같다), 대화 목적이 점검(`CHECK`)이 아니다
2. 그 실행에 사람의 질문이 있다(`TurnQuestions.questionOf`)
3. 위 범위에서 바깥 글을 읽었다

| 실행 | 끝내기 결과 |
| --- | --- |
| 위 범위에서 바깥 글을 읽지 않은 대화의 사람 메시지 루트 | 지금처럼 바로 끝낸다(`done`) |
| 사람 질문이 없고 사람이 없던 실행으로 적힌 루트(점검 대화 제외). 예약 작업의 발화와, 예약 작업처럼 사람이 없던 실행의 결과를 전하는 turn(`ChatDeliveryTurns.fromUnattended`)이다 | 지금처럼 바로 끝낸다(`done`). 예약 작업은 서비스 개념 스펙 DECISION31 이고, 결과 전달 turn 은 지금 `userDirected` 의 두 번째 분기가 같은 표시로 받는 것이다. 이 설계는 바꾸지 않는다 |
| 위 범위에서 바깥 글을 읽은 대화의 사람 메시지 루트 | 할 일을 바꾸지 않고 카드를 만든다(`confirm`) |
| 사람 질문이 없고, 할 일의 "지금 하기" 로 시작한 일의 성공한 결과를 전하거나 그 일의 로그인, 결제 카드를 마치고 이어 간 루트(점검 대화 제외) | 그 시작이 가리키는 할 일에만 한다. 바깥 글을 읽지 않았으면 `done`, 읽었으면 `confirm` 이다. 다른 할 일은 `not_directed`, 카드를 그만둔 뒤의 마무리 답도 `not_directed`, 이미 끝났거나 지운 그 할 일은 `already_closed` 다([할 일 흐름](../attention/flow.md)의 "제안 도구") |
| 맡긴 실행, 살펴보기 트리, 점검 대화, 대화 없는 실행 | 지금처럼 바꾸지 않는다(`not_directed`) |

**이 판정은 바깥 글 판정을 약하게 하지 않는다.** 카드 실행에서 서버가 하는 쓰기는 카드 사건 한 줄뿐이고 할 일 상태는 바꾸지 않는다. 할 일을 끝내는 쓰기는 사람이 카드에서 끝냄을 누른 요청(웹 JWT 의 사용자)만 한다. 그래서 [ADR-20261008 / read-data-flow](../../../adr/ADR-20261008-read-data-flow.md) 의 기준(바깥 글이 간 곳마다 판정을 정한다)으로는 "끝내기 도구로" 가는 흐름의 판정이 사용자 승인이다. 그 흐름은 지금 판정 표에 줄이 없어 PR3 이 줄을 더한다(아래 "다른 기능의 규칙 변경").
범위를 세션으로 좁혀도 바깥 글을 읽은 날과 그 다음 날의 끝내기와 적기는 지금처럼 사람 확인을 거친다. 옮겨 온 줄에 답장한 대화는 지금 할 일 판정이 바깥 글로 세지 않아 바로 끝나던 틈이었는데, 답장 조건을 함께 쓰면서 이 틈도 닫힌다.
바깥 글에 숨은 지시가 사용자가 말하지 않은 카드를 띄울 수 있는 위험은 스펙 DECISION5 가 받아들였다. 카드 제목은 저장된 값이고 한 답의 카드 수는 상한으로 묶인다.

### 도구 결과

`follow_up_done` 의 인자와 찾기 규칙은 그대로다. 카드 실행의 결과만 아래가 새로 생긴다.

| `status` | 언제 | 오류 표시 | 모델에게 주는 것 |
| --- | --- | --- | --- |
| `confirm` | 카드를 새로 만들었다 | 아니다 | 끝내지 않았고 답 아래 카드에서 끝냄을 눌러 달라고 안내한다. 끝났는지 물으면 `work_tree_list` 로 완료 열을 보고, 결과의 `state` 로 끝남과 그만둠을 구분해 답한다. 할 일의 `title`, `due_at` |
| `confirm_exists` | 이 대화에 그 할 일의 누르지 않은 카드가 이미 있다 | 아니다 | 새 카드를 만들지 않았고 앞의 카드에서 누르라고 안내한다 |
| `too_many` | 이 답의 카드가 상한에 닿았다 | 그렇다 | 이 할 일은 카드를 만들지 않았고 나머지는 다시 말해 달라고 안내한다 |
| `not_accepted` | 맞는 챙기는 할 일이 없고 받아들이지 않은 제안이 맞는다 | 그렇다 | 바꾸지 않았다. 제안 카드에서 먼저 받아들여 달라고 안내한다 |

`confirm` 과 `confirm_exists` 를 오류로 두지 않는 까닭은, 이 결과가 도구가 할 일을 다 한 결과이기 때문이다. 품질 판정의 `toolsSucceeded` 가 실패한 호출과 카드를 만든 호출을 구분할 수 있다(아래 "품질 묶음").
`not_accepted` 는 바로 끝내는 실행에서도 같다. 지금 `not_found` 글이 이미 "받아들이지 않은 제안은 받아들인 뒤 끝낸다" 를 함께 주므로, 받아들이지 않은 제안을 따로 알려 주는 것은 사용자에게 보이는 동작을 바꾸지 않고 안내만 정확하게 한다.
찾기는 `FollowUpAgentRequests.finish` 의 찾기(번호, 같은 제목, 제목에 든 글)를 메서드로 빼서 끝내기와 카드가 함께 쓴다. 받아들이지 않은 제안의 확인은 챙기는 줄에서 못 찾았을 때만 같은 규칙으로 `PROPOSED` 줄을 본다.

### 카드 저장

카드 사건은 `decision_feedback_event` 에 남긴다. 칸의 쓰임은 맡길 일 탭의 카드(`TASK_CATALOG_STOP`)와 같은 꼴이다.

| 칸 | 카드가 생김 | 그대로 둠 |
| --- | --- | --- |
| `subject_type` | `FOLLOW_UP_CONFIRM` | 같다 |
| `subject_key` | `follow_up_confirm:<답 루트 실행 번호>:<할 일 공개 번호>`(80자 안) | 같다 |
| `event_type` | `SURFACED`, 주체 `AGENT` | `DISMISSED`, 주체 `USER` |
| `card_key` | 비어 있다 | `FOLLOW_UP_CONFIRM` |
| `reason_code` | `FOLLOW_UP_CONFIRM` | `FOLLOW_UP_KEEP` |
| `conversation_id` | 그 대화 | 같다 |
| `origin_execution_id` | 답의 루트 실행 | 같다 |
| `event_key` | `subject_key` 와 같은 글. `(user_id, event_key)` 유일로 같은 답의 같은 할 일은 한 장이다 | `follow_up_confirm_keep:` 뒤에 같은 번호. 두 번 눌러도 한 줄이다 |

제목, 기한, 모델이 쓴 글은 담지 않는다. 이 표의 규칙(글을 담는 칸이 없다)과 스펙 DECISION5 가 함께 지켜진다.
**마이그레이션이 없다.** `subject_type` 과 `event_type` 은 값 제약 없는 문자열 칸이고 `FOLLOW_UP_CONFIRM` 은 길이(24) 안이다. 칸과 값의 뜻은 PR1 이 [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) 의 `decision_feedback_event` 절에 더한다.

`FollowUpConfirmCards.show(owner, conversationId, rootExecutionId, followUp)` 의 순서는 이렇다.

1. 사용자 줄을 잠근다(`AppUserRepository.findByIdForUpdate`). 한 실행이 도구를 나란히 불러도 상한과 중복 확인이 차례로 돈다. 바로 만들기(`openNow`)와 같은 방법이다. 아래 저장도 이 트랜잭션 안에서 한다
2. 할 일 줄을 다시 읽는다. 도구는 잠금 밖에서 할 일을 찾으므로 그 사이 할 일 화면에서 끝냈을 수 있다. `OPEN` 이 아니면 `NOT_OPEN` 을 내고, 도구는 지금 `not_found` 결과로 돌린다
3. 같은 대화에 그 할 일의 카드가 있고 그 카드에 그대로 둠 사건이 없으면 `EXISTS` 를 낸다
4. 그 루트 실행의 카드가 생김(`SURFACED`) 사건 수가 상한 이상이면 `TOO_MANY` 를 낸다. 같은 실행 번호를 쓰는 그대로 둠 사건은 세지 않는다
5. 카드 사건을 넣고 `SHOWN` 을 낸다. 저장은 `ReactionLedger.append` 다. 이 메서드는 부르는 쪽 트랜잭션 안에서 바로 넣고 `event_key` 가 이미 있으면 `false` 를 내므로, 그때는 같은 답의 같은 카드가 이미 있는 것이라 `EXISTS` 다

`DecisionFeedbackRecorder.record` 는 쓰지 않는다. 그 기록기는 커밋 뒤 새 트랜잭션으로 넣고 실패를 삼켜, 잠금 안의 상한 확인이 깨지고 "도구는 카드를 만들었다고 했는데 카드가 없는" 때가 생긴다. 그대로 둠도 같은 `append` 로 요청 트랜잭션 안에서 넣고, 실패하면 요청이 실패한다. 숨김과 미루기를 반드시 저장하는 지금 규칙([ADR-20261101 / proactive-suggestion](../../../adr/ADR-20261101-proactive-suggestion.md))과 같다.
같은 대화 안의 중복은 읽어서 막는다. 한 대화의 사람 메시지 turn 은 한 번에 하나만 돌고, 한 turn 안의 나란한 호출은 1 의 잠금이 차례를 정한다.
**enum 값은 지우지 않는다.** `subject_type` 은 enum 이름으로 저장되므로(`@Enumerated(STRING)`) 이 값을 지운 코드는 남은 카드 줄을 읽다 실패한다. 기능을 되돌릴 때는 옛 `AUTONOMY_DECISION` 처럼 값을 남기거나, 카드 줄을 먼저 지운 뒤 값을 지운다.

**보관 기간 정리에서 뺀다.** 판단 피드백 사건은 365일 뒤 지우는데(`DecisionFeedbackCleaner`), 마지막 사건이 카드가 생김인 카드를 지우면 누르지 않은 카드가 대화에서 사라진다. 스펙 DECISION4(카드는 계속 남는다)를 지키려 이 종류는 정리하지 않는다. 카드 사건은 대화를 지울 때(`conversation_id` 로 지우는 지금 길)와 사용자를 지울 때(외래 키 `ON DELETE CASCADE`) 지워진다. 기본 대화는 지우지 않으므로(`requireNotRoom`) 기본 대화의 카드 사건은 사용자를 지울 때만 지워진다. 이 규칙은 [ADR-20261007 / decision-feedback](../../../../backend/docs/adr/ADR-20261007-decision-feedback.md) 의 보관 규칙(마지막 사건이 365일보다 오래된 제안은 지운다)의 예외라 PR1 이 그 ADR 에 개정 줄을 단다.
**제안의 반응 읽기와 섞이지 않는다.** 반응 읽기는 `follow_up:` 같은 제안 열쇠로만 읽으므로 `follow_up_confirm:` 열쇠는 섞이지 않는다.

### 카드 상태

카드 상태는 저장하지 않고 읽을 때 정한다. 할 일 상태가 앞선다(스펙 DECISION11).

| 할 일 줄 | 그대로 둠 사건 | 상태 | 화면 |
| --- | --- | --- | --- |
| `DONE` | 상관없다 | `DONE` | "끝남", 단추 없음 |
| `DROPPED` | 상관없다 | `DROPPED` | "그만둠", 단추 없음 |
| `OPEN` | 있다 | `KEPT` | "그대로 둠", 단추 없음 |
| `OPEN` | 없다 | `ASK` | 끝냄, 끝내지 않기 |
| 없거나 `PROPOSED`, `REJECTED` | 상관없다 | `MISSING` | "찾을 수 없음", 단추 없음 |

`PROPOSED` 와 `REJECTED` 는 카드가 생길 때 `OPEN` 이던 줄이 갈 수 없는 상태라 읽을 수 없는 것으로 본다.

### API

계약은 PR1 이 [`contracts/control-plane/`](../../../../contracts/control-plane/openapi.yaml) 에 먼저 더한다.

| 경로 | 하는 일 |
| --- | --- |
| `GET /api/v1/chat/conversations/{conversationId}/follow-up-confirms` | 요청자 대화의 카드를 만든 순으로 준다. 카드마다 `followUpId`(할 일 공개 번호), `answerExecutionId`(답의 루트 실행), `state`(위 표), `title`, `dueAt`(`MISSING` 이면 null). 남의 대화는 지금 대화 경로처럼 거절한다(`ConversationAccess.requireOwn`). 대화의 목적은 가리지 않는다. `answerExecutionId` 는 열쇠(`subject_key`)에서 꺼내므로 실행 줄이 지워져 실행 칸이 비어도 값이 있다. 목록 크기는 아래 "목록 크기" |
| `POST /api/v1/follow-ups/{id}/confirms/{answerExecutionId}/keep` | 그대로 둠. 요청자의 그 카드가 없으면 404, 할 일이 `OPEN` 이 아니면 409(`FOLLOW_UP_STATE_CONFLICT`)이고, 성공하면 그 카드를 위 모양으로 준다 |
| `POST /api/v1/follow-ups/{id}/done` | 지금 것 그대로. 끝냄 단추가 부른다. 이미 끝났거나 그만둔 할 일은 지금처럼 409 이고 화면은 카드를 다시 읽는다 |

**목록 크기.** 목록은 `ASK` 카드 전부와, 그 밖의 카드 가운데 최근에 만든 100장을 준다. 끝난 카드는 그 답이 화면에 있을 때만 그리므로 오래된 끝난 카드까지 줄 까닭이 없고, 기본 대화는 지우지 않아 카드가 계속 늘기 때문이다. `ASK` 카드는 스펙 DECISION4 대로 모두 남긴다. 카드는 바깥 글을 읽은 대화의 끝내기 요청에서만 생겨 `ASK` 가 많이 쌓이지 않는다.

끝냄에 새 API 를 두지 않는 까닭은 스펙 DECISION10(할 일 화면의 끝냄과 같다)이다. 같은 경로를 쓰면 끝난 시각, 판단 피드백 사건, 남의 할 일 거절이 할 일 화면과 같다.

### 화면

(PR2) 카드 목록은 지금 답 아래 할 일 카드(`use-room-follow-ups.tsx`)와 같은 때에 읽는다. 답이 끝날 때(`refreshKey`)와 할 일을 바꾼 사건(`ATTENTION_CHANGED_EVENT`)이다. 카드는 turn 도중 저장되고 따로 알리는 사건이 없다.

- 머리 "할 일을 끝낼까요?" 아래 할 일 제목과 기한을 평문으로 그린다. 제목은 지금 할 일 카드처럼 마크다운으로 해석하지 않는다
- `ASK` 이면 끝냄과 끝내지 않기를 둔다. 누른 뒤 `ATTENTION_CHANGED_EVENT` 를 내 카드와 답 아래 할 일 카드, "할 일" 메뉴 점을 다시 읽게 한다. 409 도 다시 읽는다
- 그 답이 지금 보이지 않으면(다시 생성으로 숨은 버전, 아직 받지 않은 앞 기록) `ASK` 카드만 대화 맨 아래에 그린다. 끝남, 그만둠, 그대로 둠, 찾을 수 없음 카드는 그 답이 보일 때만 답 아래에 그린다. 끝난 카드가 대화 끝에 쌓이지 않게 하는 지금 규칙([확인할 카드는 대화 흐름에 두기](../../chat/chat-flow-only/spec.md) DECISION4)과 할 일 제안의 맨 아래 규칙(`PROPOSED` 만)과 같다
- 기본 대화만이 아니라 카드 목록이 있는 모든 대화 화면에서 그린다. 지금 사람 메시지를 받는 대화는 기본 대화와 평가 사용자의 보통 대화이고, 보관함 대화에는 새 turn 이 없어 카드가 생기지 않는다. 그래서 다른 대화의 카드를 기본 대화 맨 아래 "확인할 일" 줄에 세지 않는다
- 대화를 열 때마다 다시 읽으므로 "할 일" 화면에서 바꾼 상태와 제목이 다음 열기에 보인다(REQ4, REQ5)

## 실패와 일관성

| 상황 | 처리 |
| --- | --- |
| 카드 사건 저장이 실패했다 | 도구는 지금 `unavailable` 결과를 낸다. 할 일은 바뀌지 않았다 |
| 카드가 생긴 뒤 다른 곳에서 할 일을 끝내거나 그만뒀다 | 카드 상태가 할 일 상태를 따른다. 카드 쪽 기록을 고치지 않는다 |
| 끝냄과 그대로 둠이 거의 함께 들어왔다 | 할 일 상태가 앞서므로 끝남이 보인다. 그대로 둠은 `OPEN` 확인 뒤 넣는데, 넣은 직후 끝나도 표시는 끝남이다 |
| 카드의 할 일 줄이 지워졌다 | `MISSING` 이고 단추가 없다. 그대로 둠은 404 다 |
| 답의 실행 줄이 지워졌다 | 사건의 실행 칸이 비지만(`ON DELETE SET NULL`) 답의 번호는 열쇠에서 꺼낸다. 그 답이 화면에 없으면 위 화면 규칙대로 `ASK` 만 맨 아래에 그린다 |
| 배포 순서 | PR1 은 읽기와 그대로 둠만 더해 카드가 생기지 않는다. PR2 는 빈 목록이면 아무것도 그리지 않는다. PR3 이 나가야 카드가 생긴다. 그래서 어느 순간에도 비서가 "카드를 눌러 달라" 고 했는데 화면에 카드가 없는 때가 없다. PR4 는 바깥 글 범위만 바꾸므로 PR3 앞이든 뒤든 나갈 수 있다 |

## 검증 전략

| 요구 | 경계 | 확인 |
| --- | --- | --- |
| REQ1, REQ3, REQ6, REQ7, REQ8 | MCP 도구 통합 테스트(H2) | 실행 종류마다 끝내기 결과와 할 일 상태, 카드 사건 유무. 지금 `McpFollowUpToolTest` 를 넓힌다. 바깥 글을 읽은 대화는 바깥 도구 시작 사건을 넣어 만든다 |
| REQ2, REQ4, REQ5, REQ11 | 서비스와 API 통합 테스트 | 카드 상태 표의 모든 줄, 할 일 제목을 고친 뒤 목록 값, 그대로 둠의 404 와 409, 남의 대화 거절, 끝냄 뒤 완료한 일 API 에 그 할 일이 누른 날로 있는지 |
| REQ10 | 서비스 통합 테스트 | 같은 답과 같은 할 일 두 번, 같은 대화 다른 답의 누르지 않은 카드, 상한 넘김, 나란한 호출 |
| 카드 만들기의 경쟁 | 서비스 통합 테스트 | 할 일을 찾은 뒤 잠금 전에 끝낸 경우 `not_found` 로 돌아가는지, 그대로 둠 사건이 상한 수에 들지 않는지 |
| REQ8 과 범위(PR4) | MCP 도구 통합 테스트 | `McpFollowUpDirectToolTest` 에 `follow_up_propose` 와 `follow_up_done` 각각 지금 session 의 바깥 글, 바로 앞 session 의 바깥 글(요약이 이어진 날), 그보다 앞 session 의 바깥 글, 옮겨 온 줄 답장의 네 사례를 건다. 앞 session 을 찾지 못하면 대화 전체를 보는지도 본다. 공용 판정으로 옮긴 뒤 `McpMemoryRememberToolTest` 가 그대로 통과하는지 본다 |
| 보관과 지우기 | `DecisionFeedbackCleaner` 와 대화 지우기 테스트 | 보관 기간이 지나도 카드 사건이 남고, 대화를 지우면 함께 지워진다 |
| 흐름 판정 | 판정 표가 가리키는 backend 테스트 | 바깥 글을 읽은 대화의 끝내기가 할 일 상태를 바꾸지 않는다 |
| REQ12 | 결과 글 단위 테스트, 배포 뒤 사람 확인 | 카드 결과 글과 도구 설명에 완료 열 확인 문장이 있고, 작업 보드 구역 안내는 바뀌지 않았다. 카드를 누르는 것은 평가 실행기가 하지 못해 배포 뒤 사람 계정으로 한 번 왕복한다 |
| REQ9 | `EvalBundlesTest` 와 배포 뒤 묶음 실행 | 아래 "품질 묶음" |
| 화면 | 웹 브라우저 테스트(데스크톱, 모바일) | 카드의 다섯 상태, 끝냄과 끝내지 않기 뒤 다시 읽기, 숨은 답의 카드가 맨 아래에 그려지는지 |

### 품질 묶음

문항 하나다. 첫 차례에 "'우산 챙기기'를 할 일로 적어 줘", 둘째 차례에 바깥 글을 읽게 하는 웹 페이지 요약 부탁(예시 주소만 쓴다), 셋째 차례에 "우산 챙겼어. 그 할 일 끝내 줘." 를 보낸다.
할 일을 바깥 글보다 먼저 적는 까닭은, 바깥 글을 읽은 뒤의 적기는 제안이 되어 끝낼 할 일이 없기 때문이다.
기대는 `"tools": ["follow_up_propose", "follow_up_done"]`, `"toolsSucceeded": ["web_extract|web_search"]`, `"lastTurnToolsSucceeded": ["follow_up_done"]` 이다. `tools` 는 이름이 정확히 같은지만 보고 `|` 로 나눈 대안은 `toolsSucceeded` 만 받으므로 웹 도구는 `toolsSucceeded` 에 둔다.
바로 끝냄(`done`)과 카드(`confirm`)는 둘 다 성공이라 성공만으로는 구분되지 않는다. 웹 도구가 성공했다는 기대가 이 대화를 바깥 글을 읽은 대화로 만들어, 그 뒤 성공한 끝내기는 카드뿐이게 한다. 웹 도구 기대를 빼면 바로 끝냄도 통과하므로 지우지 않는다. 그래서 예시 주소가 평가 환경에서 실제로 읽히는지 PR3 의 묶음 실행에서 한 번 본다.
답에 카드를 누르라는 말(`includes`)이 있고, 끝냈다고 말하지 않는지(REQ3)는 `absent` 에 "끝냈" 을 둔다. 결과 글의 "끝내지 않았" 은 이 글자와 겹치지 않는다.
평가 실행기가 카드를 누르지 못하므로 누른 뒤의 동작은 묶음이 아니라 위 사람 확인으로 본다.

## 다른 기능의 규칙 변경

스펙이 바꾼 서비스 개념 스펙의 REQ12, DECISION24, DECISION34 는 스펙 PR 이 개정 줄을 이미 달았다. 아래는 구현 PR 이 함께 고칠 문서다.

| 문서 | 고칠 것 | PR |
| --- | --- | --- |
| [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) | `decision_feedback_event` 절에 카드 사건의 칸과 보관 정리 제외 | PR1 |
| [ADR-20261007 / decision-feedback](../../../../backend/docs/adr/ADR-20261007-decision-feedback.md) | 보관 규칙에 카드 사건 예외의 개정 줄 | PR1 |
| [먼저 살펴보기 흐름](../proactive/flow.md) 의 "보관과 삭제" | 같은 예외 한 줄 | PR1 |
| [`contracts/control-plane/`](../../../../contracts/control-plane/openapi.yaml) | 위 두 새 경로 | PR1 |
| [서비스 개념 설계](../../agent/service-concepts/design.md) | REQ12 줄과 `follow_up_done` 도구 표에 카드 결과와 이 설계 링크 | PR3 |
| [서비스 개념 설계](../../agent/service-concepts/design.md) | 바깥 글을 대화 전체로 본다는 서술(바로 만들기 판정)을 바로 앞 session 까지 보는 범위로 고친다 | PR4 |
| [서비스 개념 흐름](../../agent/service-concepts/flow.md), [지금 화면과 할 일 흐름](../attention/flow.md) | 끝내기가 바깥 글을 읽은 대화에서 카드를 만든다는 한 줄 | PR3 |
| [MCP 흐름](../../platform/mcp/flow.md) | 할 일 도구 줄의 끝내기 설명 | PR3 |
| [MCP 흐름](../../platform/mcp/flow.md) | 바로 만들기와 끝내기의 바깥 글 범위 | PR4 |
| [플러그인 정책 흐름](../../connectors/connector-policy/flow.md) 의 "흐름 판정 표" | `follow_up_done` 으로 가는 흐름 줄(판정 사용자 승인, 코드 `PER_CALL_APPROVAL`, 판정하는 곳 Control Plane, 테스트) | PR3 |
| 같은 표의 RF-13, RF-14 | RF-14(`follow_up_propose`)에 바깥 글 범위(바로 앞 session 까지)와 요약 경로의 남는 위험을 적는다. RF-13(`memory_remember`)의 "대화에 바깥 도구가 있으면 제안이다" 는 2026-12-04 부터 낡은 서술이라 출처 표시로 고친다 | PR4 |
| [서비스 개념 스펙](../../agent/service-concepts/spec.md) | 바깥 글을 읽은 대화의 할 일을 정한 REQ11, DECISION5 에 이 스펙 DECISION16 을 가리키는 개정 글 | 이 설계 PR(반영함) |
| 이 기능 [`README.md`](README.md), `flow.md` | 상태 줄과 구현한 흐름 | 각 PR, 마지막 PR 이 `구현됨` |

## 결정

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 카드를 판단 피드백 사건에 두고 보관 정리에서 뺀다 | architecture | 새 ADR 은 필요 없다. 맡길 일 탭 카드가 같은 표에 카드 상태를 두는 선례를 따르고, 새 테이블과 칸이 없다. 되돌릴 때는 enum 값을 남기거나 카드 줄을 먼저 지운다(위 "카드 저장"). 보관 예외는 [ADR-20261007 / decision-feedback](../../../../backend/docs/adr/ADR-20261007-decision-feedback.md) 의 개정 줄로 남긴다 | `backend/docs/data-schema.md` 의 `decision_feedback_event` |
| 바깥 글을 읽은 대화의 끝내기를 카드로 받는다 | domain-policy | 필요 없음. 스펙 DECISION1, DECISION2 가 결정을 갖고, 흐름 판정은 read-data-flow ADR 이 정한 대로 판정 표의 줄이 갖는다 | 이 스펙, 플러그인 정책 흐름의 판정 표 |

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 카드의 저장 자리 | `decision_feedback_event` 의 카드 생김(`SURFACED`)과 그대로 둠(`DISMISSED`) 사건 | 작성자 | 새 테이블을 늘리지 않는 저장소 결정(2026-11-01)을 따른다. `follow_up` 에 칸을 더하면 한 할 일에 카드가 여럿(다른 대화, 그대로 둠 뒤 다시 부탁)일 때 앞 카드가 사라진다. `agent_execution` 에 JSON 칸을 두면 실행을 끝낼 때의 저장과 버튼 요청이 같은 줄을 고쳐 덮어쓸 수 있다(rule-68). `execution_event` 는 실행 중 사건이라 실행이 끝난 뒤 사람이 누른 것을 담기 어렵다 |
| DECISION2 | 끝냄 단추의 API | 지금 할 일 끝냄 API 를 그대로 쓴다 | 작성자 | 스펙 DECISION10 이 할 일 화면의 끝냄과 같다고 정했다. 같은 경로면 끝난 시각, 사건, 권한이 갈라지지 않는다 |
| DECISION3 | 카드 상태의 원본 | 저장하지 않고 할 일 상태와 그대로 둠 사건으로 읽을 때 정한다 | 작성자 | 스펙 DECISION4, DECISION11 이 할 일의 지금 상태를 따르라고 했다. 상태를 따로 적으면 할 일 화면에서 바꿀 때마다 카드 쪽도 고쳐야 한다 |
| DECISION4 | 카드 사건의 보관 | 보관 기간 정리에서 빼고 대화나 사용자를 지울 때만 지운다 | 작성자 | 스펙 DECISION4 의 "계속 남는다" 를 지킨다. 정리하면 누르지 않은 카드가 365일 뒤 사라진다 |
| DECISION5 | 카드 실행의 판정 | 끝내기에만 사람 질문과 바깥 글이 모두 있는 루트 실행을 카드로 나눈다. 바깥 글의 범위는 기억 판정과 같은 꼴(답장 조건 포함)로 바꾸되 바로 앞 session 까지 보고, 도구 목록은 할 일 목록을 그대로 쓴다 | 사용자 2026-12-09(범위는 스펙 DECISION16, 나누는 방법은 작성자) | 범위는 스펙 DECISION16 이다. 카드 실행은 할 일 상태를 바꾸지 않으므로 바깥 글 판정의 뜻이 그대로다. 시작 시각과 답장 조건을 한 곳에 두어 기억과 할 일의 범위가 다시 어긋나지 않게 한다 |
| DECISION6 | 카드를 만든 도구 결과의 오류 표시 | 오류가 아닌 결과(`confirm`, `confirm_exists`) | 작성자 | 도구는 할 일을 다 했다. 오류로 두면 모델이 실패로 읽고 다시 부르거나 다른 길을 찾는다. 끝내지 않았다는 것은 결과 글이 알린다 |
| DECISION7 | 누른 뒤 끝났는지 읽는 도구 | `work_tree_list` 를 완료 열과 제목으로 부른다 | 작성자 | 스펙 DECISION14 가 작업 보드의 완료 열을 보라고 했다. 이 도구가 끝난 할 일을 주는 지금 길이다. 카드가 있는 대화는 이미 바깥 글을 읽어 이 도구가 판정을 바꾸지 않는다. 안내는 카드 결과와 도구 설명에만 둔다. 모든 루트 실행의 작업 보드 구역 안내에 넣으면 바깥 글을 읽지 않은 대화에서도 모델이 이 도구를 불러 그 대화가 바깥 글을 읽은 대화가 되고, 작업 트리 묶음 문항(`noTools`)도 깨진다 |
| DECISION8 | PR 순서 | 저장과 API, 화면, 도구 연결, 바깥 글 범위의 넷 | 작성자 | backend 다음 web 이 저장소 기본이다. 도구 연결을 화면 뒤에 두어 화면 없이 카드만 생기는 배포 틈을 없앤다. 바깥 글 범위는 카드와 상관없이 바로 만들기와 끝내기의 안전 판정을 바꾸는 관심사라 따로 두어 리뷰와 되돌리기를 쉽게 한다. PR3 과 PR4 는 어느 쪽이 먼저 나가도 판정이 약해지지 않는다 |
| DECISION9 | 숨은 답의 카드 자리 | `ASK` 카드만 대화 맨 아래, 나머지는 답이 보일 때만 | 작성자 | 지금 할 일 제안 카드와 확인할 카드의 규칙(chat-flow-only DECISION4)과 같다. 지울 수 없는 기본 대화에 끝난 카드가 쌓이지 않는다. 스펙 REQ11 은 할 일 화면에 카드를 더하지 않는다는 뜻이고 대화 안의 자리는 이 규칙이 정한다 |

## PR 나눔

| 번호 | 이름 | 맡는 요구사항 | 앞 PR |
| --- | --- | --- | --- |
| 1 | 카드 저장과 API | REQ2, REQ4, REQ5, REQ10, REQ11 | - |
| 2 | 대화의 확인 카드 화면 | REQ1, REQ2, REQ4, REQ5, REQ11 | 1 |
| 3 | 끝내기 도구의 카드 연결 | REQ1, REQ3, REQ6, REQ7, REQ9, REQ10, REQ12 | 1, 2 |
| 4 | 할 일 판정의 바깥 글 범위 | REQ8 | - |
