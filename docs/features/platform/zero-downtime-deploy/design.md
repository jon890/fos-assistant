# 무중단 배포 기술 설계

스펙: [`spec.md`](spec.md). 장기 결정은 [ADR-20261203 / deploy-intake](../../../../backend/docs/adr/ADR-20261203-deploy-intake.md) 가 갖는다.

이 설계는 앱이 내놓는 계약(받지 않기 켜고 풀기, 끊길 일 조회, 화면 안내, 정상 종료)만 정한다. 배포 명령과 운영 값은 `fos-home-infra` 가 갖는다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 사람과 관리자의 요청은 controller 메서드에 붙인 `@OpensRun` 을 `deploy` 의 interceptor 가 읽어, 받지 않는 동안 본문을 처리하기 전에 `SERVICE_UPDATING`(409)으로 거절한다. 저장도 Hermes 호출도 일어나지 않는다. 화면은 409 를 시작 전 거절로 다뤄 글과 사진을 입력창에 되돌리고, 승인 카드는 상태가 바뀌지 않아 그대로 남는다 |
| REQ2 | 자동 실행의 시작 자리(예약 작업 시작 단계 `TaskRunStarter.startQueued`, 사건 감지 일정 `EventWatchPoller.runScheduled`, 추천 질문 시작)가 `DeployIntake.acceptsAutoRuns()` 를 보고 건너뛴다. 예약 작업의 발화(`TaskFiring.fireDue`)는 막지 않아 실행할 줄은 지금처럼 생긴다 |
| REQ3 | 각 기능이 `deploy.application.port.InterruptibleWork` 를 구현해 자기 끊길 일을 센다. `DeployIntake` 가 모두 더해 종류별 수와 함께 답한다. 세는 원본은 아래 "끊길 일" 표다 |
| REQ4 | 이어지는 실행의 시작 자리(`NextTurnDispatcher` 의 다음 turn 열기와 위임 깨우기 재시도, 승인 결과의 자동 turn)는 `DeployIntake.admitFollowUp()` 을 받는다. 기다리는 중에는 열고, 끊길 일이 없다고 답한 뒤에는 열지 않고 저장된 채 둔다. 받지 않기가 풀리면 `DeployIntakeReopened` 사건을 받아 `NextTurnDispatcher` 가 기동 뒤 깨우기와 같은 일을 한 번 한다 |
| REQ5 | 서버가 받지 않기를 켠 시각(`deploy_pause.started_at`)부터 3분을 잰다. 조회 때와 짧은 간격의 일정이 모두 판정하고, 기다리는 중(`drained_at` 빔)인 줄이 넘으면 접음으로 닫아 다시 받는다. 끊길 일 없음으로 바뀐 줄은 3분으로 접지 않는다. 돌던 실행은 건드리지 않는다 |
| REQ6 | 앱은 아래 "운영 저장소에 넘길 계약" 의 세 요청을 낸다. 순서와 다시 시도는 `fos-home-infra` 가 지킨다 |
| REQ7 | 받지 않기는 `deploy_pause` 줄로 DB 에 있어 Control Plane 이 다시 떠도 남는다. 끊길 일이 없다고 답한 시각(`drained_at`)부터 15분이 지나면 일정이 그 줄을 저절로 풀림으로 닫고 모든 그룹의 관리자에게 알림을 보낸다 |
| REQ8 | `server.shutdown=graceful` 을 켠다. 웹 서버의 정상 종료 단계보다 먼저 멈추는 lifecycle 이 열린 SSE 연결을 모두 끝내, 화면 스트림이 정상 종료 시한을 붙잡지 않게 한다 |
| REQ9 | 앱 몫은 REQ5 의 3분과 REQ8 의 짧은 종료뿐이다. 5분 목표와 접는 판단은 `fos-home-infra` 가 갖는다 |
| REQ10 | 강제 배포는 켜기 요청에 강제 표시를 붙인다. 서버는 기다리지 않고 곧바로 끊길 일이 없다고 답한 상태로 둔다. 돌던 실행은 기동 정리 `RestartReconciler` 가 지금처럼 정한다 |

## 책임과 경계

새 최상위 패키지 `deploy` 가 받지 않기 상태와 판정을 갖는다. 층 순서(`TopLevelPackageOrder.ORDER`)에서 `notification` 바로 위에 둔다. 관리자 알림에 `user` 와 `notification` 을 쓰고, 실행을 여는 기능(`chat`, `orchestration`, `connector`, `task`, `quality`, `proactive`)은 모두 그 위에 있어 `deploy` 를 부를 수 있다.

| 자리 | 하는 일 |
| --- | --- |
| `deploy.domain.entity.DeployPause` | 한 번의 받지 않기. 켠 시각, 끊길 일이 없다고 답한 시각, 닫은 시각과 닫은 까닭(풀림, 접음, 저절로 풀림)을 갖는다 |
| `deploy.application.DeployIntake` | 상태를 읽고 바꾸는 유일한 자리. 켜기, 조회와 판정, 풀기, 시계 판정, 입장권(아래 "경합")을 맡는다. 지금 상태를 메모리에 두고 바꿀 때 DB 와 함께 바꾼다 |
| `deploy.application.port.InterruptibleWork` | 끊길 일을 세는 port. 각 기능의 `application` 이 구현한다. `deploy` 는 구현을 모른다 |
| `deploy.application.DeployIntakeClock` | 짧은 간격의 일정. 3분 접음과 15분 저절로 풀림을 판정한다 |
| `deploy.presentation.DeployIntakeOpsController` | 운영 작업이 부르는 세 요청. 서비스 Bearer 토큰으로 직접 인증한다(`ConnectorRestartOpsController` 와 같은 방식) |
| `shared.web.OpensRun`, `deploy.presentation.OpensRunInterceptor` | 사람과 관리자 요청의 거절. 관리자 controller 도 표시를 붙이므로 표시는 `shared` 에 둔다 |
| `shared.web.SseShutdown` | 내려갈 때 SSE 연결을 먼저 끝내는 lifecycle. 각 SSE 원본이 등록한다. 알림과 브라우저 화면이 층 순서에서 `deploy` 아래라 `shared` 에 둔다 |

실행을 여는 기능은 자기 자리에서 `DeployIntake` 를 부르기만 한다. 받지 않기 때문에 대화 규칙(대기 메시지, 첨부, 예약 작업의 시각과 건너뛰기)을 바꾸지 않는다(스펙 DECISION2, DECISION7).

### 막는 세 갈래와 마지막 그물

| 갈래 | 자리 | 기다리는 중 | 끊길 일 없다고 답한 뒤 |
| --- | --- | --- | --- |
| 사람과 관리자 요청 | `@OpensRun` 이 붙은 controller 메서드 | 거절 | 거절 |
| 자동 실행 | 예약 작업 시작 단계(`TaskRunStarter.startQueued`, 예약 살펴보기와 아침 브리핑 포함), 사건 감지 일정(`EventWatchPoller.runScheduled`), 추천 질문 시작 | 건너뜀 | 건너뜀 |
| 이어지는 실행 | `NextTurnDispatcher`, 위임 깨우기 재시도, 승인 결과 자동 turn | 연다 | 열지 않고 저장된 채 둔다 |
| 마지막 그물 | Hermes 제출 네 자리(`ChatRunEvents.submit`, `AgentRunner`, `StarterSuggestionService`, `RoomContext`) | 통과 | 거절하고 오류 기록을 남긴다 |

사건 감지 일정은 예약 작업 시작 단계를 거치지 않고 `ProactiveCheckService.startEvent` 로 살펴보기를 바로 연다. 그래서 따로 막는다. 이 일정은 Hermes 의 사건 목록을 읽기 전에 건너뛴다. 읽은 위치를 옮기지 않아야 풀린 뒤 다음 돌기가 같은 사건을 다시 읽어 지금 규칙대로 처리한다.

Hermes 제출 네 자리를 부르는 쪽과 갈래는 아래와 같다.

| 제출 자리 | 부르는 쪽 | 갈래 |
| --- | --- | --- |
| `ChatRunEvents.submit` | 메시지 보내기, 다시 시도, 결과 다시 전하기 | 요청 |
| `ChatRunEvents.submit` | 대기 메시지 turn, 위임 결과와 승인 결과의 자동 turn | 이어지는 실행(`tryNext`) |
| `ChatRunEvents.submit` | 예약 발화, 살펴보기, 아침 브리핑, 사건 감지 | 자동 |
| `AgentRunner` | 도는 turn 의 위임, 위임 다시 시도, 맡기기 예약 발화 | 돌던 일 또는 요청, 자동 |
| `RoomContext.summarize` | 사람이 보낸 turn 의 날짜 넘김 요약 | 요청 |
| `StarterSuggestionService.generate` | 추천 질문 만들기 | 자동 |

돌던 에이전트가 맡기는 위임(`AgentRunner` 의 자식 실행)과 Control Plane 을 부르는 도구 호출, 중지, 조회, 대기 글 삭제는 막지 않는다. 끊길 일이 없다고 답한 뒤에는 돌던 에이전트가 없으므로 자식 실행도 생기지 않는다. 마지막 그물에 걸리는 것은 갈래 표에서 빠진 자리라는 뜻이라 오류 로그로 남긴다.

`@OpensRun` 을 붙일 메서드는 아래 표다. 스펙 REQ1 의 목록을 지금 controller 와 맞춰 본 것이다. 표에 없는 쓰기 요청은 막지 않는다. 구현 계획은 `@PostMapping`, `@PutMapping`, `@PatchMapping` 전수를 이 표와 대조하고, 표를 고정한 테스트가 annotation 을 확인한다.

| controller 와 요청 | 막음 | 까닭 |
| --- | --- | --- |
| `ChatController` 메시지 보내기(`POST /messages`, `POST /messages/stream`)와 다시 시도, 결과 다시 전하기 | 막음 | 대화 turn 을 연다. 다시 시도는 `POST /conversations/{id}/regenerate/stream`, 다시 전하기는 `POST /conversations/{id}/deliveries/{deliveryId}/retry/stream` 이다 |
| `PendingMessageController` 대기 글 더하기(`POST`)와 지금 보내기(`POST /send`) | 막음 | 지금 보내기는 turn 을 바로 연다. 더하기는 다음 차례에 turn 을 연다 |
| `ConnectorActionController` 승인(`/approve`) | 막음 | 승인한 외부 호출을 시작한다 |
| `ProductOfferController` 판매처 선택(`/choose`) | 막음 | 사용자가 고른 판매처의 주문을 진행하는 대화 차례를 연다 |
| `ProductOfferController` 최종 구매 승인 요청(`/purchase-approval`) | 막음 | 최종 승인한 결제의 외부 호출을 시작할 수 있다 |
| `ProductOfferController` 미리 읽기(`/preview`), 마지막 선택(`/commit-choice`), 금액 확인(`/confirm-price`) | 막음 | 배포 중에 조건 조회나 주문서 준비를 위해 하위 작업이 다시 시작될 수 있다 |
| `ConnectorActionController` 거절(`/reject`)과 결과 확인(`/acknowledge`) | 막음 | 둘 다 상태를 저장한 뒤 `ConnectorActionSignals.publish` 로 변경 사건을 내고, 그 사건이 부모 대화의 turn 을 열 수 있다. 거절 직후 열리는 turn 은 요청 갈래가 아니라 이어지는 실행 갈래(`admitFollowUp`)가 받는다 |
| `WorkTreeController` 실행하지 못한 승인의 다시 시도(`/approvals/{actionId}/retry`) | 막음 | 다시 시도 글을 대기 줄에 더하고 커밋 뒤 다음 turn 을 연다. 대기 글 넣기(`PendingMessageController` 의 더하기)와 같다 |
| `ConnectorHandoffController` 넘기기의 로그인 요청(`/login`, `/login/done`, `/login/action`, `/login/method`, `/login/retry`) | 막지 않음 | 다섯 모두 열린 로그인 탭에 사람 손을 대신 넣을 뿐 Hermes 실행이나 승인한 외부 호출을 새로 열지 않는다. 넘기기가 닫혀 이어지는 turn 은 이어지는 실행 갈래(`NextTurnDispatcher.tryNext`)가 받는다 |
| `ConnectorHandoffController` 카드 닫기(`/close`)의 로그인과 연결 이어 가기 | 이어지는 실행으로 확인 | 닫은 뒤 같은 대화에서 turn 을 연다(2026-12-05 부터 읽기 전용 대화만이 아니라 비서 답의 로그인과 연결 카드 모두). `HandoffLoginContinuation` 이 카드를 닫기 전에 이어지는 실행 갈래(`admitFollowUp`)로 입장권을 받아 이어 가기가 끝날 때까지 쥔다. 끊길 일 없음 뒤면 카드를 닫지 않고 409 로 거절해 카드가 남는다 |
| `ConnectorHandoffController` 카드 닫기(`/close`)의 결제 넘기기 마침 단추 | 이어지는 실행으로 확인 | 닫은 뒤 서버가 결제 화면을 판단한다. `PaymentFlows.finished` 가 카드를 닫기 전에 `admitFollowUp` 으로 입장권을 받아 판단을 맡길 때까지 쥔다. 끊길 일 없음 뒤면 카드를 닫지 않고 409 로 거절해 카드가 남는다 |
| `PaymentHandoffController` 넘긴 화면의 열기 신호(`/handoffs/{handoffId}/view`) | 이어지는 실행으로 확인 | 결제 넘기기를 열면 서버가 화면 만료를 판단한다. 입장권을 받지 못하면 판단하지 않고 넘긴 상태로 두며 요청은 성공으로 답한다. 다시 뜬 뒤 사람이 다시 열면 판단한다 |
| `SkillDelegationController` 위임 다시 시도(`POST`) | 막음 | 위임 실행을 연다 |
| `ProactiveCheckController` 살펴보기 수동 시작(`POST /runs`) | 막음 | 살펴보기 실행을 연다 |
| `TaskController` 예약 작업의 지금 실행(`POST /{taskId}/runs`), `BriefingController` 아침 브리핑의 지금 실행(`POST /runs`) | 막음 | 예약 발화를 만들고 바로 연다 |
| `QualityAdminController` 배포 뒤 확인(`POST /checks`), 다시 확인(`POST /checks/{publicId}/retry`), 평가 시작(`POST /evals`), 시나리오 시작(`POST /scenario-runs`) | 막음 | 평가 사용자로 실행을 연다 |
| `ChatController` 중지(`POST /executions/{executionId}/stop`), 대기 글 삭제, 조회, 로그인, `/internal/hermes/...` 와 `/internal/connector-executions/...` | 막지 않음 | 돌던 일을 끝내거나 돌던 에이전트의 도구 호출이다 |

### 끊길 일

| 종류 | 세는 기능 | 원본 |
| --- | --- | --- |
| 도는 실행 | `usage` | `agent_execution` 의 `RUNNING` 줄. 대화 답변, 위임, 예약 발화, 추천 질문, 사건 감지가 모두 이 줄을 남긴다 |
| 열린 turn | `usage` | `UserExecutionLimiter` 의 turn 자리(메모리). 실행 줄이 생기기 전의 turn 도 잡는다 |
| 도는 예약 발화 | `task` | `task_run` 의 `RUNNING` 줄. 맡기기 발화는 turn 자리를 쓰지 않아, 맡긴 실행 줄이 생기기 전의 틈을 이 줄이 잡는다 |
| 확인되지 않은 중지 | `usage` | `UserExecutionLimiter` 의 원격 끝 기다림(메모리) |
| 전하지 않은 결과 | `chat` | 끝났지만 부모 대화에 아직 전하지 않은 위임 결과와 승인 결과 가운데 `DelegationWakeService` 가 곧 전할 것. 지운 대화, 꺼진 에이전트, 자동 turn 상한, 실패 뒤 기다림으로 깨우기가 거르는 결과는 저장된 채 재시작에 끊기지 않으므로 세지 않는다. 세면 배포가 늘 접힌다. `DELIVERING` 인 전달은 그 turn 이 열린 turn 과 실행 줄로 잡혀 따로 세지 않는다 |
| 실행 중인 외부 호출 | `connector` | 승인해 `EXECUTING` 인 호출 |
| 진행 중인 확인과 평가 | `quality` | 평가 DB 의 `eval_run` 가운데 `RUNNING` 줄. 평가 DB 에 닿지 못하면 도는 평가는 결과를 적지 못하고 곧 멈추므로 세지 않는다. 배포 뒤 확인과 평가는 시작 요청에 곧바로 답하고 문항을 따로 돌아, 문항 사이에는 실행 줄도 turn 도 없다. 기동할 때 남은 줄을 닫으므로 세어도 배포가 늘 접히지 않는다 |
| 진행 중인 결제 확인 | `connector` | 결제 넘기기의 화면 판단, 확정 누르기, 다시 누르기를 돌리는 전용 실행기(`PaymentJudgeExecutor`)에서 돌거나 차례를 기다리는 일. 묶음 상태로 세지 않는다. 판단이 끝나지 못하고 남은 상태까지 세면 배포가 늘 접힌다. 그 실행기는 종료 때 20초까지 돌던 일을 기다리고, 남은 확인은 결제 넘기기의 기동 정리가 결과 모름으로 닫는다 |
| 입장권 | `deploy` | 갈래를 통과했지만 아직 위 원본에 잡히지 않은 시작 |

사람의 승인을 기다리는 `PENDING` 호출과 사람 손을 기다리는 `WAITING` 넘기기는 세지 않는다(스펙 DECISION8). 세다 실패한 원본은 있는 것으로 센다.

## 인터페이스와 데이터

### 운영 저장소에 넘길 계약

경로는 앱의 계약이라 여기 적는다. 부르는 주소와 토큰 값, 자리는 `fos-home-infra` 가 갖는다.

| 요청 | 받는 것 | 답 |
| --- | --- | --- |
| `POST /internal/ops/deploy-intake/pause` | 강제 표시(선택) | 받지 않기 번호와 상태. 이미 켜져 있으면 같은 번호의 지금 상태를 돌려주고 강제 표시는 보지 않는다. 기다리는 중인 줄에 강제 배포를 하려면 그 번호를 풀고 다시 켠다 |
| `GET /internal/ops/deploy-intake/{pauseId}` | | 상태 `WAITING`(끊길 일 종류별 수와 남은 시간), `DRAINED`, `ABORTED`, `RELEASED` 가운데 하나. 15분 저절로 풀림으로 닫힌 줄도 `RELEASED` 로 답한다. 배포 쪽에는 둘 다 다시 받는 중이라는 뜻이고, 저절로 풀렸는지는 `deploy_pause.close_reason` 과 관리자 알림이 남긴다 |
| `POST /internal/ops/deploy-intake/{pauseId}/release` | | 풀었음. 이미 닫힌 번호도 성공으로 답한다. 지난 번호를 받으면 지금 열린 다른 줄은 닫지 않는다 |

조회(`GET`)는 읽기만 하지 않는다. 끊길 일 0 을 처음 확인하면 `DRAINED` 로, 기다리는 중에 3분이 지났으면 `ABORTED` 로 그 줄을 바꾼다. 이미 `DRAINED` 인 줄은 3분이 지나도 `DRAINED` 로 답한다. 배포 쪽은 `DRAINED` 를 받은 뒤에만 재시작하고 `ABORTED` 를 받으면 재시작하지 않는다(스펙 REQ5, REQ6). 조회가 끊길 일 0 을 처음 확인하는 순간 서버가 `DRAINED` 로 바꾼다. 일정은 `DRAINED` 로 바꾸지 않는다. 답을 받은 배포가 있어야 이어지는 실행을 미루는 뜻이 있기 때문이다(스펙 DECISION9).

인증은 운영자만 가진 서비스 Bearer 토큰 하나다(DECISION5). 새 환경 변수로 받고 비어 있으면 늘 거절한다. 토큰을 로그에 남기지 않고 `MessageDigest.isEqual` 로 비교한다. `ConnectorRestartOps.authenticate` 와 같다. 경로에 번호가 들어가므로 `SecurityConfig` 의 열린 경로와 `ControlPlaneJwtFilter.shouldNotFilter` 의 제외 조건에 `/internal/ops/deploy-intake/**` 를 경로 패턴으로 더한다. 지금의 두 자리는 `/internal/ops/connector-restart` 한 경로만 같은 문자열로 본다. 이름은 `DEPLOY_OPS_TOKEN` 이고 `docs/self-hosting.md` 의 환경 변수 표에 이름만 더한다. 값과 두는 자리는 `fos-home-infra` 가 갖는다. 운영 저장소에 넘길 일은 토큰 값을 넣는 것, 위 순서를 지키는 것, 컨테이너 정지 대기 시간을 서버의 정상 종료 시한보다 길게 두는 것이다.

### 상태와 데이터

새 테이블 `deploy_pause` 에 받지 않기 한 번이 한 줄이다. 열린 줄(닫은 시각이 빈 줄)은 한 번에 하나다. 지난 줄은 배포마다의 기록이라 지우지 않는다. 본체가 없는 감사 기록이라 새 테이블을 둔다. 컬럼은 [`DeployPause`](../../../../backend/core/src/main/java/com/bifos/assistant/deploy/domain/entity/DeployPause.java) 가, 칸의 뜻과 제약은 마이그레이션의 칸 주석이 갖는다.

| 상태 | 열린 줄 | 사람 요청 | 자동 실행 | 이어지는 실행 |
| --- | --- | --- | --- | --- |
| 받음 | 없음 | 받는다 | 시작 | 연다 |
| 기다리는 중 | 있고 `drained_at` 빔 | 거절 | 건너뜀 | 연다 |
| 끊길 일 없음 | 있고 `drained_at` 있음 | 거절 | 건너뜀 | 미룬다 |

닫는 까닭은 풀림(배포가 부름), 접음(3분), 저절로 풀림(15분)이다. 닫을 때마다 `DeployIntakeReopened` 를 낸다. 기동할 때 열린 줄이 있으면 그 상태로 시작하고, `NextTurnDispatcher.dispatchAfterStartup` 은 이어지는 실행을 열 수 없으면 건너뛴 뒤 풀림 사건 때 한다.

### 화면

새 오류 코드 `SERVICE_UPDATING` 은 409 다. 화면의 `use-conversation-send` 는 4xx 를 시작 전 거절로 다뤄 글을 되돌리므로, 거절 경로에서 이 코드를 대기 메시지로 넣지 않는 것만 확인한다. 문구는 `web/packages/shared/src/components/error-message.ts` 에 "업데이트 중이에요. 잠시 뒤 다시 보내 주세요." 로 더한다. 승인 카드, 살펴보기, 관리자 품질 화면은 같은 표를 쓰는 오류 표시를 따른다.

재시작 틈에는 Control Plane 이 응답하지 못한다. 웹의 `control-plane.ts` 가 연결 거절(요청이 서버에 닿지 않은 것이 확실한 경우)을 지금의 502 대신 `SERVICE_UPDATING` 409 로 돌려준다. 조회(`GET`, `HEAD`)와 SSE 의 연결 거절은 같은 코드를 503 으로 돌려준다. 화면은 SSE 와 알림 조회를 5xx 일 때만 다시 붙이므로 409 로 두면 재시작 뒤 다시 붙지 않는다. 그 밖의 연결 실패는 지금처럼 끊김으로 다룬다.

웹 서버는 연결 거절을 스택 없이 한 줄로 남긴다. 거절이 이어진 시간이 배포 멈춤(실측 15~19초)보다 넉넉한 60초 미만이면 경고, 넘으면 Control Plane 이 죽은 것으로 보고 에러다. Control Plane 의 응답을 하나라도 받거나 거절 사이가 120초 넘게 벌어지면 처음부터 센다. 브라우저가 뒤로 간 탭의 타이머를 1분 단위로 늦춰도 이어진 거절로 세려는 것이다. 값과 판정은 `web/packages/shared/src/lib/control-plane-log.ts` 의 `REFUSED_ALERT_MS` 가 갖는다. 웹 서버 자신이 재시작하는 틈은 브라우저의 fetch 실패라 지금의 끊김 처리(저장되지 않았으면 글을 되돌림)를 따른다.

## 실패와 일관성

### 경합

판정과 시작이 엇갈리면 `DRAINED` 라고 답한 직후 시작한 실행이 재시작에 끊긴다. 서버가 한 대이므로(스펙 DECISION1) `DeployIntake` 의 메모리 잠금 하나로 막는다.

- 갈래를 통과하는 모든 시작은 같은 잠금 아래에서 상태를 보고 입장권을 받는다. 입장권은 그 시작이 "끊길 일" 표의 다른 원본에 잡히거나 실패로 끝나면 닫는다. 요청 갈래의 입장권은 interceptor 가 받아 요청이 끝날 때 닫는다.
- `DRAINED` 로 바꾸는 판정은 같은 잠금 아래에서 입장권을 포함해 센다. 그래서 판정 뒤에 통과한 시작은 없다.
- 입장권을 닫는 원칙: 시작이 "끊길 일" 표의 다른 원본(RUNNING 실행 줄, 대기 줄, 전하지 않은 결과, `EXECUTING` 호출)에 잡힌 뒤에 닫는다. 요청 갈래는 요청 안에서 그 원본이 저장되면 요청이 끝날 때 닫는다.
- 응답 뒤에 비동기로 여는 실행(거절 뒤 변경 사건이 여는 turn, 지금 보내기 뒤 바깥 스레드가 여는 turn)은 두 가지 가운데 하나를 지킨다. 요청이 끝나기 전에 그 시작이 세는 원본(저장된 대기 줄, 전하지 않은 결과)이 있거나, 요청의 입장권을 비동기 작업에 넘겨 그 작업이 원본에 잡힌 뒤 닫는다. 지금은 응답 뒤에 여는 turn 이 모두 `NextTurnDispatcher.tryNext` 를 지나 그 자리에서 이어지는 실행의 입장권을 새로 받는다. 스트림 요청의 입장권은 비동기 처리가 끝날 때(정상 끝, 오류, 시간 초과) 닫는다.

### 시계

3분과 15분은 서버의 `Clock` 으로 DB 의 시각에서 잰다. 3분 접음은 `drained_at` 이 빈 줄에만, 15분 저절로 풀림은 `drained_at` 이 있는 줄에만 적용한다. 한 줄에 두 시계가 함께 걸리지 않는다. 일정과 조회가 같은 판정 메서드를 불러, 둘 중 먼저 온 쪽이 닫는다. 닫기는 열린 줄의 조건부 갱신이라 두 번 닫히지 않는다. 두 시간과 일정 간격은 `assistant.deploy-intake.abort-after`, `auto-release-after`, `tick-interval` 이다. 판정과 시작의 잠금 안에서 끊길 일을 세다 실패하면 그 원본은 1 로 센다.

### 다시 떠도 남기

`deploy_pause` 가 원본이라 Control Plane 이 다시 떠도 받지 않기가 이어진다(스펙 REQ7). 다시 뜬 뒤에도 두 시계는 위 규칙 그대로다. 기다리는 중인 줄이 3분을 넘겼으면 첫 일정이 접는다. 이것은 Control Plane 이 배포가 아닌 까닭으로 다시 뜬 경우다. `DRAINED` 인 줄은 켠 지 3분이 지났어도 접지 않고, `drained_at` 에서 15분이 지나거나 배포가 풀 때까지 받지 않기를 유지한다. 예를 들어 2분 50초에 `DRAINED` 를 받고 3분 10초에 Control Plane 이 다시 떠도, Hermes 재시작이 끝나기 전에 새 실행이나 미뤄 둔 turn 을 열지 않는다. 메모리에 두는 입장권과 원격 끝 기다림은 프로세스와 함께 사라지는데, 재시작은 `DRAINED` 뒤에만 하므로 그때 둘 다 0 이다. 강제 배포의 끊긴 실행은 기동 정리가 맡는다.

### 정상 종료

`server.shutdown=graceful` 과 종료 시한(`spring.lifecycle.timeout-per-shutdown-phase`, 20초)을 켠다. 열린 SSE 는 대화 스트림, 대화 사건, 알림, 브라우저 화면 네 곳이다. 이것들은 비동기 요청으로 남아 정상 종료가 끝까지 기다리므로, 웹 서버의 정상 종료 lifecycle 보다 먼저 멈추는 `SseShutdown` 이 등록된 emitter 를 모두 끝낸다. 화면은 지금의 재연결로 다시 붙는다. `RestartReconciler.stop` 의 동작은 바꾸지 않는다.

### 배포 순서

PR1 이 먼저 배포돼야 운영 요청이 부를 경로가 생긴다(스펙 "범위"). PR1 을 올리는 배포 자체는 아직 받지 않기가 없으므로 지금처럼 한다. 새 테이블은 이전 코드가 읽지 않아 겹쳐 도는 문제가 없다(스펙 DECISION15).

## 검증 전략

| ID | 경계와 환경 |
| --- | --- |
| REQ1 | MySQL 통합 테스트. 기다리는 중에 `@OpensRun` 요청이 409 를 받고 메시지 줄, 대기 줄, 실행 줄, 승인 상태 변경이 없다. 같은 때 `/internal/hermes/...` 도구 호출과 중지는 성공한다. 붙일 메서드 목록을 고정한 테스트가 annotation 을 확인한다. 화면은 단위 테스트로 409 에서 글과 사진이 입력창에 남고 대기 메시지로 넣지 않으며, 승인 카드가 남는지 본다 |
| REQ2 | 예약 작업 시작 단계 단위 테스트. 받지 않는 동안 발화 줄은 생기고 시작은 미뤄지며, 풀린 뒤 시작 시한 안이면 시작한다 |
| REQ3 | `DeployIntake` 단위 테스트(종류별 합)와 각 `InterruptibleWork` 구현의 MySQL 통합 테스트. 승인 대기만 있으면 0 이다 |
| REQ4 | fake Hermes 통합 테스트. 기다리는 중 도착한 위임 결과가 부모 turn 을 연다. `DRAINED` 뒤 도착한 결과는 열지 않고, 풀림 사건 뒤에 열린다 |
| REQ5 | 고정 `Clock` 단위 테스트. 기다리는 중인 줄은 3분에 접음으로 닫히고 다시 받으며, 접음 뒤 조회는 `ABORTED` 다. `DRAINED` 인 줄은 3분이 지나도 접지 않는다(다시 뜬 뒤 첫 일정 포함) |
| REQ6 | 운영 저장소 요청에서 확인한다. 앱 쪽은 세 요청의 토큰 인증과 응답 모양을 controller 테스트로 본다 |
| REQ7 | 고정 `Clock` 과 MySQL 통합 테스트. 열린 줄이 있는 채 context 를 다시 띄우면 계속 거절하고, 15분 뒤 저절로 풀리며 관리자 알림 줄이 생긴다 |
| REQ8 | 실제 포트를 여는 Spring Boot 테스트. 처리 중인 저장 요청이 있을 때 context 를 닫으면 그 요청이 성공하고, 열린 SSE 가 있어도 종료가 시한보다 빨리 끝난다 |
| REQ9 | 운영 저장소 요청에서 확인한다. 앱 몫은 REQ5, REQ8 의 테스트다 |
| REQ10 | 강제 표시로 켜면 곧바로 `DRAINED` 인지 단위 테스트로 본다. 끊긴 실행의 정리는 기존 `RestartReconciler` 테스트가 지킨다. 운영 명령은 운영 저장소 요청에서 확인한다 |

배포 뒤 기능 묶음 문항은 더하지 않는다. 사용자 대화의 동작을 바꾸지 않고, 받지 않기는 평가 사용자로도 켤 수 없다. 운영 저장소 요청이 끝난 뒤 실제 배포 한 번의 기록(켜기, 확인, 풀기 사이 시간)을 기능 완료 증거로 남긴다.

## 문서 변경

| 문서 | 바꾸는 것 |
| --- | --- |
| [`docs/features/chat/chat/README.md`](../../chat/chat/README.md) | "기동할 때 남은 실행 정리" 에 받지 않기가 남은 채 뜨면 기동 뒤 깨우기를 풀림 때로 미룬다는 줄 |
| [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) | `deploy_pause` |
| [`docs/self-hosting.md`](../../../self-hosting.md) | 운영 토큰 환경 변수 |
| 이 기능의 `README.md` | 구현 PR 이 지금 동작으로 채운다 |

다른 기능의 규칙 변경은 없다. 스펙이 대화와 예약 작업의 규칙을 바꾸지 않았다(스펙 "도메인 규칙 변경").

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 받지 않기 상태를 두는 곳 | DB 의 `deploy_pause` 한 번에 한 줄, 판정 때는 메모리 사본 | 작성자 | 스펙 REQ7 이 재시작에도 남기를 요구한다. 지난 줄이 배포마다의 기록이 되어 새 테이블의 조건(감사 기록)에 맞는다. 설정 값 저장소(`LiveProperties`)는 관리자 설정용이라 시각과 닫은 까닭을 담지 못한다 |
| DECISION2 | 막는 자리 | 요청, 자동, 이어지는 실행의 세 갈래와 Hermes 제출 네 자리의 그물 | 작성자 | 제출 자리 하나만 막으면 사람 요청과 이어지는 실행을 구분하지 못하고, 승인 누름은 Hermes 제출이 아니라 외부 호출이라 잡지 못한다. 모든 POST 를 막는 filter 는 도구 호출과 중지까지 막는다 |
| DECISION3 | 끊길 일을 세는 방법 | 각 기능이 `InterruptibleWork` 를 구현하고 `deploy` 가 더한다 | 작성자 | `deploy` 가 각 기능의 테이블을 직접 읽으면 층 순서를 거스른다([ADR-20261202 / package-layer-direction](../../../../backend/docs/adr/ADR-20261202-package-layer-direction.md)) |
| DECISION4 | 판정과 시작의 경합 | 메모리 잠금과 입장권 | 작성자 | 서버 한 대 전제(스펙 DECISION1). 재시작은 `DRAINED` 뒤에만 하므로 메모리 값을 잃어도 된다 |
| DECISION5 | 운영 작업의 인증 | 서비스 Bearer 토큰 하나. 스펙 DECISION12 의 관리자 권한을 운영자만 가진 서비스 토큰으로 읽는다 | 작성자(위임) | 코디네이터 대리 2026-12-03(사용자 원칙)로 닫았다. 운영 배포 명령은 관리자 로그인 세션이 없고, 관리자 계정 자격을 배포 작업에 두지 않는다. `/internal/ops/connector-restart` 가 같은 방식이다. 토큰은 운영자만 갖는다 |
| DECISION6 | 거절 응답 | `SERVICE_UPDATING`, 409 | 작성자 | 화면이 5xx 를 끊김으로 보고 글을 되돌리지 않을 수 있다. 409 는 지금의 시작 전 거절 경로를 탄다 |
| DECISION7 | 강제 배포 | 켜기의 강제 표시, 곧바로 `DRAINED` | 작성자 | 강제 배포 중에 3분 시계가 접어 재시작 중에 다시 받는 일을 막는다. 15분 저절로 풀림은 그대로 지킨다 |
| DECISION8 | 재시작 틈의 화면 | 웹이 연결 거절을 `SERVICE_UPDATING` 으로 바꾼다 | 작성자 | 연결 거절은 요청이 닿지 않은 것이 확실해 글을 되돌려도 안전하고, 스펙 REQ1 의 안내 문구를 재시작 틈에도 보인다 |
| DECISION9 | 정상 종료와 SSE | `server.shutdown=graceful` 과 SSE 를 먼저 끝내는 lifecycle | 작성자 | 스펙 REQ8. 비동기 SSE 요청이 정상 종료를 시한까지 붙잡는다 |
| DECISION10 | 새 패키지의 자리 | 최상위 `deploy`, 층 순서에서 `notification` 바로 위 | 작성자 | 실행을 여는 기능이 모두 부르고, `deploy` 는 사용자와 알림만 쓴다 |
| DECISION11 | PR 나눔 | 앱 PR 하나(서버와 웹) 다음 운영 저장소 요청 | 사용자 2026-12-02(스펙 DECISION14) | 운영 코드 변경이 PR 크기 상한 안으로 예상된다. 넘으면 계획 단계에서 서버와 웹으로 나눈다 |

## 결정 기록 연결

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 받지 않기의 경계와 상태(DECISION1 ~ DECISION4, DECISION7) | architecture | [ADR-20261203 / deploy-intake](../../../../backend/docs/adr/ADR-20261203-deploy-intake.md) | 이 설계와 `deploy` 패키지 |
| 운영 인증(DECISION5) | architecture | 필요 없음. 기존 운영 조회와 같은 방식이다 | 이 설계 |
| 거절 응답과 화면(DECISION6, DECISION8) | architecture | 필요 없음. 기존 오류 코드 규칙을 따른다 | `ErrorCode`, `error-message.ts` |
| 정상 종료(DECISION9) | architecture | 필요 없음. Spring 설정과 lifecycle 하나다 | 설정 파일과 `shared.web.SseShutdown` |
