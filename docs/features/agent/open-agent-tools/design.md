# 에이전트 도구 기본 열기 기술 설계

스펙: [`spec.md`](spec.md). PR 다섯의 나눔, 시작 조건, 머지 순서는 스펙의 "범위" 가 갖는다.
코드 경로는 2026-12-03 의 main(`e0de24f09`) 기준이다.

PR1 과 PR2, PR3 의 셸 부분은 [터미널 기본 설계](../agent-tools/design.md) 의 PR3, PR4, PR5 를 그대로 쓴다. 그 설계 이후 코드가 바뀌지 않았다(`AgentToolPolicy`, `AgentDefaultToolsets`, `requireOwnerChangeSafe`, `ProactiveCheckReadiness`, `EventToolGuard` 를 이 커밋에서 다시 읽었다).
이 문서는 그 설계와 다른 점, 그리고 셸 밖으로 넓힌 부분(승인 줄이기, 작업 기록, 위임과 되묻기, 제안만 하는 실행)을 적는다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | `AgentToolPolicy` 에서 `terminal`, `file`, `code_execution`, `image_gen`, `video_gen` 을 주인 등급으로 옮긴다. 사용자가 만드는 에이전트, 관리자 등록, 플러그인 전문 에이전트가 첫 로그인과 같은 `AgentDefaultToolsets.apply(agent, peopleProperties.defaultToolsets())` 를 부르고, 운영 설정 기본값을 격리된 도구 전체로 바꾼다. 실행 공간을 쓰지 못하면 지금처럼 실행 공간 도구만 빼고 만든다 |
| REQ2 | 등급을 옮기면 `mayEdit` 가 주인을 받는다. 화면의 확인 창과 "관리자만" 표시는 `tier` 로 그려져 저절로 없어진다 |
| REQ3 | 남는 관리자 등급(`session_search`, `homeassistant`, `spotify`, `discord`, `browser`, `computer_use`, `tts`, `cronjob`)은 그대로 거절한다. 도구 화면은 `MEMBER` 에게도 그 항목을 누를 수 없게 보이고 이유 한 줄을 붙인다 |
| REQ4 | 터미널 기본 설계 PR4 의 `sandboxOwner()` 그룹 키, `PRIVATE_ONLY_TOOLSETS` 에서 셸 계열 빼기, 공개 범위 변경의 다시 저장, 데이터 마이그레이션을 쓴다 |
| REQ5 | (2026-12-05 에 대체됨, 주인 바꾸기를 없앴다. 관리자 수정의 `ownerEmail` 과 `AGENT_HAS_CONNECTIONS` 분기가 사라지고 공개 범위 바꾸기의 실행 공간 옮기기는 남았다) 터미널 기본 설계 PR4 의 주인 바꾸기를 PR1 로 당긴다. `requireOwnerChangeSafe` 를 지우고 같은 잠금 안에서 새 `sandboxOwner()` 로 도구와 스크립트 스킬을 다시 저장한다 |
| REQ6 | 시작할 때 아는 toolset 과 붙은 MCP 서버를 받는다. 실행 중에는 되묻기와 권한 밖 기억을 읽는 실행의 외부 도구를 막는다. 위임은 상한과 대상 권한, 판정 plugin 을 확인한다 |
| REQ7 | 터미널 기본 설계 PR5 의 셸 사용 수 세기와 알림을 쓴다 |
| REQ8 | 데이터 마이그레이션이 `pending_default_toolsets` 에 새로 내려온 다섯 도구를 더하고 지금의 5분 주기 `AgentPendingToolsets` 가 켠다 |
| REQ9 | `ToolPolicyDecision.decide` 가 돈 위험도가 아닌 도구를 승인 방식과 허락에 상관없이 허용한다. 화면 조작은 쓰기 단계를 카드 없이 실행하고, 서버의 사람 몫 판정은 결제와 주문 단추만 남긴다 |
| REQ10 | PR4 의 데이터 마이그레이션이 남은 허락에 `grant_revoked_at` 을 채운다. 허락을 만드는 경로를 없앤다 |
| REQ11 | 사람이 시작하지 않은 실행(먼저 살펴보기, 아침 브리핑, 비서 제안, 하루 정리, 예약 작업)과 그것이 맡긴 실행은 승인 방식과 관계없이 플러그인 쓰기를 READ_ONLY_RUN 으로 막고 카드로 제안하게 한다. 예약 작업의 허용받은 쓰기는 예외다. 읽기는 그대로 쓴다. 사용자가 단추로 연 살펴보기는 승인 방식 none 의 쓰기를 허용한다 |
| REQ12 | 새 테이블 `work_log` 에 실행 전에 한 줄을 커밋하고, 커밋하지 못하면 실행하지 않는다. 인자 원문은 실행한 사용자의 데이터 key 로 봉인한다 |
| REQ13 | 줄을 바꾸는 길은 결과 한 번 채우기와 원문 지우기뿐이다. 대화 정리가 그 대화 줄의 원문을 지우고, 사용자 정리가 줄을 지운다. 저장한 로그인 사용 기록의 90일 자르기를 없앤다 |
| REQ14 | 새 화면 "작업 기록" 과 자기 줄만 읽는 API |

## 책임과 경계

| 무엇 | 소유 | 바뀌는 것 |
| --- | --- | --- |
| 누가 어느 도구를 켜는가 | `AgentToolPolicy` | 격리된 도구의 주인 등급(PR1), 그룹 공개의 셸 계열 허용(PR2) |
| 새 에이전트의 기본 도구 | `AgentDefaultToolsets`, `PeopleProperties.defaultToolsets` | 모든 만들기 경로로 넓힌다(PR1) |
| 실행 공간 주인 키 | `Agent.sandboxOwner()` | 그룹 공개면 에이전트 키(PR2) |
| 사람이 없는 실행의 시작과 도구 | `ProactiveCheckReadiness`, `ProactiveCheck`, `EventToolGuard`, `AgentDelegationService` | 쓰기 허용 설정 삭제, 위임과 되묻기, 셸 계열(PR3) |
| 플러그인 호출 판정 | `ToolPolicyDecision`, `ConnectorPolicyService` | 돈만 승인(PR4), 작업 기록 쓰기(PR5) |
| 화면 조작 | `BrowserPageActs`, `McpBrowserTabTools`, `browser-image/service/page-read.ts` | 카드 없는 쓰기와 결제, 주문 넘기기(PR4). 쓰기 단계 기록(PR5) |
| 작업 기록 | 새 최상위 패키지 `worklog` | 저장, 봉인, 조회, 원문 지우기(PR5) |
| 비밀값 꺼내기 | `SavedLogins`, `ConnectorCredentials` | 꺼내기 전에 작업 기록을 쓴다(PR5) |
| 셸 명령 원문 전달 | fos-ctx `tool_guard.py` | 셸 계열 호출의 인자를 판정 질의에 함께 보낸다(PR5) |

`worklog` 는 `crypto`(데이터 key 봉인)와 `user` 의 정리 port(`UserPurgeParticipant`)만 쓰고 다른 도메인을 모른다. 층 순서(`TopLevelPackageOrder.ORDER`)에서 `hermes` 와 `browser` 사이에 넣는다. 쓰는 쪽(`browser`, `usage`, `orchestration`, `connector`)과 대화 정리(`chat.purge`)가 모두 그 위라 `worklog` 를 부를 수 있고 새 순환이 생기지 않는다.
그 자리에서는 `chat` 과 `usage` 를 부르지 못하므로, 대화의 공개 번호와 가린 원문은 부르는 쪽이 만들어 넘긴다.
새 서비스는 만들지 않는다. 새 테이블은 `work_log` 하나다. 바뀌지 않아야 하는 감사 기록이라 [`data-schema.md`](../../../../backend/docs/data-schema.md) 의 "테이블을 추가하는 기준" 에 맞는다.

## 인터페이스와 데이터

### PR1 주인 등급과 기본 켜기

- `AgentToolPolicy`: `OWNER_TOOLSETS` 에 `terminal`, `file`, `code_execution`, `image_gen`, `video_gen` 을 더하고 `ADMIN_TOOLSETS` 에서 뺀다. `vision` 은 이미 주인 등급이다. `SANDBOX_TOOLSETS` 와 `PRIVATE_ONLY_TOOLSETS` 는 PR2 전까지 그대로라 그룹 공개 에이전트에는 아직 켜지 못한다.
- 기본 켜기 경로. 첫 로그인 기본 비서, 사용자와 관리자가 등록한 에이전트, 플러그인 전문 에이전트는 같은 운영 기본 목록을 쓴다. 전문 에이전트는 연결을 붙이기 전에 도구를 켠다. 대시보드가 붙일 때의 셸 설정으로 스킬 설치를 정하기 때문이다. 셸 계열은 운영 기본 목록에 항상 포함되므로 `SpecialistAgentCreator` 는 플러그인 선언에 따라 목록을 바꾸지 않는다.
- 운영 기본 목록(`assistant.people.default-toolsets`). `PeopleProperties` 는 입력한 이름을 검사하고 빠진 셸 계열(`terminal`, `file`, `code_execution`)을 채운다. 목록이 비어 있어도 셸 계열은 들어간다(DECISION32). 설정 칸이 아예 없으면 기동을 멈춘다. 설정 파일의 기본값은 격리된 도구 전체다. 평가 사용자의 기본 비서(`EvaluationUserService`)도 같은 목록을 쓴다. 그룹 공개 에이전트에는 공개 범위가 허용하는 도구만 켠다.
- 실행 공간을 쓰지 못할 때는 실행 공간 도구를 빼고 나머지를 켠다. `FirstAgentCreator` 는 그림 만들기가 기본 목록에 있으면 재시도 목록에 올리고, Control Plane 이 실행 공간을 쓸 수 있을 때 그 도구를 다시 켠다(DECISION33). 새 에이전트에 빠진 다른 실행 공간 도구는 주인이 화면에서 켠다(REQ1).
- (2026-12-05 에 관리자 수정 경로는 없앴다. `AgentUserPurge.transferGroupAgents` 만 남았다) 주인 바꾸기: `AgentAdminService.update` 와 `AgentUserPurge.transferGroupAgents` 의 `requireOwnerChangeSafe` 를 지웠다. 실행 공간 주인 키는 지금처럼 주인이 있으면 `u<주인 번호>` 다. 주인이 바뀌면 에이전트 행을 잠근 트랜잭션 안에서, 거절될 수 있는 검사를 모두 마친 뒤 `AgentLifecycleService.rewriteSandboxForOwner` 가 실행 공간 도구가 켜진 경우 새 키로 `writeApiServerInSandbox` 를 부른다. plugin 은 도구 목록을 쓸 때 실행 공간 설정과 스크립트 스킬 마운트를 새 키로 다시 쓰므로 스킬은 따로 다시 올리지 않는다. 정책 밖이라 다시 쓰지 못하면 주인 바꾸기를 `AGENT_SANDBOX_UNAVAILABLE` 로 거절한다. 사진 계열만 켜진 에이전트도 같은 경로다. 사진 첨부는 실행 때 `sandboxOwner()` 로 고르므로 셸이 없는 에이전트는 다음 실행에 새 주인 것만 붙는다.
- 실행 공간 키를 바꾸는 쓰기(지금은 공개 범위 바꾸기)의 Hermes 쓰기와 커밋 사이: Hermes 를 먼저 쓰고 데이터베이스를 나중에 커밋하므로, 그 사이 옛 주인이 실행을 시작하면 새 주인의 공간을 본다. 커밋이 실패하면 Hermes 는 새 키, 데이터베이스는 옛 주인으로 남는다. 그래서 다시 저장할 목록을 먼저 읽고, 그 profile 의 새 Hermes 실행을 막은 뒤(`HermesProfileRunGate`, 막힌 profile 의 실행은 `HermesAgentRuntime` 이 `AGENT_BUSY` 로 거절한다) 쓴다. 트랜잭션이 끝나면 늘 푼다. 되돌려졌고 쓰기를 시도했으면 미리 읽은 목록을 옛 키로 다시 쓴 뒤 푼다. 읽기에서 실패했거나 정책 밖이라 거절돼 Hermes 가 바뀌지 않았으면 되돌리지 않는다. 막기는 메모리에만 있어 Control Plane 한 대 전제다.
  - 남는 창 하나: 막기 전에 접근 확인을 마치고 푼 뒤에 Hermes 로 보내는 실행이다. 접근 확인과 보내기 사이(같은 요청 안의 밀리초)에 주인 바꾸기 전체가 끝나야 생긴다.
  - 남는 창 둘: 바꾸기 전에 시작한 실행은 그 실행이 끝날 때까지 시작할 때의 공간을 쓴다. 옛 주인이 시작한 자기 실행이므로 새 주인의 파일을 보지는 않는다.
  - 남는 창 셋: 되돌리는 쓰기가 실패하거나 커밋 여부를 모르면(`STATUS_UNKNOWN`) 오류 로그(에이전트 번호, profile, 까닭)를 남기고 막기를 푼다. 그 에이전트를 아예 못 쓰게 두는 것보다 낫다고 코디네이터가 정했다. 그때 Hermes 는 새 키, 데이터베이스는 옛 주인일 수 있어 옛 주인의 실행이 새 주인의 공간을 본다. 다음 도구 저장(`AgentToolService` 가 데이터베이스의 `sandboxOwner()` 로 쓴다)이나 다음 주인 바꾸기가 키를 데이터베이스 기준으로 다시 쓴다. 오류 로그를 보면 관리자가 그 에이전트의 도구를 한 번 다시 저장한다.
- 데이터 마이그레이션(DML 파일 하나): `PRIVATE` 이고 주인이 있는 에이전트의 `pending_default_toolsets` 에 다섯 도구를 합친다. 선례는 `V20261105074418__agent_pending_default_toolsets_backfill.sql` 이다. 비밀값 요청 스킬이 있으면 `AgentPendingToolsets` 가 셸 계열 이름만 칸에서 비우고 알리지 않는다(터미널 기본 설계 PR3 과 같다). 그림과 영상 만들기는 비밀값 요청 스킬과 상관없이 켠다. 이 마이그레이션은 기준 스냅샷으로 합쳐 지워 git 이력에만 있다([ADR-20261216 / migration-baseline](../../../../backend/docs/adr/ADR-20261216-migration-baseline.md)).
- 화면: 도구 화면이 관리자 등급 항목을 `MEMBER` 에게 숨기지 않고 누를 수 없는 항목으로 그리며 "다른 사람의 데이터에 닿아 관리자만 켭니다" 한 줄을 붙인다. 셸 계열 확인 창과 `SHELL_RISK_MESSAGE` 의 "안전하게 분리되지 않은 에이전트" 문장을 지운다.
- [`docs/code-architecture.md`](../../../code-architecture.md) 의 "경계 없음" 3 은 파일 도구의 존재 확인을 "`file` 이 관리자 등급" 이라 받아들였다. 이 까닭을 "실행 공간이 있어야 켜지고 내용은 읽지 않는다" 로 고친다.

### PR2 그룹 공개 에이전트 전용 공간

터미널 기본 설계 PR4 를 그대로 쓴다. 다른 점은 둘이다.

- 주인 바꾸기는 PR1 이 이미 넣었다. 이 PR 은 공개 범위 변경(`changeVisibilityLocked`, 관리자 수정)의 키 바뀜만 더한다. `rewriteSandboxForOwner` 는 키가 그대로면 아무것도 하지 않아, 그룹 공개 에이전트의 주인 바꾸기와 사용자 정리의 넘기기는 Hermes 를 부르지 않는다.
- 그룹 공개를 비공개로 되돌려 에이전트 공간에서 나갈 때 끝나지 않은 실행이 있으면 `AGENT_BUSY` 로 거절한다. 꺼진 채 바꿀 때도 본다. 실행 시작(`ModelExecutionStart`)은 공용 범주도 공개 범위 바꾸기와 같은 에이전트 잠금 안에서 에이전트를 다시 읽어 권한을 보고 실행 줄을 만든다. 그래서 그룹 공개일 때 받아 둔 위임이나 turn 이 비공개로 바꾼 뒤 주인 공간에서 시작하지 않는다. 파일 넣기 도구도 호출 때 읽은 같은 행으로 요청자 권한과 공간 키를 판정한다.
- 꺼진 에이전트의 공개 범위 변경은 지금처럼 Hermes 를 부르지 않는다. 관리자 수정이 꺼진 에이전트를 켤 때 키와 상관없이 지금 키로 다시 저장해(`rewriteSandbox`) 꺼진 동안의 바뀜을 맞춘다.
- 만들기 직후 profile 틀 검사는 셸 계열도 계속 거절한다. 틀의 셸은 실행 공간 설정 없이 local 로 돌 수 있기 때문이다.
- 기동 작업(`AgentSandboxSweep`)이 옛 데이터로 셸이 켜진 그룹 공개 에이전트의 셸을 끄던 분기를 지운다. 그 에이전트는 에이전트 전용 공간 키로 다시 쓴다.
- 플러그인 연결을 뗄 때의 주인 키(`DetachTarget`)도 공개 범위를 함께 읽는다. 연결이 붙은 에이전트는 비공개라 지금 값은 바뀌지 않는다.
- 데이터 마이그레이션은 그룹 공개 에이전트의 `pending_default_toolsets` 에 셸 계열 셋만 더한다. 사진 계열은 그룹 공개에서 켜지 못한다(스펙 DECISION15). 그 뒤 공개 범위를 바꿔도 칸을 채우지 않는다(스펙 DECISION19).

### PR3 사람이 없는 실행

**시작 판정.** `ProactiveCheckReadiness.allowed` 은 아는 toolset, Control Plane MCP, 원본 조회, 붙은 플러그인 서버를 받는다. 시작을 막는 toolset 목록은 비어 있다. 도구를 켤 권한은 `AgentToolPolicy` 가 정한다.

**도구 판정.** 사람이 시작하지 않은 실행의 플러그인 호출은 읽기만 허용한다(아래 "제안만 하는 실행"). 사용자가 단추로 연 살펴보기는 승인 방식이 none 인 읽기와 쓰기를 허용한다. 살펴보기에서 승인이 필요하거나 사람이 연 대화 전용인 도구와 금융과 구매 도구는 거절한다. Control Plane 의 결과물 쓰기는 점검 대화의 폴더에만 허용한다.

**위임.** `AgentDelegationService` 는 위임 상한과 대상 에이전트의 권한 및 판정 plugin 을 확인한다. 브리핑과 비서 제안의 고른 맡길 곳 규칙은 유지한다. 기본 비서의 권한 밖 영역을 읽는 기억 정리와 프로필 처음 나누기는 격리한다.

**실행 중 막기.** `EventToolGuard` 는 서명한 실행을 풀고 권한 밖 기억을 읽는 실행의 외부 도구와 사람이 없는 실행의 되묻기(`clarify`)를 막는다. 그 밖의 도구는 허용하며 셸 명령과 파일 쓰기 전에 작업 기록을 남긴다.

**셸 사용 알림(2026-12-11 에 없앰).** 아래 셸 사용 알림과 PR3b 의 셸 횟수, 실행 기록 링크는 사용자 결정으로 없앴다. 셸 사용은 알림과 결과 글에 쓰지 않고 실행 기록에만 남는다([알림 스펙](../../proactive/attention/spec.md) DECISION25). 알림의 `deliver_after` 와 `EXECUTION` 갈 곳은 남아 있고, 미룬 알림은 아침 브리핑 알림이 쓴다. 아래는 그 전의 기록이다.

터미널 기본 설계 PR5 의 "셸 사용 수" 를 그대로 쓴다. 조용한 시간에 미루는 것과 횟수와 링크를 다는 곳은 아래 PR3b 가 정한다.

**PR3b 조용한 시간에 미룬 알림과 알림의 셸 횟수 (2026-12-06).** PR3 의 verify 가 짚은 둘을 나눈 후속이다(코디네이터 승인 2026-12-05).

- 결과가 남지 않은 사람 없는 실행의 셸 사용 알림이 조용한 시간(22시부터 07시 전, 서비스 시간대)이면 사라지던 것을, 조용한 시간이 끝나는 07시에 한 건 내도록 바꾼다(REQ7 "지금 규칙대로 미룬다" 는 버린다는 뜻이 아니라 미룬다는 뜻이다).
- 자리는 새 테이블이 아니라 `notification` 줄의 `deliver_after` 컬럼 하나다(사용자 결정 2026-12-06). 알림과 수명이 같아 새 테이블이 필요 없다. 이 컬럼이 차 있는 줄은 목록, 읽지 않은 수, 모두 읽음, SSE 사건, 웹 푸시, 기본 대화의 알림 줄 어디에도 나오지 않는다. 웹 푸시와 알림 줄이 모두 알림 저장의 커밋 뒤 사건(`NotificationCreated`)에서 나오므로, 미룬 줄은 그 사건을 내지 않는 것으로 둘을 함께 막는다.
- `NotificationReleaser` 가 1분마다 `deliver_after` 가 지난 줄을 한 줄씩 새 트랜잭션에서 잠그고 컬럼을 비운 뒤 보통 알림과 같은 사건을 낸다. 서버가 꺼져 있던 동안 지난 줄도 다음 주기에 나간다. 낸 줄은 컬럼이 비어 두 번 나가지 않는다.
- 알림에 셸 횟수와 실행 기록 링크를 단다. 알림의 갈 곳에 `EXECUTION` 종류를 더하고, 실행 기록 화면이 이미 루트 실행 번호로 주소를 만들고 요청자의 것만 열어 공개 식별자 없이 `target_execution_id` 컬럼에 번호를 둔다(`deliver_after` 와 같은 마이그레이션). 셸 사용 알림과, 셸을 쓴 사건 알림(본문에 횟수 줄), 매일 깨우기 보고(`CheckReport` 의 `shellCalls`, `executionId` 와 답의 마지막 줄)가 이 칸을 쓴다.
- 밤에 미룬 사건 알림은 바인딩 상태의 `deferred` 에 셸 횟수의 합과 셸을 쓴 마지막 실행의 루트 번호를 함께 두고, 아침 한 건에 합친 횟수를 쓰고 그 실행 기록으로 간다. 셸을 쓴 실행이 여럿이면 링크는 마지막 것 하나다.
- 사용자가 만든 예약 작업도 끝날 때 실행 트리의 셸, 파일, 코드 실행 호출을 센다. 완료나 실패 알림이 생기면 횟수를 붙이고 실행 기록으로 연결한다. 보고가 기본 대화에 남으면 답에도 횟수와 실행 기록 링크를 붙인다. 보고나 실패 알림이 없으면 조용한 시간이 끝난 뒤 셸 사용 알림 한 건을 낸다.
- 예약 작업보다 늦게 끝난 위임 결과를 전할 때도 원래 예약 작업의 루트 실행을 찾아 그때까지의 셸 호출 수를 보고에 붙인다.
- 단추로 연 먼저 살펴보기는 사람이 지켜보는 실행이라 셸 사용 알림을 내지 않는다.

**제안만 하는 실행.** 사람이 시작하지 않은 실행은 플러그인으로 바깥 서비스에 쓰지 않는다. 사건 실행, 아침 브리핑, 매일 깨우기, 비서 제안, 개인 지식 첫 채우기, 하루 정리, 예약 작업과 그 실행들이 맡긴 하위 실행이 모두 같다(사용자 결정 2026-12-25). 예약 작업의 허용받은 쓰기만 예외다.

- 서버는 실행 줄의 `view_only` 로 판정한다. 실행을 시작할 때 서버가 적는 값이라 요청 본문이나 모델이 정하지 못한다. `from_unattended_work` 는 쓰지 않는다. 그 값은 사용자가 단추로 연 살펴보기도 참이고, 실행을 만들기 전에 실패한 사람의 질문을 다시 시도한 답도 참이라, 사람이 시킨 쓰기까지 막는다.
- 위험도가 `READ` 가 아닌 도구는 승인 방식과 관계없이 `READ_ONLY_RUN` 으로 거절하고 승인 줄을 만들지 않는다. 선언 없는 도구는 읽기여도 막는다. `assistant.json` 이 없는 플러그인이 여기 든다. 거절 글은 읽기인지 알 수 없어 막았다고 알린다. MCP 서버가 스스로 낸 읽기 표시(`readOnlyHint`)는 바깥에서 온 값이라 허용 근거로 쓰지 않는다. 사용자가 읽기 도구로 표시하는 값은 아직 없다. `attended_only` 쓰기는 지금처럼 `ATTENDED_ONLY` 다.
- 거절은 모두 다음 할 일로 카드 제안을 준다. `follow_up_propose` 로 할 일에 남기고, 그 도구를 쓸 수 없거나 맡은 일이면 결과에 적는다. 이 도구는 플러그인 도구가 아니라 막지 않는다. 금융 준비 도구가 만드는 주문 승인 카드도 그대로다.
- 읽기 도구는 그대로 쓴다. 승인 방식이 none 이 아닌 읽기는 살펴보기 트리에서만 거절하고 예약 작업은 허용한다.
- 예외는 예약 작업의 발화 번호(`scheduled_run_id`)가 적힌 실행이 `scheduled_write` 로 선언한 도구를 부를 때다. 허용이 있으면 실행하고, 없으면 승인 줄을 만든다. 하위 실행에는 번호가 없다. 판정과 저장은 [예약 작업의 쓰기 허용 설계](../../proactive/scheduled-write-permission/design.md#판정)가 갖는다.
- 사용자가 제안 카드를 눌러 시작한 실행은 막지 않는다. 이미 돌던 일은 사용자가 답해도 계속 보기만 한다.
  - 할 일 카드, 비서 제안 카드, 선택 카드에서 고르면 사용자의 새 메시지로 도는 대화 실행이라 `view_only` 가 거짓이다.
  - 맡은 일이 올린 질문에 답하거나 계획 카드에서 시작을 눌러도 그 일의 실행은 참을 물려받는다. 손자, 다시 하기, 다시 시작한 서버가 이어 가는 실행, 결과를 전하는 답과 단추로 다시 전하는 답도 같다. 요약 길이를 고른 답이 그 일의 쓰기를 모두 열면 메일의 숨은 지시가 쓰기로 이어질 수 있어서다.
- 예약 지시를 사용자가 다시 시도한 답도 `view_only` 가 참이다. 다시 시도는 쓰기를 고른 것이 아니라 같은 지시를 한 번 더 돌리는 것이다. 예약 지시인지는 그 메시지의 `sent_parts.scheduled` 로 안다. 예약 작업이 띄운 카드를 그만둔 뒤의 마무리 답도 카드를 띄운 실행의 값을 물려받는다.
- 단추가 만든 글로 하던 일을 이어 가면, 그 글이 어느 실행에서 왔는지로 정한다. `SentOrigins` 한 곳이 새로 보낸 글과 다시 시도하는 질문을 같은 규칙으로 본다. 앞 실행이 요청자의 것이고 쓸 수 있는 실행임을 확인했을 때만 `view_only` 가 거짓이다. 확인하지 못하면 참이다.

  | 보낸 글 | `view_only` |
  | --- | --- |
  | 사용자가 직접 쓴 글, 제안의 "시작하기", 할 일의 "지금 하기", 지켜보기의 "이어서 하기" | 거짓. 사용자가 새 일을 고른 것이다 |
  | 카드의 "다 했어요" 와 브라우저 "돌려주기" | 카드를 띄운 실행의 값. 화면이 보낸 실행 번호는 요청자의 이 대화 실행일 때만 쓴다 |
  | 승인 카드의 "다시 시도" | 그 승인을 띄운 실행의 값 |
  | 브리핑 로그인 줄의 [이어 하기] | 참. 다시 읽기는 읽기 전용이다([브리핑 스펙](../../proactive/briefing-personalization/spec.md) DECISION34) |
  | 멈춘 일의 [이어 하기](브리핑과 할 일 보드) | 멈춘 자리를 낸 실행의 값. 여럿이면 하나라도 참일 때 참이다 |

  여러 글이 한 답으로 합쳐지면 하나라도 참일 때 전체가 참이다. 사람이 쓴 글이 함께 있어도 같다. 사용자가 이어서 새 메시지를 보내면 보통 대화다.
- 브라우저, 셸, 코드로 바깥 서비스에 쓰는 일은 이 판정을 지나지 않는다. 지시문(`UnattendedInstructions`)이 막는다([ADR-20261203 / unattended-tools](../../../adr/ADR-20261203-unattended-tools.md)).
- 제안의 내용은 정하지 않고 모델의 글로 받는다([`docs/code-architecture.md`](../../../code-architecture.md) 의 "모델 판단을 구조로 정하는 범위").

### PR4 돈만 승인

**플러그인 판정.** `ToolPolicyDecision.decide` 의 마지막 두 갈래(허락으로 통과, 그 밖은 승인 필요)를 "허용" 하나로 바꾼다. 앞 갈래는 그대로다.

- 연결 준비 안 됨, 선언 없음(`UNDECLARED`), `FINANCIAL`, `PURCHASE` 직접 호출의 `RISK_NOT_OPEN`, 사람이 없는 실행의 `ATTENDED_ONLY`, 읽기 경계의 `READ_ONLY_RUN`, 인자 상한은 지금처럼 거절한다.
- `DESTRUCTIVE` 를 `RISK_NOT_OPEN` 갈래에서 빼서 다른 쓰기처럼 허용한다(DECISION5). 실행한 것은 작업 기록에 남는다.
- 결과를 모르는 쓰기를 같은 재시도 식별자로 다시 보낼 때 사람이 다시 보던 분기(`grants.resendsUnknown`, [ADR-20261013 / unknown-retry-key](../../../adr/ADR-20261013-unknown-retry-key.md))도 지운다. 허락을 보지 않으므로 이 분기가 더는 하는 일이 없다. 같은 쓰기가 두 번 나갈 수 있고, 두 줄 모두 작업 기록에 남는다.
- 금융과 구매 도구는 `ConnectorFinancialIntake.intercept` 가 판정 앞에서 지금처럼 맡는다. 증권 주문의 금융 승인과 구매 승인 카드는 바뀌지 않는다.
- 쓰기를 허용한 살펴보기(`CheckBoundary.APPROVAL_ONLY`)의 승인 줄은 PR4 가 먼저 머지돼 PR3 이 "허용" 으로 바꿨다(`APPROVAL_ONLY` 갈래를 없앴다).
- 선언의 `approval`, `grantable`, `conversationGrantable`, `replacesPending` 은 manifest 형식에서 지우지 않는다. 플러그인 쪽 계약을 바꾸지 않기 위해서다. `grantable: false`(ADR-065 의 밖으로 나가는 도구)는 PR5 의 작업 기록 종류 "보내기" 를 정하는 데 쓴다.

**허락 거두기(REQ10).** DML 마이그레이션이 `grant_scope` 가 있고 `grant_revoked_at` 이 없는 `connector_action` 줄에 배포 시각을 채운다. 승인 카드에서 허락을 고르는 칸과 연결 화면의 허락 목록, 허락을 만드는 서버 경로를 지운다. 금융 승인은 허락을 만들지 않으므로 영향이 없다. 배포 때 남은 `PENDING` 카드는 그대로 두고 지금의 만료 규칙으로 닫힌다.

**화면 조작.** 이 PR 이 화면 조작의 카드를 없애고 넘기기 범위를 바꾼다(스펙 "범위" 의 순서 줄). [대화로 하는 서비스 연결 설계](../../connectors/chat-service-connection/design.md#pr7-화면-조작과-작업-기록) 의 PR7 은 이 PR 뒤에 머지되어 플러그인 결제 화면 판정을 더한다.

- 쓰기 단계와 화면 묶음 조작 도구가 승인 카드 없이 실행된다. 막는 사이트, 사람이 쥔 탭, "직접 할게요" 잠금, 비밀번호와 인증번호와 카드 칸에 넣지 않는 규칙은 그대로다.
- `browser-image/service/page-read.ts` 의 사람 몫 판정(`REASONS`)에서 `publish`, `delete`, `account` 를 빼고 돈이 나가는 `payment`(결제, 구매, 주문, 송금, 이체)만 남긴다. 증권 주문 단추를 잡도록 `매수`, `매도` 를 `payment` 에 더한다. 이름과 상관없이 양식 제출 단추를 `publish` 로 넘기던 규칙을 지운다. 양식 제출 단추는 이름이 `payment` 에 걸릴 때만 사람 몫이고, 나머지는 쓰기 요소로 카드 없이 누른다. 계정 탈퇴, 서비스와 구독 해지, 계정 설정 변경은 묻지 않고 누르고 작업 기록에 남긴다(스펙 DECISION29 개정, 사용자 2026-12-03).
- 모델은 일반 사이트의 결제나 증권 주문이라고 보거나 판단하기 어려운 단추에 `handoff_required: true` 를 주고, 서버는 그 표시나 자기 판정이 있으면 누르지 않고 지금의 넘기기 카드를 띄운다. `false` 로 서버 판정을 끄지 못한다.

### PR5 작업 기록

**PR5 를 셋으로 나눈다.** 운영 코드 줄 수 상한(1,500줄)에 맞추려고 나눴다(코디네이터 대리 2026-12-03). PR4 는 PR5a 만 기다린다. 묻지 않고 실행할 플러그인 쓰기와 화면 조작의 기록이 PR5a 에 들기 때문이다.

| PR | 범위 |
| --- | --- |
| PR5a | 테이블, 쓰기와 봉인, 결과 채우기, 대화와 사용자 정리, 플러그인 쓰기와 보내기, 화면 조작 쓰기 단계 |
| PR5b | 셸 명령(fos-ctx 인자와 새 서명)과 비밀값 꺼내기(저장한 로그인, 플러그인 연결 값, 90일 자르기 없애기) |
| PR5c | 조회 API 와 "작업 기록" 화면 |

**테이블 `work_log`.** 한 줄이 실행된 동작 하나다.

| 칸 | 뜻 |
| --- | --- |
| `id`, `public_id` | 번호와 화면용 공개 번호 |
| `user_id` | 그 동작을 실행한 실행의 사용자. 그룹 공개 에이전트면 요청한 사람이다. 외래 키로 사용자에 묶는다 |
| `agent_id`, `agent_name` | 그 실행의 에이전트와 그때 이름. 에이전트가 지워져도 이름은 남는다. 외래 키를 두지 않는다 |
| `conversation_public_id`, `execution_id` | 그 실행의 대화 공개 번호와 실행 번호. 쓰는 때 부르는 쪽이 넘긴다. 화면은 대화를 공개 번호로만 가리킨다(ADR-025). 지운 대화와 실행이 있어 외래 키를 두지 않는다. 사람이 카드에서 한 꺼내기처럼 실행이 없으면 비어 있다 |
| `kind` | `WRITE`, `SEND`, `BROWSER`, `SHELL`, `SECRET`. 화면의 고르기 칸이다 |
| `target` | 대상 서비스나 사이트. 플러그인 이름, 호스트, "실행 공간", 저장한 로그인의 사이트 |
| `summary` | 사람 말 한 줄. 아래 "요약" |
| `source_key` | 같은 동작을 두 번 쓰지 않게 하는 키. 아래 쓰기 계약 표의 "키" 칸이다. `user_id` 와 함께 유일하다 |
| `occurred_at` | 실행 직전 시각 |
| `result`, `result_at` | 비어 있으면 확인 중. `DONE`, `FAILED`, `UNKNOWN` 가운데 한 번만 채운다 |
| `raw_sealed`, `raw_key_id` | 인자 원문. 부르는 쪽이 [ADR-047](../../../../backend/docs/adr/ADR-047-도구-내용은-비밀값과-UUID를-가린-뒤-중계하고-저장한다.md) 의 가림을 거쳐 넘기고, `worklog` 가 사용자의 데이터 key 로 봉인한다. 64 KiB(UTF-8)를 넘으면 앞 64 KiB 와 전체 바이트 수, 전체의 SHA-256 을 남긴다. 비밀값 줄은 비어 있다 |
| `raw_erased_at` | 대화를 지워 원문을 지운 시각 |

**쓰기 계약.** `worklog` 의 `WorkLogWriter.record(entry)` 하나가 모든 줄을 쓴다. 부르는 쪽은 실행 직전에 부르고, 예외가 나면 그 동작을 하지 않고 실패로 답한다. 같은 `source_key` 가 이미 있으면 새 줄 없이 그 줄을 돌려준다.

| 동작 | 부르는 자리와 맥락 | 키 | 결과를 채우는 자리 |
| --- | --- | --- | --- |
| 플러그인 쓰기와 보내기(위험도가 `READ` 가 아닌 호출이 허용될 때) | `ConnectorPolicyService.decide` 의 줄 저장 트랜잭션 안. 맥락은 이미 푼 origin 실행이다. 기록이 실패하면 트랜잭션이 되돌려지고 막는 답을 준다 | `hook:` 과 `connector_action` 의 중복 키 | 실행 기록 hook(`run_trace.py`)이 그 도구 호출의 성공과 실패를 보낼 때 |
| 승인 카드로 실행한 플러그인 쓰기, 금융 주문, 구매 | 승인 트랜잭션에서 실행으로 넘기기 직전(`ConnectorActionApproval`, 금융은 `ConnectorFinancialApproval`). 맥락은 승인 줄의 origin 실행이다. 기록이 실패하면 승인이 되돌려지고 카드는 기다린다 | `connector-card:` 와 승인 줄 번호 | 실행 결과를 저장할 때. 실행이 끝난 뒤에 승인돼도 이 자리가 채운다 |
| 화면 조작 쓰기 단계 | `BrowserPageActs` 가 단계마다 CDP 를 부르기 직전. 맥락은 부르는 쪽(`McpBrowserTabTools` 의 요청자 실행, 승인 카드의 origin 실행)이 넘긴다 | 부르는 쪽이 넘긴 키와 단계 번호. 승인 카드는 `browser-card:` 와 승인 줄 번호, 카드 없는 도구(PR4)는 도구 호출 키다 | 그 단계가 끝날 때. 통신이 끊기면 `UNKNOWN` |
| 셸 명령과 실행 공간 파일 쓰기 | `EventToolGuard` 가 허용으로 답하기 직전. 맥락은 판정이 푼 실행이다. `ToolGuardController` 가 서명에 이미 든 `tool_call_id` 를 넘기게 한다. `EventToolGuard` 는 읽기 전용 트랜잭션이라 기록은 새 트랜잭션에서 커밋한다 | profile, 루트 session, session, `tool_call_id` 로 만든 키(`ConnectorActionKey` 와 같은 모양) | 실행 기록 hook |
| 저장한 로그인 꺼내기 | 다시 로그인 한 번(`BrowserRelogin` 이 `SavedLoginFill.fillAll` 을 부르는 한 번)에 줄 하나다. 아이디와 비밀번호가 다른 화면이어도 같은 줄이다. 맥락은 다시 로그인을 부른 쪽(에이전트 도구의 실행, 사람이 카드에서 누른 `LoginApprovals` 는 실행 없음)이 넘긴다. 소유자 목록의 아이디 보이기(`SavedLogins.username`)도 줄 하나다 | 다시 로그인마다 새로 만드는 번호 | 다시 로그인이 끝날 때 |
| 실행이 플러그인 연결 값을 꺼내기 | `ConnectorCredentials.redeem` 이 `secrets.open` 을 부르기 직전. 맥락은 표식의 실행이다. 이 메서드의 읽기 전용 트랜잭션을 푼다 | 표식의 해시 | 값을 돌려줄 때 |
| Control Plane 이 실행 밖 호출에 연결 값을 넣기 | `ConnectorBindingValues.forBinding` 이 값을 풀기 직전. 실행이 없고 요약은 "플러그인 호출에 연결 값을 넣었다" 다 | 요청마다 새로 만드는 번호 | 값을 넣을 때 |

연결 확인(`ConnectorVerifier`)과 붙이기 설치(`ConnectorBindingInstalls`)가 값을 여는 것은 기록하지 않는다. 사람이 화면에서 방금 넣은 값을 확인하거나 붙이는 동작이라 에이전트가 꺼낸 것이 아니다.

플러그인 호출의 종류는 선언이 `grantable: false` 면 `SEND`, 아니면 `WRITE` 다. 셸 계열 가운데 읽기만 하는 `read_file`, `search_files` 는 기록하지 않는다. 셸 사용 수(REQ7)는 지금처럼 모두 센다.
판정이 실행을 풀지 못한 셸 계열 호출은 그 session 이 Control Plane 대화의 것이면(`conversations` 에 그 session 이 있으면) 막는다. 등록하지 못한 자식이나 끝난 실행 뒤에 남은 호출이 기록 없이 실행되지 않게 하려는 것이다. 대화에 없는 session 은 Control Plane 밖에서 연 운영자 경로라 지금처럼 통과하고 기록하지 않는다.

**요약.** Control Plane 이 인자를 읽지 않고 만든다. 플러그인은 선언한 도구 제목과 플러그인 이름("Gmail 에서 메일 보내기를 했다"), 화면 조작은 호스트와 단계 종류("example.com 에서 글자를 넣었다"), 셸은 "실행 공간에서 명령을 실행했다", 비밀값은 "OO 의 저장한 로그인을 꺼냈다" 다. 받는 사람, 본문, 명령, 누른 요소 이름처럼 인자에서 온 것은 원문에만 둔다. 대화를 지우면 원문만 지우므로, 요약에 인자를 넣으면 사용자가 지운 내용이 남는다.

**셸 명령 원문의 전달.** fos-ctx 의 도구 판정 질의는 지금 도구 이름과 session 만 보낸다. 셸 계열 이름이면 본문에 `args` 를 JSON 문자열 칸으로 더한다. fos-ctx 가 한 번 직렬화한 글자 그대로를 보내고, 서명 버전을 올려 그 글의 SHA-256 을 서명에 넣는다. Control Plane 은 받은 글자를 다시 직렬화하지 않고 해시한다. 64 KiB 를 넘는 인자는 fos-ctx 가 앞 64 KiB 와 전체 바이트 수, 전체의 SHA-256 만 보내 질의 크기와 판정 시간 상한(`POLICY_TIMEOUT`)을 지킨다. Control Plane 은 v1 질의를 셸 밖 도구에만 받는다. 셸 계열 v1 질의는 작업 기록을 남길 수 없다는 안내로 막는다.

**바꾸는 길.** 저장소는 넣기, 결과 채우기(`UPDATE ... WHERE result IS NULL`), 대화의 원문 지우기, 사용자의 줄 지우기만 연다. 다른 패키지는 `work_log` 저장소를 쓰지 못한다(ArchUnit). 관리자 API 와 고치기, 지우기 API 를 두지 않는다.

- 대화 정리(`ConversationPurger`)가 그 대화의 `raw_sealed` 를 비우고 `raw_erased_at` 을 채운다. 같은 정리 단계 안에서 한다. 지운 대화의 다른 본문이 지워지는 때와 같아, 정리 전까지 원문이 남는 기간도 대화 본문과 같다. 화면의 "지운 대화" 표시는 `raw_erased_at` 으로 정한다.
- 사용자 정리(`UserPurger`)가 개인 데이터 지우기(`UserPurgeWriter.deletePersonalData`)에서 그 사용자의 줄을 지운다. 이 메서드는 사용자 줄을 지우기 직전에 한 번 더 불려, 그 사이 생긴 줄도 외래 키를 막지 않는다. 새 단계는 두지 않는다.
- 시간으로 지우는 작업은 두지 않는다.
- `SavedLoginHistory` 의 90일 자르기(`KEEP`)를 없앤다. 꺼내기마다의 줄은 작업 기록이 갖고, 이 칸은 저장한 로그인 화면의 날짜별 묶음을 유지한다. [일마다 브라우저](../../browser/browser-per-subtask/design.md)를 켠 뒤에는 시간당 시도를 기록하지 않는다.

**조회.** `GET /api/work-log` 는 요청자의 줄만 `occurred_at` 내림차순 커서로 주고 에이전트와 종류로 고른다. `GET /api/work-log/{publicId}/raw` 는 요청자의 줄일 때만 원문을 풀어 준다. 역할과 상관없이 남의 줄은 없는 것과 같은 404 다. 화면 "작업 기록" 은 줄마다 대화와 실행 기록으로 가는 링크를 둔다. 지운 대화와 실행은 링크 대신 "지운 대화" 로 보인다. 화면 자리와 메뉴 위치는 구현 계획에서 정한다.

## 실패와 일관성

**배포 순서.** 반드시 지킬 순서는 둘이다. PR 의 시작 조건과 머지 순서(PR1 위의 PR2, PR3, PR4 보다 먼저인 PR5, PR3 과 PR4 의 순서 없음)는 스펙의 "범위" 가 갖는다.

| 순서 | 까닭 |
| --- | --- |
| PR5 의 Control Plane 을 PR5 의 fos-ctx 보다 먼저 | 옛 Control Plane 에 새 질의를 보내면 서명이 맞지 않아 셸이 모두 막힌다. Control Plane 은 새 버전과 옛 버전을 모두 받는다 |
| PR5 를 PR4 보다 먼저 | 묻지 않는 실행이 생기기 전에 기록이 있어야 한다(스펙 DECISION28) |

**PR2 배포 뒤 되돌리기.** 이전 Control Plane 버전으로 되돌리기 전에 그룹 공개 에이전트의 셸 계열(셸, 파일, 코드 실행)을 먼저 끈다(사용자 결정 2026-12-04). 이전 버전은 그룹 공개 에이전트의 실행 공간 키를 주인 키로 계산해, 기동 작업이 셸이 켜진 그룹 공개 에이전트를 주인 공간으로 다시 쓴다. 그러면 그룹 사용자가 주인의 작업 폴더를 본다. 이전 버전의 코드는 바꿀 수 없어 코드로 막지 않는다. 실행 방법은 운영 저장소의 되돌리기 절차가 갖는다.

**기록과 실행의 원자성.** Control Plane 이 판정하는 동작은 기록 줄을 실행 전에 커밋하므로 실행이 일어났는데 줄이 없는 일은 없다. 예외는 fos-ctx 를 불러오지 못한 profile 이다. 그 profile 의 셸은 판정 없이 돌아 기록이 남지 않는다([`tool-hooks.md`](../../../../hermes/docs/contract/tool-hooks.md) 가 적은 plugin 적재 실패). 맡기기는 판정 plugin 이 있는 profile 에만 하고(PR3), 이 경우는 ADR 에 감당할 것으로 적는다. 반대로 줄이 있는데 실행이 일어나지 않을 수 있다(커밋 뒤 Hermes 가 호출을 버린 경우). 결과를 실행 기록 hook 으로 받는 줄(키가 `hook:` 으로 시작) 가운데 결과가 오지 않은 줄은 그 실행이 끝날 때 `UNKNOWN` 으로 채운다(실행 마무리 `ExecutionCompletionRecorder` 가 새 트랜잭션에서 채우고, 실패해도 실행 마무리는 남는다). 승인 카드와 화면 조작 줄은 실행이 origin 실행보다 늦게 끝날 수 있어 Control Plane 이 실행 결과로 채운다. 실행 기록 hook 은 도구 기록을 짧게 모아 보내므로, 실행 마무리가 그보다 먼저 오면 성공한 마지막 호출도 `UNKNOWN` 으로 남는다. 결과는 한 번만 채우므로 늦게 온 성공이 덮지 않고, 이 어긋남은 감수한다. 기동 정리, 오래 남은 실행 정리, 끝난 구매 기다림, 원고 저장 job 이 승인 줄을 끝낼 때도 같은 결과로 작업 기록을 채운다.

**같은 호출이 다시 올 때.** `source_key` 유일 제약으로 두 번째 줄을 만들지 않는다. 플러그인 판정의 다시 오기(`replayed`)는 앞 줄을 쓴다.

**봉인 실패.** 데이터 key 를 풀지 못하면 원문 없이 쓰지 않고 실패로 보아 실행하지 않는다(스펙 DECISION30). 원문이 길어 앞부분만 남기는 것은 실패가 아니다. 전체 길이와 SHA-256 이 남아 무엇을 실행했는지 대조할 수 있다.

**호환.** PR4 는 manifest 칸을 지우지 않아 플러그인 배포 묶음과 순서가 없다. PR5 의 옛 서명 수락은 운영에 새 fos-ctx 가 배포된 것을 확인한 뒤의 배포에서 뺀다(rule-66).

**경쟁.** 결과 채우기는 조건부 갱신이라 hook 과 실행 마무리가 함께 와도 먼저 온 쪽 하나만 남는다. 원문 지우기와 결과 채우기는 다른 칸이라 서로 덮지 않는다(rule-68).

## 검증 전략

| ID | 경계와 환경 |
| --- | --- |
| REQ1, REQ2, REQ3 | Control Plane 단위 테스트(`AgentToolPolicyTest` 의 등급, 만들기 경로마다 기본 도구 적용, 실행 공간 거절 때 나머지만 켬). 화면 단위 테스트(누를 수 없는 항목과 이유 한 줄, 확인 창 없음) |
| REQ4, REQ5 | 터미널 기본 설계의 검증을 쓴다. 주인 바꾸기는 사진 계열만 켜진 에이전트를 더한다. 실제 격리는 배포 뒤 운영 왕복 확인 |
| REQ6 | 시작할 때 아는 toolset 과 붙은 MCP 서버를 받는다. 실행 중에는 되묻기와 권한 밖 기억을 읽는 실행의 외부 도구를 막는다. 위임은 상한과 대상 권한, 판정 plugin 을 확인한다 |
| REQ7 | 터미널 기본 설계의 검증 |
| REQ8 | MySQL 마이그레이션 테스트와 다시 시도 작업 단위 테스트 |
| REQ9 | `ToolPolicyDecisionTest` 의 판정 표(돈 위험도와 거절 갈래는 그대로, 나머지 허용). `browser-image/service/page-read.ts` 브라우저 테스트(결제, 주문, 매수와 매도 단추만 사람 몫, 탈퇴와 해지 단추와 결제 문구가 없는 양식 제출 단추는 쓰기 요소). `McpBrowserTabToolsTest`(카드 없는 쓰기, `handoff_required` 와 서버 판정의 넘기기) |
| REQ10 | MySQL 마이그레이션 테스트(남은 허락이 거둬지고 거둔 줄은 그대로) |
| REQ11 | 사람이 시작하지 않은 실행(먼저 살펴보기, 아침 브리핑, 비서 제안, 하루 정리, 예약 작업)과 그것이 맡긴 실행은 승인 방식과 관계없이 플러그인 쓰기를 READ_ONLY_RUN 으로 막고 카드로 제안하게 한다. 예약 작업의 허용받은 쓰기는 예외다. 읽기는 그대로 쓴다. 사용자가 단추로 연 살펴보기는 승인 방식 none 의 쓰기를 허용한다 |
| REQ12 | 쓰는 자리마다 통합 테스트(실행 전에 줄이 있고, 기록 실패를 흉내 내면 실행하지 않음). fos-ctx 테스트(셸 계열 질의의 `args` 와 새 서명). Control Plane 의 옛 서명 수락 테스트 |
| REQ13 | 저장소 테스트(바꾸는 길 넷만 있음, ArchUnit), 대화 정리와 사용자 정리 통합 테스트 |
| REQ14 | API 테스트(합성 사용자 둘, 관리자도 남의 줄 404), 화면 단위 테스트 |

## 다른 기능의 규칙 변경

| 바뀌는 규칙 | 고칠 파일 | PR |
| --- | --- | --- |
| 도구 등급과 기본 켜기 | [`agent-skill`](../agent-skill/flow.md) 의 "에이전트 도구", [터미널 기본](../agent-tools/README.md) 기능 파일 | PR1 |
| 그룹 공개 전용 공간 | [`hermes/README.md`](../../../../hermes/README.md) 의 "셸 실행 공간" | PR2 |
| 먼저 살펴보기의 쓰기 설정, 위임, 되묻기, 제안 | [먼저 살펴보기](../../proactive/proactive/flow.md) 의 "시작 전 점검" 과 사건 실행 절 | PR3 |
| 아침 브리핑의 쓰기 카드 | [단일 대화 화면 스펙](../../chat/single-chat-ui/spec.md) REQ12 의 개정 줄 | PR3 |
| 플러그인 판정 표와 허락 | [플러그인 정책](../../connectors/connector-policy/flow.md) 의 "도구 호출 판정" 과 허락 절 | PR4 |
| 화면 조작의 사람 몫 | [에이전트의 내 브라우저 조작](../../browser/agent-browser/flow.md) 의 "사람 몫 자동 멈춤" | PR4 |
| 저장한 로그인 사용 기록 | [대화 안 로그인](../../browser/in-chat-login/README.md) 의 사용 기록 절, [서비스 연결 설계](../../connectors/chat-service-connection/design.md) 의 "PR2 저장한 로그인 꺼내기 기록" 은 PR5 가 먼저 머지되면 처음부터 작업 기록을 쓴다 | PR5 |
| 작업 기록 표 | [`data-schema.md`](../../../../backend/docs/data-schema.md) | PR5 |

이 설계 PR 은 스펙 DECISION11, DECISION29, REQ9 의 계정 탈퇴와 해지 문장, 서비스 연결 스펙과 설계의 같은 문장을 사용자 결정(2026-12-03 아침)으로 고친다.

## 결정 기록 연결

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 스펙 DECISION3, DECISION5, DECISION7, DECISION8, DECISION14 | domain-policy, areas: security | [ADR-20261203 / open-tool-tiers](../../../adr/ADR-20261203-open-tool-tiers.md) | `AgentToolPolicy`, 이 문서의 PR1, PR2 |
| 스펙 DECISION4, DECISION11, DECISION17, DECISION18, DECISION21, DECISION29 | domain-policy, areas: security | [ADR-20261203 / money-only-approval](../../../adr/ADR-20261203-money-only-approval.md) | `ToolPolicyDecision`, 이 문서의 PR4 |
| 스펙 DECISION9, DECISION16, DECISION20, DECISION23, DECISION24 | domain-policy, areas: security | [ADR-20261203 / unattended-tools](../../../adr/ADR-20261203-unattended-tools.md) | 이 문서의 PR3 |
| 스펙 DECISION25, DECISION26, DECISION27, DECISION30, 이 문서 DECISION1 부터 DECISION4 까지와 DECISION7 | architecture, areas: security, data | [ADR-20261203 / work-log](../../../adr/ADR-20261203-work-log.md) | 이 문서의 PR5, `data-schema.md` |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 작업 기록의 자리 | 새 테이블 `work_log` 하나. `connector_action` 과 `browser_saved_login.history` 를 넓히지 않는다 | 작성자 | 다섯 종류가 서로 다른 모듈에서 생기고 보관 규칙(사용자를 지울 때까지)이 셋 다 다르다. `connector_action` 은 승인 줄의 수명과 허락을 갖고, 저장한 로그인 기록은 날짜별 묶음이다. 바뀌지 않아야 하는 감사 기록이라 테이블 추가 기준에 맞는다 |
| DECISION2 | 요약에 인자를 넣는가 | 넣지 않는다. 요약은 선언한 제목과 대상으로 만들고 인자에서 온 것은 원문에만 둔다 | 작성자 | 대화를 지우면 원문만 지우는 약속(스펙 DECISION26)을 지키려면 요약이 대화 내용을 담으면 안 된다. 스펙의 "OO 에게 메일을 보냈다" 의 받는 사람은 원문을 펼치면 보인다 |
| DECISION3 | 기록하는 셸 계열 | 읽기만 하는 `read_file`, `search_files` 를 빼고 기록한다 | 작성자 | 스펙은 쓰기와 셸 명령을 남긴다. 읽기까지 남기면 한 번의 조사에 줄이 수십 개 생겨 쓰기를 찾기 어렵다. 셸 사용 수는 모두 센다 |
| DECISION4 | 불변을 지키는 장치 | 저장소가 여는 바꾸는 길 넷과 ArchUnit 검사. DB 트리거는 두지 않는다 | 작성자 | 관리자는 DB 에 직접 닿을 수 있어 트리거도 막지 못한다. 막을 대상은 코드 경로이고, 코드로 관리하는 곳을 줄인다는 사용자 원칙에 맞는다 |
| DECISION5 | 선언만 있는 도구의 `DESTRUCTIVE` | 카드 없이 실행하고 작업 기록에 남긴다. `RISK_NOT_OPEN` 에서 빼고 돈 위험도(`FINANCIAL`, `PURCHASE`)만 남긴다 | 작성자(위임) | 코디네이터가 2026-12-03 에 스펙 REQ9 로 대신 닫았다. 스펙 REQ9 는 돈이 나가는 동작 밖의 도구를 플러그인이 어떻게 선언했든 카드 없이 실행한다. 사용자는 계정 탈퇴와 해지까지 묻지 않고 기록으로 실행하기로 했다(2026-12-03). 이 위험도를 선언한 플러그인이 저장소에 없어 당장 바뀌는 동작은 없다 |
| DECISION6 | 쓰기 허용 값의 자리 | `ProactiveCheck.writesAllowed` 를 남기고 시작 종류로 채운다(`EVENT` 만 거짓). 브리핑의 읽기 경계는 플러그인 판정이 시작 종류로 따로 준다. 에이전트 컬럼과 화면 스위치만 지운다 | 작성자 | 이 값을 읽는 다섯 곳이 그대로라 PR3 이 작아진다. 브리핑을 거짓으로 두면 지금 브리핑이 쓰는 결과물 쓰기까지 막혀, 플러그인 쓰기만 막는 쪽을 골랐다 |
| DECISION7 | 셸 명령 원문을 받는 길 | fos-ctx 도구 판정 질의에 인자를 더한다 | 작성자 | 셸은 Hermes 실행 공간에서 돌아 Control Plane 이 실행 전에 볼 수 있는 길이 이 질의뿐이다. 실행 기록 hook 은 실행 뒤라 "기록하지 못하면 실행하지 않는다" 를 지키지 못한다 |
