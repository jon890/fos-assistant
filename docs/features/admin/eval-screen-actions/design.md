# 평가 문항이 화면 단추를 누르기 기술 설계

[스펙](spec.md) 의 요구를 평가 실행기(`quality`)와 각 기능의 서버 동작에 어떻게 나눠 넣는지 정한다.
묶음 파일의 형식과 평가 한 번의 흐름은 [에이전트 품질 설계](../agent-quality/design.md) 의 "PR2a: 평가 사용자로 묶음 문항 돌리기" 가 갖는다. 이 문서는 거기에 더하는 것만 적는다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 묶음 문항의 차례에 `actions` 칸을 더한다. 동작마다 `when`(`before`, `during`, 기본 `after`)을 두고, 실행기(`EvalRunner.converse`)가 차례를 보내기 전과, 차례 도중 비서가 브라우저를 쥔 뒤(`during`, `browser-takeover` 만), 차례가 끝나거나 사람의 답을 기다리며 멈춘 뒤에 동작을 돌린다. 동작 뒤에는 이어지는 실행이 같은 조건에 이르기를 기다린다. `actions` 가 없는 차례는 지금 길 그대로다 |
| REQ2 | 동작마다 화면 단추의 컨트롤러가 부르는 서비스를 평가 사용자의 `CurrentUser` 로 부른다. 아래 "동작 표" 가 단추와 서비스를 짝짓는다. 예외는 실행하지 못한 승인을 만드는 준비 동작 하나이고 단추가 아니다(DECISION2) |
| REQ3 | 동작마다 대상을 하나로 정하지 못하거나 서비스가 거절하면 문항을 `FAILED`, 까닭 `ACTION_FAILED` 로 끝낸다. 묶음 오류 수에 센다(`EvalJudge.isError`) |
| REQ4 | 문항 `expect` 에 동작 결과 칸을 더한다. 판정은 지금처럼 규칙 미달 코드와 대상을 `failures` 에 적는다 |
| REQ5 | 문항이 동작으로 만든 것을 `result_json` 의 그 문항 줄에 먼저 적고, 판정 직후의 비우기와 다시 비우기가 그 기록으로 되돌린다. 아래 "비우기" |
| REQ6 | `worktree` 에 다시 시도 서비스와 API 를 둔다. 웹의 다시 시도 글, 답장 대상, 대기 말풍선 판단을 서버로 옮기고 화면과 평가가 같은 서비스를 부른다. 아래 "다시 시도" |
| REQ7 | PR 마다 범위 표의 기능 묶음에 동작 문항을 더하고, 그 기능 README 의 사람 확인 줄을 묶음 확인으로 고친다. 아래 "기능 묶음과 README" |

## 책임과 경계

| 모듈 | 맡는 것 |
| --- | --- |
| `quality` | 차례 동작의 읽기와 검사(`EvalBundles`), 동작 실행과 대상 고르기(새 `EvalActions`. `quality.application` 이 클래스 상한(rule-75)에 닿아 하위 기능 `quality.screenaction` 에 둔다), 동작 뒤 기다림(`EvalRunner`, `TurnDriver`), 동작 결과 판정(`EvalJudge`), 만든 것의 기록과 비우기(`EvalCleaner`) |
| `connector.approval` | 실행하지 못한 승인 준비(새 메서드 하나, DECISION2). 닫기는 지금 확인 API 의 서비스(`ConnectorActionService.acknowledge`) 그대로. 다시 시도가 쓸 수 있게 확인을 상태 갱신과 커밋 뒤 신호로 나눈다 |
| `chat.nextturn` | 대기 글 넣기(`PendingMessageService.enqueue`)를 줄에 더하기와 커밋 뒤 알림, turn 열기로 나눈다. 지금 부르는 쪽의 동작은 같다 |
| `memory.taskknowledge` | 문항 준비 전용 개인 요령 만들기(새 메서드 하나, DECISION10) |
| `worktree` | 다시 시도 서비스(새 `ApprovalRetries`)와 API. 작업 트리에서 그 줄의 다시 시도 대상을 찾고, 글과 답장 대상을 만들고, 보내거나 대기 줄에 넣은 뒤 그 줄을 닫는다 |
| `web` | 대화 카드와 보드 카드의 "다시 시도" 가 서버 API 하나를 부른다. 글 만들기(`retryText`)와 답장 대상 찾기는 지운다 |
| 그 밖의 기능 | 바뀌지 않는다. 평가 실행기는 이미 있는 서비스를 부르기만 한다 |

`quality` 는 층 순서에서 `followup`, `memory`, `browser`, `connector`, `worktree`, `workspace` 위라 모두 부를 수 있다. 다시 시도는 작업 트리(`worktree`), 승인 줄(`connector`), 보내기와 대기 줄(`chat`)을 함께 쓰므로 그 셋 가운데 가장 위인 `worktree` 에 둔다. `connector` 의 컨트롤러는 `worktree` 를 부를 수 없어 API 도 `worktree.presentation` 이 갖는다.

## 인터페이스와 데이터

### 차례 동작

`EvalTurn` 에 `actions[]` 를 더한다. 동작 하나는 `{"type": ..., "when": "before"|"during"|"after", ...}` 이고 칸은 종류마다 다르다. 묶음을 읽을 때 종류와 칸을 검사하고 틀리면 지금처럼 기동을 멈춘다(`EvalBundlesTest` 가 CI 에서 먼저 막는다). 한 차례에 동작을 여럿 적으면 적은 순서로 돈다.

| 종류 | 화면 단추 | 부르는 서비스 | 대상 고르기 | PR |
| --- | --- | --- | --- | --- |
| `follow-up-confirm` | 할 일 끝내기 확인 카드의 "끝냄"(`press: done`), "끝내지 않기"(`press: keep`) | `done` 은 할 일 끝냄(`FollowUpService.done`, 카드 설계 DECISION2 대로 할 일 화면의 끝냄과 같은 길), `keep` 은 `FollowUpConfirmCards.keep` | 그 대화의 확인 카드 목록(`GET .../follow-up-confirms` 의 서비스)에서 `keep` 은 상태 `ASK` 인 카드, `done` 은 상태 `ASK` 나 `KEPT` 인 카드가 하나일 때(끝내지 않기 뒤 먼저 끝내는 확인이 같은 서비스를 쓴다). 할 일 번호와 답 실행 번호(`answerExecutionId`)는 그 카드에서 읽는다 | 1 |
| `ask-answer` | 맡긴 일의 질문 카드에서 선택지 고르기 | `DelegatedAskAnswers.answer` | 그 대화의 열린 질문 카드가 하나이고 그 카드의 질문이 하나일 때. 일 번호와 질문 번호는 지금 `EvalCards.openQuestions` 가 읽는 일 카드에서 읽는다. 고를 답은 `pick`(`recommended`, `notRecommended`, 1부터 센 번호) 이나 `text`(직접 쓸 답) 하나 | 1 |
| `approval-unexecuted` | 없음. 준비 동작이다(DECISION2) | `ConnectorActionService` 의 새 준비 메서드 | 그 차례가 만든 `PENDING` 승인 줄이 하나일 때 | 1 |
| `approval-close` | 실행하지 못한 승인의 "닫기" | `ConnectorActionService.acknowledge` | 그 대화의 실행하지 못한 승인 가운데 확인하지 않은 줄이 하나일 때 | 1 |
| `approval-retry` | 실행하지 못한 승인의 "다시 시도" | `ApprovalRetries.retry`(아래 "다시 시도") | `approval-close` 와 같다 | 3 |
| `workspace-import` | 작업 폴더의 "내 파일로 가져오기" | `WorkspaceImportService.importFile` | 작업 폴더 맨 위에서 문항이 적은 `name` 의 파일이 하나일 때. 문항 글이 그 이름으로 맨 위에 만들라고 적는다 | 2 |
| `task-knowledge-review` | 기억 화면 정리 후보의 "보관"(`action: archive`), "합치기"(`action: merge`, `content` 는 합친 본문) | `PersonalTaskKnowledgeReviews.review` | 문항 준비가 넣은 개인 요령 가운데 정리 후보 목록(`TaskKnowledgeCleanup.personalCandidates`)에 든 것. 동작은 `item`(준비의 몇 번째 요령인지)으로 대상을 적고, 합치기는 `target` 도 적는다. 둘 다 후보여야 한다(DECISION12). `expectedRevision` 과 `targetRevision` 은 동작 직전에 그 요령을 다시 읽어 채운다 | 2 |
| `browser-takeover` | 띠의 "직접 할게요" | `BrowserHandovers.takeOver`(origin 은 문항 대화의 공개 번호) | 대상 없음. `when: during` 으로 적어 차례 도중 비서가 브라우저를 쥔 뒤에 누른다(DECISION14). 차례 앞에서 가져오면 새 일은 사람 차지만 만나 카드 없이 기다리므로 멈춤과 이어 가기를 볼 수 없다 | 2 |
| `browser-give-back` | 띠와 멈춘 일 카드의 "돌려주기" | `BrowserHandovers.giveBack` | 대상 없음 | 2 |
| `handoff-finish` | 띠의 "다 했어요" | `BrowserGiveBackResumer.finish`(`POST /api/v1/handoffs/{handoffId}/finish` 와 같은 서비스) | 평가 사용자의 열린 넘기기 카드 가운데 그 대화의 부탁 카드(`HUMAN_STEP`)가 하나일 때. 로그인 카드(`LOGIN`)는 띠가 "다 했어요" 를 주지 않으므로 고르지 않는다 | 2 |

지금 차례 칸의 `card`(승인 카드 승인과 거절), `plan`(계획 카드 시작), `delegatedAsk.answer`(질문 카드에 라벨로 답하기)는 그대로 둔다. 새 문항은 `ask-answer` 를 쓰고, 옛 `delegatedAsk.answer` 는 같은 서비스를 부르는 같은 동작이라 옮기지 않는다.

**"다 했어요" 는 서버가 처리한다.** 띠의 "다 했어요" 는 `POST /api/v1/handoffs/{handoffId}/finish` 이고 카드를 닫은 뒤 이어 갈 글도 서버가 넣는다([브라우저 잠금 설계](../../browser/browser-lock/design.md) DECISION23). 그래서 스펙 DECISION14 의 "화면에서만 처리되면 다시 묻는다" 에 걸리지 않는다. 부탁 카드는 비서의 화면 조작(`browser_page_act`)이 전송처럼 사람만 할 단추 앞에서 멈출 때 생긴다(넘기기 종류 `HUMAN_STEP`). 비밀번호 칸은 카드 없이 거절되어 부탁 카드가 생기지 않는다(`McpBrowserActPlan`). 그래서 문항은 아래 순서다(DECISION6).

1. 첫 차례: 공개 양식 연습 페이지(예: httpbin 의 주문 양식)를 열어 칸 하나를 채우고 전송 단계를 한 번의 화면 조작으로 사용자에게 넘기라고 부탁한다. 비서가 단추를 누르지 않게 적는다. 화면 조작 승인 카드는 지금 `card: approve` 로 승인한다.
2. 승인한 조작이 전송 단추 앞에서 멈추고 부탁 카드가 열린다. 승인 카드를 누른 뒤의 기다림도 사람의 답을 기다리는 멈춤을 끝남으로 보므로, 실행기는 그 멈춤에서 `handoff-finish` 를 누른다. 사람은 전송하지 않는다.
3. 판정은 카드가 닫혔는지(`handoffClosed`)와 닫은 뒤 비서가 이어 간 실행이 있는지(`afterActionToolsSucceeded`)다.

### 동작하는 때와 기다림

> 개정(2026-12-10, 사용자 결정): 브라우저 가져오기를 다음 차례 앞이 아니라 차례 도중(`when: during`)에 누른다. 차례 앞에서 가져오면 비서의 새 일이 카드 없이 기다리기만 해 멈춤과 이어 가기를 볼 수 없다. 근거는 아래 DECISION14 다.

1. `when: before` 동작을 그 차례를 보내기 전에 돌린다. 앞 차례의 기다림이 끝난 뒤다.
1. `when: during` 동작은 차례를 보낸 뒤, 그 차례가 끝나기 전에 이 문항 대화의 비서 일이 평가 사용자의 브라우저 차례를 쥐면 돌린다. 확인, 사람 차지 적기, 그 일을 맡아 두기는 사용자 잠금과 차례 줄의 잠금 하나 안에서 한다(`BrowserHandovers.takeOverWork`). 그래서 확인한 뒤 그 일이 끝나 다른 대화가 차례를 받는 틈이 없다. 차례 줄은 잠금 밖에서 읽은 사람 차지가 잠금을 기다리는 사이 바뀌었으면 잠금 안에서 마지막 판정(사람 차지)을 따른다(`BrowserTurnRefresh.latest`). 사람이 직접 가져오는 화면 흐름에도 걸리지만 차례를 덜 주는 쪽으로만 바뀐다. 사람 차지가 거절되면(승인한 실행이 도는 중) 줄을 바꾸지 않고 차례 도중 동작 실패다. 사람 차지는 대화마다 한 번 `made` 에 적어, 문항이 새 대화에서 다시 가져와도 비우기가 마지막 차지를 돌려준다. 같은 평가 사용자의 다른 대화(함께 도는 배포 뒤 확인 등)의 일이 쥐었으면 가져오지 않고 다음 확인에 다시 본다. 받을 열쇠를 기다리는 맡아 둔 자리는 쥔 일로 보지 않는다. 지금은 `browser-takeover` 만 쓸 수 있고 예약 차례에는 쓸 수 없다(묶음 검사가 막는다). 차례가 끝날 때까지 비서가 브라우저를 쥐지 않으면 "n번째 차례 도중 동작 browser-takeover: 차례가 끝날 때까지 이 대화의 비서 일이 브라우저를 쥐지 않았어요" 로 `ACTION_FAILED` 다. 가져온 뒤 비서의 다음 브라우저 청하기가 "사람이 가져감" 으로 멈추고 이어 갈 카드를 남기며, 그 멈춤이 이 차례의 끝남 조건이 된다(DECISION14).
2. 차례를 보내고, 지금 끝남 조건에 "사람의 답을 기다리며 멈춤" 을 더해 기다린다. 멈춤은 그 대화에 열린 질문 카드가 있거나(`EvalCards.waiting`), 그 대화의 열린 넘기기 카드(사람이 쥐어 멈춘 카드, 부탁 카드)가 있는 것이다. 지금 질문 카드 기다림은 `delegatedAsk` 를 적은 차례에만 켜지는데, `actions` 에 사람 답을 받는 동작(`ask-answer`, `browser-give-back`, `handoff-finish`)이 있는 차례도 켠다. `approval-unexecuted` 가 있는 차례는 승인 카드가 열린 채 끝나므로 승인 카드 기다림(`EvalCards.waitingApproval`)도 켠다. 같은 조건으로 비우기의 맡긴 일 멈추기(`EvalRunner` 의 `stopWork`, `EvalCards.stopOpenWork`)도 켠다. 켜지 않으면 답한 뒤 이어 가던 하위 작업이 비운 뒤에도 돈다.
3. `when: after` 동작을 적은 순서로 돌린다. 동작마다 그 뒤 새 루트 실행이 생기기를 `CARD_FOLLOW_UP_GRACE`(10초) 동안 기다리고, 생겼든 아니든 지금 끝남 조건을 문항 상한 안에서 기다린다. 승인 카드를 누른 뒤의 지금 기다림과 같다.
4. 다음 차례로 간다.

동작 뒤 판정할 실행은 그 동작 뒤에 열린 루트 실행이다. `expect.afterActionToolsSucceeded` 는 마지막 동작 뒤에 열린 루트 실행 트리의 도구만 본다(지금 `lastTurnToolsSucceeded` 와 같은 모양). 돌려준 뒤 멈춘 일이 이어 가는지는 이 칸으로 본다.

### 실행하지 못한 승인 준비(DECISION2)

평가 사용자가 평소 사용자처럼 실행하지 못한 승인을 만드는 길은 승인 카드가 떠 있는 동안 연결을 다시 연결하는 것 하나다. 다시 연결하면 평가 비서의 profile 에 플러그인을 다시 설치하고, 설치 방식에 따라 재시작 전까지 그 도구가 꺼진다. 그러면 다시 시도 뒤 새 카드를 볼 수 없고 함께 도는 배포 뒤 확인과 시나리오가 그 도구를 잃는다. 그래서 사용자 결정(2026-12-10)으로 아래처럼 만든다.

1. 문항의 앞 차례에서 비서가 승인이 필요한 도구를 정상 길로 불러 `PENDING` 승인 카드를 띄운다. 예약 작업 지우기(`task_delete`)를 쓴다. 앞 차례에서 예약 작업을 만들고 다음 차례에서 지워 달라고 한다(지금 `infer-and-continue` 묶음의 카드 문항과 같은 길). 평가 사용자에게 붙은 커리어 쓰기 도구는 쓰지 않는다. 그 도구는 GitHub 연결이나 원티드 로그인이 먼저 필요해 승인 카드 전에 연결 카드로 멈춘다.
2. 그 차례의 `approval-unexecuted` 동작이 그 줄 하나를 `REJECTED`, 까닭 `not_executable` 로 닫는다. `ConnectorActionService` 에 새 공개 메서드를 두고, 두 승인 길(플러그인 줄의 `ConnectorActionApproval.beginApproval`, Control Plane 줄의 `ControlPlaneApprovals.begin`)과 같은 잠금 순서(사용자 행, 승인 줄)로 `PENDING` 을 확인하고 `refuse`, 저장, 닫힘 신호를 낸다. 승인 기록(`workLogs.recordApproved`)과 판단 피드백(`feedback.record`)은 남기지 않는다. 화면 길은 승인을 누른 사람의 판단으로 `APPROVED` 피드백을 남기지만, 준비 동작은 사람이 누른 것이 아니라 평가 사용자의 판단 피드백 통계를 흐리지 않게 뺀다. 대화에는 실행하지 못했을 때의 알림 줄("...지금은 실행할 수 없어 취소했어요. 외부 서비스 연결에서 연결을 확인해 주세요")이 남는다. 이 메서드는 평가 실행기만 부르고, 주석과 이 설계가 그 사실을 적는다.

**이 상태는 운영에서 Control Plane 줄에 생기지 않는다.** Control Plane 줄의 승인(`ControlPlaneApprovals.begin`)은 하위 작업을 그만둔 경우 말고는 실행하지 못함으로 닫지 않는다. 그래도 작업 트리, 닫기, 다시 시도는 줄의 도구를 가리지 않고 상태와 까닭 코드로만 판정하므로, 이 문항이 보는 동작은 플러그인 줄과 같다. 알림 줄이 연결 확인을 안내해 비서가 다시 부르는 대신 연결을 안내할 수 있다. 그때는 `newApprovalCard` 미달로 보이고, 다시 시도 글이 그 도구를 다시 부르라고 분명히 하는지를 PR3 의 배포 뒤 묶음 실행에서 본다. 그래도 흔들리면 그 문항의 기대를 "다시 시도 글이 대화에 갔고 승인 줄이 닫혔는지" 로 낮추고, 새 카드가 생기는 것은 `ApprovalRetriesTest` 와 작업 트리의 지금 테스트에 맡긴다.
3. 그 뒤의 `approval-close`, `approval-retry` 는 화면 단추와 같은 서비스다.

**시스템이 실행하지 못하는 순간은 평가에서 보지 않는다.** 정책 막음, 실행 불가, 가려진 인자, 연결 바뀜으로 닫히는 길은 지금 `ConnectorActionApproval` 과 `ConnectorActionLifecycle` 의 자동 테스트가 지킨다. 평가 문항은 그 뒤 사람이 누르는 "닫기" 와 "다시 시도" 를 본다.

### 다시 시도

새 API `POST /api/v1/work-tree/approvals/{actionId}/retry`, 본문 `{"conversationId": "<대화 공개 번호>"}` 다. 응답은 `{"pendingId": <넣은 대기 글 번호>, "action": <닫은 승인 줄>}` 이다. 계약(`contracts/control-plane/openapi.yaml`)과 변경 기록(`contracts/changes/`)을 PR3 이 먼저 고친다.

`worktree.application.ApprovalRetries.retry(user, actionId, conversationId)` 가 지금 웹(`use-approval-retry.ts`)이 하는 일을 그대로 한다(DECISION13).

1. 대화가 요청자의 쓸 수 있는 대화인지 본다. 아니면 지금 대화 경로와 같은 404 다.
2. 한 트랜잭션에서 사용자 행, 그 승인 줄 순서로 잠근다(두 승인 길과 같은 순서, 남의 줄이면 404). 잠근 뒤 작업 트리(`WorkTreeService.of`)에서 그 줄이 든 작업과 단계, `retry` 를 찾는다. 없거나 `retry` 가 거짓이면 새 오류 코드 `CONNECTOR_ACTION_NOT_RETRYABLE`(409)이고 화면은 지금 글 "이 승인은 지금 다시 시도할 수 없어요. 닫기를 눌러 주세요." 를 보인다. 두 번 누른 요청은 앞 요청이 커밋할 때까지 잠금에서 기다린 뒤 확인된 줄을 보고 409 다. 대기 줄의 대화 줄 잠금(`PendingMessageStore.change`)은 그 뒤에 잡는다. 대화 줄을 먼저 잡고 승인 줄을 잡는 길이 있는지 PR3 이 확인하고, 있으면 순서를 맞춘다. 개정 2026-12-10(PR3 구현): 사용자 행은 잠그지 않고 승인 줄 다음 대화 줄만 잠근다. 모델 바꾸기가 대화 줄 다음 사용자 행을 잠가 사용자 행까지 잡으면 서로 기다릴 수 있고, 같은 줄의 중복은 승인 줄 잠금과 조건부 확인이 막는다. 대화 줄은 지운 대화와 남의 대화를 SQL 조건으로 제외하는 잠금 조회(`ConversationAccess.requireOwnActiveForUpdate`)로 잡아, 작업 트리를 읽은 뒤 지워진 대화에는 글도 확인도 남기지 않는다(404). 대화 줄을 먼저 잡고 승인 줄을 잡는 길은 지운 대화만 다루는 정리(`ConversationPurgeWriter`)뿐이다.
3. 글을 만든다. 웹 `retryText` 의 세 모양(승인 작업, 열린 맡긴 일, 끝난 맡긴 일)과 가려진 글의 덧붙임, `actionDisplayTitle` 과 승인 카드 위쪽 첫 인자(`approvalArgs` 의 `core` 규칙)를 서버로 옮긴다. 인자는 화면이 받는 것과 같은 가린 인자(`ConnectorActionView` 의 인자)에서 고른다. 저장된 원래 인자를 쓰면 화면에서 가린 값이 사람 글로 모델에 간다. 승인 줄이 그 대화에 없으면 지금처럼 작업 트리의 이름만 쓴다. 웹의 `labelIdentity`(이름이 없을 때 기본 이름)와 `itemTitle` 도 옮긴다. 작업 트리 응답이 같은 값을 주므로 서버에서는 그 응답 칸을 쓴다.
4. 답장 대상을 정한다. 작업의 대화 자리가 이 대화의 답이면 그 실행의 답 메시지(실행 번호로 그 대화의 답 메시지를 찾는 지금 조회)가 대상이고, 아니면 답장 없이 보낸다.
5. 같은 트랜잭션에서 글을 대기 줄에 더하고 그 승인 줄을 확인한다. 지금 `PendingMessageService.enqueue` 는 줄에 더한 뒤 같은 메서드 안에서 화면 알림(`hub.publish`)과 다음 turn 열기(`dispatcher.tryNext`)까지 하므로, 바깥 트랜잭션 안에서 부르면 커밋 전에 turn 이 열린다. 그래서 `enqueue` 를 둘로 나눈다. 줄에 더하는 부분(대화 확인, 답장 대상 검사, `pendingMessages.change`)은 부르는 쪽 트랜잭션에 참여하는 메서드로, 알림과 판단 시작과 turn 열기는 커밋 뒤에 부르는 메서드로 둔다. 지금 `enqueue` 는 두 메서드를 차례로 부르는 것으로 바꿔 동작이 같다. 확인도 같다. `ConnectorActionService.acknowledge` 는 안에서 닫힘 신호(`signals.publish`)를 내므로, 상태 확인과 조건부 갱신만 하는 부분을 트랜잭션 안에서 부르고 신호는 커밋 뒤에 낸다. 둘 중 하나가 실패하면 함께 되돌려 글도 가지 않고 줄도 남는다.
6. 커밋한 뒤 대기 줄의 커밋 뒤 메서드(화면 알림, 다음 turn 열기 `NextTurnDispatcher.tryNext`)와 승인 줄의 닫힘 신호를 부른다. 돌려주기가 글을 넣는 길(`BrowserGiveBackResumer.send`)처럼 도는 turn 이 있으면 그 turn 이 끝난 뒤 대기 줄이 가져간다. 커밋 뒤 단계가 실패해도 글은 대기 줄에 남아 다음 turn 이 가져가므로 오류로 올리지 않는다.

**쉬는 대화에서도 대기 줄로 보낸다.** 웹은 쉬는 대화의 답장을 보통 보내기(`send` 와 `cardAnswer`)로 보내고, 서버는 늘 대기 줄로 보낸다. `ChatService.send` 는 turn 이 끝날 때까지 돌아오지 않고 답장 대상을 받지 않아 쓰지 않는다. 사람에게 보이는 글과 인용 상자, 보내는 대화는 같다(스펙 DECISION13). 다만 대기 줄 길의 답장은 모델 입력이 "이 메시지 안의 질문에 한 답" 묶음(`ReplyInput` 의 `partReplies`)으로 만들어져 보통 보내기(`wholeSection`)와 문구가 다르다. 이 차이는 받아들인다. 다시 시도 글은 질문 카드의 답이 아니라 "다시 해 줘" 요청이라 두 문구 모두 비서가 같은 도구를 다시 부르게 하는 데 충분하다. `ApprovalRetriesTest` 는 사람 글과 인용 상자가 웹과 같은지 본다.

대기 줄에 넣다 거절되면(줄이 가득 참 `PENDING_QUEUE_FULL`, 쓸 수 없는 대화) 그 오류 코드를 그대로 돌려준다. 화면은 `CONNECTOR_ACTION_NOT_RETRYABLE` 이 아닌 실패를 지금 글 "다시 해 달라는 글을 보내지 못했어요. 잠시 뒤 다시 눌러 주세요." 로 보인다.

웹(PR4)은 대화 카드와, 보드에서 `/?retry=` 로 들어온 기본 대화가 모두 이 API 를 부른다. 보드에서 기본 대화로 옮겨 가는 길은 바꾸지 않는다. 응답 뒤 화면은 대기 줄과 대화를 다시 읽어, 돌려주기 뒤 서버가 연 turn 을 그리는 지금 길로 답을 받는다. 웹의 `retryText` 와 답장 대상 찾기는 지우고, 글 모양 node 테스트는 서버 단위 테스트로 옮긴다.

### 동작 결과 판정

`EvalExpect` 에 아래 칸을 더한다. 모두 선택이고, 다르면 `failures` 에 고정 코드와 실제 값을 적는다.

| 칸 | 보는 것 | PR |
| --- | --- | --- |
| `followUpConfirm` | 그 대화 확인 카드의 상태(`DONE`, `KEPT`, `ASK` 등 카드 설계의 상태 표 값). 먼저 끝낸 할 일의 카드가 "끝남" 인지도 이 칸이다 | 1 |
| `askResumed` | 질문 카드에 답이 들어가고, 같은 일(같은 `workId`)의 하위 작업이 다시 돌아 끝났으며, 새 일을 맡기지 않았는지 | 1 |
| `approvalAcknowledged` | 동작의 대상 승인 줄이 확인됐는지 | 1 |
| `newApprovalCard` | 다시 시도 뒤 그 대화에 다시 시도한 줄과 같은 도구의 새 승인 줄이 생겼는지(개정 2026-12-10, 다른 도구의 카드로 통과하지 않게) | 3 |
| `importedFile` | 가져온 항목이 내 파일에 있고 출처가 "작업 폴더에서 가져옴" 인지 | 2 |
| `taskKnowledge` | 준비한 요령이 보관됐는지(`archived`), 합쳐져 하나가 됐고 본문에 합친 글이 있는지(`merged`) | 2 |
| `browserOwner` | 판정 때 브라우저의 주인(`HUMAN`, `NONE`) | 2 |
| `handoffClosed` | 동작한 부탁 카드가 닫혔는지 | 2 |
| `afterActionToolsSucceeded` | 위 "동작하는 때와 기다림" | 2 |

### 문항 준비

`setup` 에 `taskKnowledge[]` 를 더한다(스펙 DECISION3). 항목은 `{site, section, title, content}` 이고, 실행기가 문항 앞에 평가 사용자의 개인 요령을 만든다. 문서 열쇠는 `<site>--<section>` 이다(`TaskKnowledge.siteOf` 가 이 모양에서 사이트를 읽는다). 만든 직후 요령 번호를 문항 줄의 `made` 에 적는다. 열쇠는 저장 칸 길이(`TaskKnowledge.DOCUMENT_KEY_MAX`, 128자)를 넘을 수 없고 묶음 검사가 막는다.

**준비는 비서의 쓰기 도구 길(`TaskKnowledge.write`)을 쓰지 않는다.** 그 길은 만든 요령마다 되돌리기용 기록(`MemoryCapture`)을 남기는데 그 기록의 실행 번호가 비어 있을 수 없고, 준비는 첫 차례 앞이라 실행이 없다. 그래서 `TaskKnowledge` 에 준비 전용 메서드를 하나 둔다. 쓰기 도구 길과 같은 검사(비밀값 막기, 쓰기 잠금, 같은 열쇠가 있으면 만들지 않음)를 지나 요령을 만들고 되돌리기 기록은 남기지 않는다. 평가 사용자 자기 요령만 만들고 권한 판정을 건너뛰지 않으므로 평가만의 허락이 생기지 않는다. 메서드는 평가 표시(`app_user.evaluation`)가 없는 사용자를 `FORBIDDEN` 으로 거절한다(DECISION15). 되돌리기 기록 없는 쓰기가 사람 계정에 생기지 않게 하려는 것이다. 이 메서드는 평가 실행기만 부르고 주석이 그 사실을 적는다. 되돌리기 기록이 없으므로 비우기가 지우는 요령을 기억 되돌리기가 다시 건드리지 않는다. 같은 열쇠가 이미 있으면 준비는 `ACTION_FAILED` 이고 그 요령은 문항이 만든 것이 아니라 지우지 않는다.

같은 사이트의 개인 요령이 설정 `overlap-limit`(지금 3)보다 많아야 정리 후보가 된다(`TaskKnowledgeCleanup.personalCandidates`). 시간에 기대지 않는 조건이다. 스펙 DECISION3 은 "둘" 이라고 적었지만 둘로는 후보가 되지 않으므로, 문항은 평가 사용자의 다른 요령과 겹치지 않는 사이트 이름에 넷을 준비한다(아래 DECISION8). 보관이나 합치기로 활성 요령이 셋이 되면 남은 요령은 후보에서 빠지므로, 보관 문항과 합치기 문항을 나눠 각각 넷을 준비한다. 실행기는 준비 뒤 준비한 요령이 모두 후보인지 보고, 아니면 `ACTION_FAILED` 다(설정을 낮춘 환경을 알아보게 한다).

### 저장: `quality_run.result_json`

새 칸은 없다. 문항 줄(`items[]`)에 `made` 를 더한다. 동작이나 준비가 무엇을 만들거나 바꿀 때마다 바로 적는다(지금 `conversationId` 를 시작 때 적는 것과 같다). 값은 `{kind, id}` 목록이고 `kind` 는 `vault-item`(가져온 내 파일), `workspace-path`(문항이 가져올 작업 폴더 파일 이름), `task-knowledge`(준비한 요령), `browser-hold`(사람이 쥔 브라우저)다. `workspace-path` 는 가져오기에 성공했을 때가 아니라 문항이 시작할 때 `workspace-import` 의 `name` 으로 적는다. 까닭 코드에 `ACTION_FAILED` 를 더하고, 실패 문구는 `failures` 에 "n번째 차례 뒤 동작 <종류>: <까닭>" 으로 적는다. `EvalJudge.isError` 는 까닭이 `ACTION_FAILED` 인 줄도 오류로 센다.

### 비우기

지금 비우기 표([에이전트 품질 설계](../agent-quality/design.md) 의 "비우기")에 아래를 더한다. 판정 직후 남긴 카드를 거절하고 이어지는 실행을 기다린 뒤 지우는 순서는 그대로다.

| 만든 것 | 찾는 길 | 되돌리는 길 |
| --- | --- | --- |
| 가져온 내 파일 | `made` 의 `vault-item`. 가져오기가 새로 만든 항목만 만든 직후 적는다. `already` 로 답한 항목은 문항이 만든 것이 아니라 적지 않는다 | 내 파일 지우기 서비스로 지운다 |
| 작업 폴더 파일 | `made` 의 `workspace-path` | 문항 앞과 뒤에 그 이름이 파일일 때만 `WorkspaceService.deleteFile` 로 지운다(없으면 끝난 것). 같은 이름이 폴더면 문항이 만든 것이 아니라 지우지 않고, 문항 앞이면 준비가 `ACTION_FAILED` 다. 확인한 뒤 폴더로 바뀌어도 지우기 도우미에 항목 상한 0 을 주어 안에 항목이 있는 폴더는 지우지 않는다. 그 사이 빈 폴더로 바뀌면 지워질 수 있다. 평가 사용자의 작업 폴더에서 두 동작이 거의 동시에 날 때만 생기고 잃는 내용이 없어 받아들였다(DECISION16). 같은 이름의 내 파일 항목은 찾아 지우지 않는다(문항 전부터 있던 항목일 수 있다) |
| 준비한 개인 요령 | `made` 의 `task-knowledge`. 값은 요령 번호이고 만든 직후 적는다. 같은 열쇠가 이미 있어 만들지 않았으면 적지 않아 원래 요령을 지우지 않는다 | 보관됐든 합쳐졌든 `TaskKnowledge.delete` 로 지운다. 스펙 REQ5 의 "보관한 것은 되살린다" 는 문항 전부터 있던 요령의 것이다. 준비한 요령은 문항이 만든 것이라 되살리지 않고 지워 평가 전 상태로 돌린다. 문항이 대화로 고친 다른 요령은 지금처럼 그 대화의 `memory_capture` 로 되돌린다 |
| 사람이 쥔 브라우저 | `made` 의 `browser-hold` | 그 대화의 열린 넘기기 카드를 지금 규칙대로 이어 가지 않고 놓은 뒤(`StoppedWorkRelease`), `BrowserHandovers.giveBack` 으로 사람 차지를 푼다. 카드를 먼저 놓으므로 돌려주기가 이 문항의 일을 이어 가지 않는다. 대화 비우기가 카드를 놓지 못했으면 사람 차지를 돌려주지 않고 다시 비울 것으로 남긴다 |
| 질문 답으로 남긴 작업 선호 | 그 대화의 `memory_capture` | 지금 기억 되돌리기 그대로 |
| 다시 시도가 보낸 글과 새 승인 카드 | 문항 대화 | 지금 대화 지우기와 남은 카드 거절 그대로 |

다시 비우기(재기동, 다음 시작, 하루 정리)는 `made` 를 읽어 같은 것을 되돌린다. 이미 지웠으면 끝난 것으로 본다.

비우기는 문항이 새로 만들었다고 적은 것만 지운다. 만든 직후 적기 전에 서버가 멈추면 그 하나가 남을 수 있다. 남는 쪽을 고른 것은, 이름이나 열쇠로 찾아 지우면 문항 전부터 있던 것까지 지우기 때문이다. 남은 요령은 다음 준비가 `KEY_EXISTS` 로 실패해 알아본다.

## 실패와 일관성

| 상황 | 처리 |
| --- | --- |
| 동작 대상이 없거나 하나로 정해지지 않음 | `ACTION_FAILED`. 남은 차례를 보내지 않고 비우기로 간다 |
| 서비스가 거절(409, 404, 검증 오류) | `ACTION_FAILED`. 실패 문구에 오류 코드를 적는다 |
| 동작 뒤 기다림이 상한을 넘음 | 지금처럼 `TIMED_OUT` |
| 함께 도는 배포 뒤 확인 | 평가 사용자가 같다. 브라우저를 쥔 동안 확인의 브라우저 호출은 "사람이 쓰는 중" 으로 멈추고, 문항의 돌려주기나 비우기의 돌려주기가 그 일을 이어 가게 한다. 다른 동작은 대화와 `made` 로 대상을 좁혀 확인의 것을 건드리지 않는다 |
| 다시 시도의 대기 글 넣기나 닫기 실패 | 둘을 한 트랜잭션으로 되돌려 글도 가지 않고 줄도 남는다. 사람은 다시 누를 수 있다. 평가에서는 `ACTION_FAILED` 다 |
| 다시 시도의 커밋 뒤 다음 turn 열기 실패 | 글은 대기 줄에 남아 다음 turn 이 가져간다. 돌려주기와 같다 |
| 다시 시도를 두 번 누름 | 둘째 요청은 그 승인 줄의 잠금에서 기다린 뒤, 이미 확인된 줄을 보고 409 다. 글은 한 번만 간다 |
| 준비 메서드와 사람의 승인이 겹침 | 둘 다 사용자 행과 줄을 잠그고 `PENDING` 을 본다. 늦은 쪽은 `CONNECTOR_ACTION_NOT_PENDING` 이다 |
| 배포 순서 | PR1, PR2, PR3 은 서버만 바꾸고 웹은 그대로 돈다. PR4 가 웹을 서버 API 로 옮기기 전까지 웹의 지금 다시 시도가 그대로 쓰인다. PR3 의 API 는 PR4 전에도 평가가 부른다 |

## 검증 전략

| ID | 경계와 환경 |
| --- | --- |
| REQ1 | `EvalRunnerTest` 가 대역으로 `before`, `after` 동작의 순서와 기다림(질문 카드와 넘기기 카드에서 멈춘 뒤 동작), `actions` 가 없는 차례가 지금과 같은지 본다. `EvalBundlesTest` 가 동작 칸 검사와 운영 묶음 읽기를 본다 |
| REQ2 | 동작마다 실행기가 부르는 서비스가 컨트롤러와 같은지 `EvalActionsTest` 단위 테스트가 본다. 다른 사용자의 카드와 파일에 동작하지 못하는 것은 서비스의 지금 통합 테스트가 지킨다 |
| REQ3 | `EvalActionsTest` 가 대상 없음, 둘 이상, 서비스 거절에서 `ACTION_FAILED` 와 실패 문구를 보고, `EvalJudgeTest` 가 그 줄을 오류로 세는지 본다 |
| REQ4 | `EvalJudgeTest` 에 새 기대 칸마다 통과와 미달 사례를 둔다 |
| REQ5 | `EvalCleanerTest` 통합 테스트가 `made` 의 종류마다 지우거나 되돌리는지, 다시 비우기가 같은 일을 하는지, 배포 뒤 확인의 것은 남는지 본다 |
| REQ6 | `ApprovalRetriesTest` 통합 테스트가 세 글 모양과 가려진 글 덧붙임, 답장 대상, 대기 줄 판단, 다시 시도할 수 없는 줄의 409, 남의 줄 404, 확인이 실패하면 대기 글도 되돌려지고 커밋 전에는 turn 이 열리지 않는 것을 본다. 쉬는 대화에서 서버가 보낸 사용자 메시지의 글과 답장 연결(`reply` 칸)이 웹의 보통 보내기로 보낸 것과 같은지도 본다. 웹 node 테스트의 글 사례를 그대로 옮긴다. PR4 는 `approval-card.spec.ts` 브라우저 테스트(데스크톱, 모바일)로 대화 카드와 보드 진입이 서버 API 를 부르고 지금과 같은 글이 가는지 본다 |
| REQ7 | 배포 뒤 코디네이터가 PR 마다 고친 묶음을 `run-eval.ts --bundle <id>` 로 돌려 통과를 기능 완료 증거에 남긴다. README 고침은 리뷰가 본다 |

브라우저 차례의 기다림은 평가에서 뺀다(스펙 DECISION4). 지금 `BrowserTurnSeats` 의 자동 테스트가 지키고, 브라우저 잠금 README 는 PR2 에서 그 테스트를 가리키게 고친다.

## 기능 묶음과 README

각 PR 이 아래 묶음에 문항을 더하고 같은 PR 에서 README 의 남은 사람 확인 줄을 묶음 확인으로 바꾼다(스펙 DECISION7, DECISION14). 묶음 파일의 칸 설명은 [에이전트 품질 설계](../agent-quality/design.md) 의 "묶음 파일" 과 "여러 차례와 승인 카드" 를 같은 PR 에서 고친다.

| PR | 묶음 | 문항 | 고칠 README |
| --- | --- | --- | --- |
| 1 | `follow-up-confirm-card` | 카드의 끝냄, 끝내지 않기, 할 일을 먼저 끝냈을 때 "끝남" | [할 일 끝내기 확인 카드](../../proactive/follow-up-confirm-card/README.md) |
| 1 | `delegated-ask` | 권장 아닌 선택지를 골라 같은 일이 이어지는지 | [맡긴 일의 질문](../../agent/delegated-ask/README.md) |
| 1 | `work-tree` | 실행하지 못한 승인을 "닫기" | 작업 트리 README 의 닫기 부분 |
| 1 | `memory-capture-rules` | 블로그 연결 없이 대화에 붙여 넣은 자기 글의 문체를 위임 대상 에이전트(`{otherAgentName}`)에게 정리하게 하고, 그 에이전트가 질문 카드로 기억할지 물으면 `ask-answer` 로 기억하기를 고르고, 새 대화의 글 초안에 그 문체가 쓰이는지(스펙 DECISION8, 아래 DECISION9) | [기억 저장 규칙](../../memory/memory-capture-rules/README.md) 의 블로그 문체 줄 |
| 2 | `workspace` | 작업 폴더 파일 가져오기 | [작업 폴더](../../agent/workspace/README.md) |
| 2 | `task-knowledge` | 정리 후보가 되는 수의 요령을 준비해 보관하는 문항과 합치는 문항 | [작업 지식](../../memory/task-knowledge/README.md) |
| 2 | `browser-lock` | 한 차례에 여러 페이지를 차례로 여는 일을 부탁하고, 도중에 비서가 브라우저를 쥐면 가져와 멈추는지, 돌려준 뒤 이어 가는지. 따로 부탁 카드의 "다 했어요" | [브라우저 잠금](../../browser/browser-lock/README.md). 차례 기다림은 자동 테스트 확인으로 |
| 3 | `work-tree` | "다시 시도" 뒤 새 승인 카드 | [작업 트리](../../agent/work-tree/README.md) 의 다시 시도 줄 |

## 다른 기능의 규칙 변경

| PR | 고칠 문서 | 고칠 것 |
| --- | --- | --- |
| 3 | [작업 트리 설계](../../agent/work-tree/design.md) 의 "실행하지 못한 승인" 과 DECISION16 | 다시 시도 글과 답장 대상, 대기 판단을 서버가 만든다는 개정 줄. 사용자에게 보이는 글과 대화는 그대로다 |
| 3 | `contracts/control-plane/openapi.yaml`, `contracts/changes/` | 다시 시도 API 와 `CONNECTOR_ACTION_NOT_RETRYABLE` |
| 4 | 작업 트리 README 와 `flow.md` | 웹이 서버 다시 시도를 부르는 흐름 |

## plan 이 볼 항목

설계를 바꾸지 않고 구현 계획을 닫을 때 적을 것이다.

| PR | 항목 |
| --- | --- |
| 2 | 묶음 읽기(`EvalBundles`)가 `setup.taskKnowledge` 의 `section` 형식과 제목, 본문, 구역 이름 길이를 쓰기 도구 검사(`McpTaskKnowledgeWrites`)와 같은 상수로 본다. 상수는 두 벌을 만들지 않고 가져다 쓴다. `site`, `section` 의 비밀값도 막는다 |
| 2 | 준비 전용 메서드는 같은 열쇠의 줄이 어떤 상태(살아 있음, 보관, 지우기 대기)로든 있으면 만들지 않고 실패를 돌려준다. 쓰기 도구 길처럼 보관 줄을 되살리지 않는다 |
| 3 | 대기 글 넣기를 나눌 때 줄에 더하는 메서드는 더한 결과(`PendingMessages`)와 판단 표시를 돌려주고 커밋 뒤 메서드가 그것을 받는다. 이어 하기(`enqueueResume`) 길은 지금 모양을 지키고, 그 기존 테스트가 그대로 통과해야 한다 |
| 3 | `ApprovalRetries.retry` 와 그 컨트롤러에는 `@Transactional` 을 붙이지 않고, 앞 단계(잠금, 대기 줄에 더하기, 확인)를 `TransactionTemplate` 으로 묶는다. 붙이면 커밋 뒤 단계가 커밋 전에 돈다. 검증 전략 REQ6 의 "커밋 전에는 turn 이 열리지 않는다" 테스트가 이 순서를 지킨다 |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 실행하지 못한 승인을 평가가 만드는 길 | 비서가 정상 길로 띄운 승인 카드를 실행기가 준비 동작으로 `not_executable` 로 닫아 두고, "다시 시도" 와 "닫기" 는 화면과 같은 서버 동작으로 누른다. 시스템이 실행하지 못하는 순간은 지금 자동 테스트가 지킨다 | 사용자 2026-12-10 | 평소 사용자의 길은 연결 다시 연결 하나인데, 평가 도중 profile 을 다시 설치해 다시 시도 문항과 함께 도는 확인을 흔든다. 스펙 DECISION2 가 길을 못 찾으면 다시 묻기로 했고 사용자가 권장안을 골랐다 |
| DECISION2 | 준비 동작의 자리 | `connector.approval` 에 승인 시작의 거절과 같은 순서로 닫는 공개 메서드 하나를 두고 평가 실행기만 부른다 | 작성자 | 승인 줄의 잠금 순서와 닫힘 신호는 `connector` 가 갖는다. `quality` 가 저장소로 직접 바꾸면 잠금 순서와 알림 줄이 실제와 달라진다 |
| DECISION3 | 다시 시도 서비스의 자리 | `worktree` 에 서비스와 API 를 둔다 | 작성자 | 작업 트리, 승인 줄, 보내기를 함께 쓰는데 `worktree` 가 그 셋보다 위다. `connector` 에 두면 층 순서를 거스른다 |
| DECISION4 | 동작 실패를 세는 법 | 까닭 `ACTION_FAILED` 로 적고 `failures` 에 어느 동작이 왜 실패했는지 적으며, 오류 수는 까닭 코드로 센다 | 작성자 | 지금 오류 판정은 `failures` 가 빈 실패만 센다. 스펙 REQ3 은 까닭이 보이기를 요구하므로 문구를 남기고 세는 기준을 까닭 코드로 넓힌다 |
| DECISION5 | 동작이 만든 것의 기록 | `result_json` 문항 줄의 `made` 에 만들 때마다 적는다 | 작성자 | 가져온 파일, 준비한 요령, 사람 차지는 대화 번호로 찾을 수 없다. 끊겨도 다시 비우기가 찾도록 대화 번호처럼 먼저 적는다. 새 테이블은 늘리지 않는다 |
| DECISION6 | "다 했어요" 문항의 부탁 카드 | 공개 양식 연습 페이지에서 비서의 화면 조작이 전송 단추 앞에서 멈춘 카드(`HUMAN_STEP`)를 쓰고, 사람은 전송하지 않고 마친다 | 작성자 | 띠의 "다 했어요" 는 비서가 부탁한 차례에만 있다. 로그인이나 결제 없이 부탁 카드를 만드는 길이다. 비밀번호 칸은 카드 없이 거절되어 부탁 카드가 생기지 않는다 |
| DECISION7 | 옛 `delegatedAsk.answer` | 그대로 두고 새 문항은 `ask-answer` 동작을 쓴다 | 작성자 | 같은 서비스를 부르는 같은 동작이라 옮겨도 판정이 바뀌지 않는다. 옮기면 묶음 여럿을 고쳐 리뷰 범위만 커진다 |
| DECISION8 | 정리 후보 문항이 준비할 개인 요령 수 | 같은 사이트에 넷을 준비하고 보관 문항과 합치기 문항을 나눈다. 스펙 DECISION3 의 "둘" 을 같은 PR 에서 "정리 후보가 되는 수" 로 고친다 | 작성자 | 후보 조건은 같은 사이트의 활성 요령이 설정 `overlap-limit`(3)보다 많은 것이라 둘로는 후보가 되지 않는다. 스펙 결정의 뜻(시간에 기대지 않는 같은 사이트 여럿 조건으로 후보를 만든다)은 그대로다 |
| DECISION9 | 블로그 문체 문항의 길 | 네이버 블로그 플러그인을 평가 사용자에게 붙이지 않는다. 위임 대상 에이전트에게 붙여 넣은 글의 문체 정리와 질문 카드로 기억할지 묻기를 부탁한다. 플러그인 스킬의 지시문 자체는 이 문항이 보지 않는다 | 작성자 | 문체 스킬은 네이버 블로그 플러그인 안에 있고 그 연결은 블로그 아이디와 연결 확인이 필요하다. 스펙 DECISION8 은 블로그 연결 없이 하기로 했고, 사람이 겪는 길의 핵심(정리한 문체를 질문 카드로 묻고 기억하기를 고르면 저장해 다음 글에 쓴다)은 이 문항이 지난다 |
| DECISION10 | 작업 지식 준비의 쓰기 길 | `TaskKnowledge` 에 되돌리기 기록 없이 요령을 만드는 준비 전용 메서드를 두고 평가 실행기만 부른다 | 작성자 | 쓰기 도구 길은 되돌리기 기록에 실행 번호가 있어야 하는데 준비는 첫 차례 앞이라 실행이 없다. 가짜 실행을 만들면 실행 기록과 비용 통계가 흐려진다. 검사는 쓰기 도구 길과 같게 해 평가만의 허락이 생기지 않는다 |
| DECISION11 | 다시 시도의 글 넣기와 닫기 | 대기 줄에 더하기와 승인 확인을 한 트랜잭션에서 하고, 화면 알림과 turn 열기와 닫힘 신호는 커밋 뒤에 한다. 이를 위해 대기 글 넣기와 확인을 각각 둘로 나눈다. 쉬는 대화에서도 대기 줄로 보낸다 | 작성자 | 커밋 전에 turn 이 열리면 되돌린 글을 turn 이 찾는다. 보통 보내기는 turn 이 끝날 때까지 돌아오지 않고 답장 대상을 받지 않는다. 대기 줄 길은 사람에게 보이는 글과 인용이 같고 모델 입력 문구만 조금 다르다 |
| DECISION14 | 브라우저 가져오기의 때 | `when: during` 을 더해 차례 도중 비서가 브라우저를 쥔 뒤 가져온다. 처음 설계의 "앞 차례에서 켜고 다음 차례 앞에서 가져온다" 를 바꾼다 | 사용자 2026-12-10 | 차례 앞에서 가져오면 새 일의 브라우저 청하기는 사람 차지(`HUMAN`)만 만나 기다리라는 답을 받고 카드를 남기지 않는다. 카드는 비서가 쥔 차례를 사람이 가져갈 때(`TAKEN`)만 생긴다. 그래서 차례 앞 가져오기로는 멈춤과 돌려준 뒤 이어 가기를 볼 수 없다. `EvalBrowserTakeoverTest` 가 실제 브라우저 차례 서비스로 두 길을 본다 |
| DECISION15 | 작업 지식 준비의 대상 | 준비 전용 메서드가 평가 표시가 없는 사용자를 거절한다 | 작성자 | 호출자를 평가 실행기로 묶는 구조 검사만으로는 사람 계정에 되돌리기 기록 없는 쓰기가 생기는 것을 막지 못한다. 평가만의 허락을 새로 두는 것이 아니라 준비 길을 평가 사용자로 좁히는 것이다 |
| DECISION16 | 작업 폴더 파일 지우기의 경합 | 확인한 뒤 같은 이름이 빈 폴더로 바뀌면 지워질 수 있는 것을 받아들인다. 지우기 도우미 요청 형식은 바꾸지 않고 항목 상한 0 만 준다. 받아들이는 범위는 빈 폴더, 평가 사용자의 작업 폴더뿐이고 내용 있는 폴더는 남는다 | 사용자 2026-12-10 | 실제로 지우는 도우미가 종류를 다시 보게 하려면 비공개 운영 저장소의 도우미 요청 형식을 바꿔야 한다. 빈 폴더는 잃는 내용이 없고 평가 전용 계정에서만 생긴다. `WorkspaceControllerDeleteTest` 가 계약대로 지우는 대역으로 이 범위를 지킨다 |

결정 기록(ADR)은 남기지 않는다. 평가 형식의 확장과 다시 시도의 자리 옮기기는 되돌리기 쉽고, 장기 규칙은 이 설계와 에이전트 품질 설계가 갖는다.

## PR 나눔

| 번호 | 이름 | 맡는 요구사항 | 앞 PR |
| --- | --- | --- | --- |
| 1 | 동작 틀과 작은 동작 셋 | REQ1, REQ2, REQ3, REQ4, REQ5, REQ7 | - |
| 2 | 파일과 요령과 브라우저 동작 | REQ2, REQ4, REQ5, REQ7 | 1 |
| 3 | 다시 시도 서버 동작 | REQ2, REQ4, REQ6, REQ7 | 1 |
| 4 | 화면의 다시 시도 | REQ6 | 3 |

스펙 DECISION9 의 넷이다. PR 마다 그 단계의 계획과 구현을 함께 담는다.

- PR1(서버): 차례 동작 틀, 기다림, `ACTION_FAILED`, `made` 와 비우기 틀, `follow-up-confirm`, `ask-answer`, `approval-unexecuted`, `approval-close`, 블로그 문체 문항.
- PR2(서버): `workspace-import`, `setup.taskKnowledge` 와 `task-knowledge-review`, `browser-takeover`, `browser-give-back`, `handoff-finish`, 그 비우기.
- PR3(서버): `ApprovalRetries` 와 API, 계약, `approval-retry` 동작과 `work-tree` 문항.
- PR4(화면): 대화 카드와 보드 진입이 서버 API 를 부르고 웹의 글 만들기를 지운다. 브라우저 테스트.
