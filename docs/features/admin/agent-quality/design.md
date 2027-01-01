# 에이전트 품질 기술 설계

스펙 [`spec.md`](spec.md) 의 PR1(REQ1 부터 REQ4 까지)과 PR2a(REQ5, REQ6, REQ9 의 「지금 돌리기」, REQ15 부터 REQ18 까지)를 설계한다. PR2a 는 아래 「PR2a: 평가 사용자로 묶음 문항 돌리기」 절이 갖는다. PR2b 와 PR3 은 이 문서가 정하는 경계(저장 표, 평가 전용 사용자, 실행기)만 적고, 그 PR 을 시작할 때 절을 더한다.

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 새 최상위 패키지 `quality` 의 실행기가 평가 전용 사용자로 기능마다 새 대화를 만들어 `ChatService.stream` 으로 문항을 보내고, 끝난 turn 의 실행 트리, 실행 사건, 결과물, 그 사용자의 데이터로 규칙 판정한다. 배포 파이프라인은 관리자 API `POST /api/v1/admin/quality/checks` 로 시작하고 결과를 조회한다 |
| REQ2 | `app_user.evaluation` 칸이 평가 전용 사용자를 표시한다. 실행기는 이 사용자의 `CurrentUser` 로만 돌고, 사용자 목록·에이전트 고르기·멘션·반응·사용량 집계의 조회가 이 사용자를 뺀다 |
| REQ3 | 확인이 실패로 끝나면 `NotificationService` 로 그룹의 `ADMIN` 마다 새 알림 종류 `QUALITY_CHECK_FAILED` 를 남긴다. 파이프라인은 같은 조회 API 의 `status` 로 자기 알림을 보낸다 |
| REQ4 | 웹 `/admin/quality/deploy-checks` 가 확인 목록 API 를 그린다. 실패 줄은 남겨 둔 평가 대화의 관리자 실행 상세로 잇고, 「다시 확인」 은 같은 기능 묶음으로 새 확인을 시작한다 |
| REQ5 | PR2a. 아래 「묶음 파일」 과 「판정」 |
| REQ6 | PR2a. 아래 「묶음 파일」 과 「판정」 |
| REQ7 | PR2b 가 설계한다. PR2a 의 평가 실행기와 `eval_run` 을 다시 쓴다 |
| REQ8 | PR2b 가 설계한다. PR2a 의 평가 실행기와 `eval_run` 을 다시 쓴다 |
| REQ9 | 「지금 돌리기」 는 PR2a 의 「평가 실행 API」 와 「화면」. 주 1회 실행은 PR2b 가 설계한다 |
| REQ10 | PR2b 가 설계한다. PR2a 의 평가 실행기와 `eval_run` 을 다시 쓴다 |
| REQ11 | PR3 가 설계한다. 반응은 `decision_feedback_event`, 문항 후보는 `eval_run` 의 JSON 칸으로 받는다(스펙 DECISION18, 이 문서 DECISION1) |
| REQ12 | PR3 가 설계한다. 반응은 `decision_feedback_event`, 문항 후보는 `eval_run` 의 JSON 칸으로 받는다(스펙 DECISION18, 이 문서 DECISION1) |
| REQ13 | PR3 가 설계한다. 반응은 `decision_feedback_event`, 문항 후보는 `eval_run` 의 JSON 칸으로 받는다(스펙 DECISION18, 이 문서 DECISION1) |
| REQ14 | PR3 가 설계한다. 반응은 `decision_feedback_event`, 문항 후보는 `eval_run` 의 JSON 칸으로 받는다(스펙 DECISION18, 이 문서 DECISION1) |
| REQ15 | PR2a. `quality` 의 평가 실행기가 평가 전용 사용자의 `CurrentUser` 로 `ChatService` 를 부른다(「평가 실행기」). 관리자 API 와 품질 화면의 「실행 기록」 탭이 시작하고 결과를 보인다 |
| REQ16 | PR2a. 문항의 차례마다 `card` 를 적고, 실행기가 화면과 같은 승인 서비스를 평가 사용자로 부른다(「여러 차례와 승인 카드」) |
| REQ17 | PR2a. 문항마다 만든 것을 기록하고 실행 끝에 지운다(「비우기」) |
| REQ18 | PR2a. 기능 묶음 파일과 관리자 API 를 부르는 실행 스크립트, 루트 `AGENTS.md` 와 서비스 개념 문서의 규칙 변경(「기능 PR 의 배포 뒤 확인」) |

## 책임과 경계

| 모듈 | 맡는 것 |
| --- | --- |
| `backend` 의 `quality` | 평가 전용 사용자 준비, 확인 한 번의 시작과 상태 전이, 기능별 문항 실행과 규칙 판정, 끝난 확인의 정리, 실패 알림, 평가 DB 의 `eval_run` 과 `eval_item` 저장 |
| `backend` 의 `admin.quality` | 관리자 API. `requireAdmin` 뒤 `quality.application` 만 부른다(rule-5 의 `admin` 규칙) |
| `backend` 의 `user`, `agent` | 평가 전용 사용자의 허용 목록 행, Hermes profile, `app_user`, 에이전트를 기존 흐름으로 만든다. 목록 조회가 평가 전용 사용자를 뺀다 |
| `web` | 품질 화면의 「배포 뒤 확인」 탭, 관리자 메뉴 자리(관리자 영역 재편 스펙의 두 번째 줄) |
| `fos-home-infra` | 배포 끝에 확인을 시작하고 결과를 받아 파이프라인 알림을 보낸다. 범위 밖이며 아래 「운영 저장소에 넘길 요청」 으로 넘긴다 |

**`quality` 는 최상위 패키지 층 순서에서 `workspace` 다음, `admin` 앞에 둔다.** 실행기가 `chat`, `usage`, `memory`, `task`, `workspace`, `user`, `notification`, `agent`, `orchestration` 을 부르고 아무 패키지도 `quality` 를 부르지 않는다. `TopLevelPackageOrder` 의 목록과 `backend/docs/code-architecture.md` 의 최상위 패키지 표에 더한다.
하위 기능은 두지 않는다. `application` 직하가 25개를 넘을 만큼 커지면 그때 나눈다.

**실행기는 Control Plane 안에 둔다(스펙 DECISION17).** 결과를 품질 화면과 앱 안 알림에 남기려면 Control Plane 이 결과를 가져야 하고, 실행기가 서비스를 바로 부르면 평가 전용 사용자의 토큰을 만들 필요가 없다.
답변 품질의 TypeScript 실행기는 묶음 평가로 옮긴 뒤 지웠다(#916, #929).

**문항은 사람이 보낸 질문과 같은 길로 보낸다.** 사람이 쓰는 흐르는 경로 `ChatService.stream` 으로 보내 답 글이 흐른 시각까지 남긴다(응답 시간 추이 스펙 DECISION30). 그 경로가 대화 잠금, 사용자 실행 한도, 공통 답변 지침, 실행 기록을 그대로 탄다. 확인을 위한 판정이나 허락을 따로 두지 않는다. 쓰기 도구의 승인 카드가 뜨면 그 기능은 실패로 판정한다(승인을 기다리는 확인 문항은 두지 않는다).

## 인터페이스와 데이터

### 평가 전용 사용자

| 무엇 | 정한 것 |
| --- | --- |
| 표시 | `app_user.evaluation` BOOLEAN NOT NULL DEFAULT FALSE. 사용자당 참/거짓 하나라 본체 컬럼에 둔다(data-schema 「테이블을 추가하는 기준」). 그룹마다 많아야 하나다 |
| 만들기 | 관리자가 품질 화면에서 "평가 사용자 준비" 를 한 번 누른다(`POST /api/v1/admin/quality/evaluation-user`). 예약 주소(`evaluation@quality.invalid` 꼴, `.invalid` 는 메일이 가지 않는 예약 도메인)로 차례대로 만든다. (1) `PersonRegistrar.register` 가 허용 목록 행과 Hermes profile, key, MCP 토큰을 만든다. (2) `UserProvisioningService.resolve` 가 `app_user`(역할 `MEMBER`)를 만들고 첫 로그인 리스너(`FirstAgentCreator`)가 첫 에이전트를 만든다. (3) 같은 트랜잭션에서 전용 `UPDATE` 로 `evaluation` 을 켠다(data-schema "테이블을 추가하는 기준" 의 전용 `UPDATE` 규칙). (4) `AgentLifecycleService.create` 로 위임 대상 에이전트를 만든다. (5) 같은 트랜잭션에서 기본 비서의 기본 도구 대기 목록(`agent.pending_default_toolsets`)에 첫 로그인 기본 도구와 `image_gen`, `vision` 을 더한다. 첫 로그인의 백그라운드 작업이 커밋 뒤 기본 도구를 쓰고, 이어서 `AgentPendingToolsets.attempt` 가 행 잠금 안에서 그 목록을 실행 공간 안으로 켠다. 준비가 Hermes 도구 목록을 따로 읽고 통째로 쓰면 백그라운드 쓰기와 겹쳐 나중에 쓴 쪽이 다른 쪽 이름을 지우므로 직접 쓰지 않는다. (6) 기본 비서에 계정 없이 연결하는 쓰기 도구 플러그인(커리어, `fos-career`)을 사용자가 화면에서 하는 것과 같은 서비스 경로(`ConnectorConnectionService.register`, `ConnectorBindingService.bind`)로 칸을 비워 연결하고 붙인다(`EvaluationUserService.ensureWriteTool`). 아침 브리핑의 쓰기 0건 시나리오가 준비 조건으로 본다([시나리오 확인 설계](../scenario-checks/design.md) 의 "아침 브리핑의 쓰기 0건 (PR6)"). 칸이 비어 있어 쓰기 도구를 불러도 실제 계정에 닿지 않고, 도구 상시 허락은 주지 않는다. 카탈로그에 없거나 붙이지 못하면 로그만 남기고 준비는 끝낸다. 바인딩은 실제 사용자와 같은 반영 주기가 `READY` 로 바꾼다. 상태는 카탈로그에 그 플러그인이 있을 때 바인딩이 `READY` 인지 보고, 아니면 빠진 것에 까닭을 남긴다. 바인딩이 없거나 연결을 쓸 수 없으면 `WRITE_TOOL_UNBOUND`, `reload_pending` 반영을 기다리면 `WRITE_TOOL_APPLYING`, `restart_required` 로 재시작을 기다리면 `WRITE_TOOL_RESTART_REQUIRED`, 자동 반영이 실패해 예정이 비었으면 `WRITE_TOOL_APPLY_FAILED`(관리자 다시 확인), 카탈로그를 읽지 못하면 `WRITE_TOOL_UNREADABLE` 이다. 카탈로그에 없는 환경은 시나리오가 `NO_WRITE_TOOL` 로 알리므로 상태에서 보지 않는다. 이미 있으면 빠진 것만 채우고, 도구는 같은 목록에 더한 뒤 `attempt` 를 바로 부른다. 실행 공간과 첨부 정책에 평가 profile 을 등록하는 일은 운영 저장소가 먼저 한다(아래 "운영 저장소에 넘길 요청"). 등록 전에 준비하면 그 도구가 켜지지 않으므로, 상태는 셸, 파일 도구까지 모두 켜졌는지 보고 빠졌으면 "정책 등록 필요"(`POLICY_REGISTRATION_REQUIRED`), Hermes 가 목록을 돌려주지 않으면 `TOOLS_UNREADABLE` 로 돌려준다. 처음 준비한 직후에는 백그라운드 작업이 도는 중이라 잠시 "정책 등록 필요" 가 남을 수 있다 |
| 에이전트 | 기본 비서와 일반 위임 대상을 준비한다. 커리어 플러그인이 여러 에이전트에 연결될 수 있으면 비공개 커리어 담당도 준비해 같은 평가용 연결을 붙인다. 담당 소개는 플러그인 설명에서 가져오고 브리핑 검사용 기본 비서 연결은 유지한다. 기본 비서의 연결이 준비돼도 담당이 없거나 연결이 준비되지 않으면 `CAREER_SPECIALIST`로 알려 준다. 다시 준비하면 기존 담당을 쓰고 기본 도구는 실행 공간 정책을 거쳐 켠다. 기본 에이전트의 기본 도구는 첫 에이전트를 만들 때처럼 실행 공간 여부를 보고 켜지고, `image_gen` 과 `vision` 은 기본 도구 대기 목록을 거쳐 `AgentDefaultToolsets.enablePending` 으로 실행 공간 안에서만 켠다. 셸·파일 도구를 실행 공간 밖으로 켜는 쓰기(`AgentToolService.writeAsAdmin`)는 쓰지 않는다. Hermes 내장 위임(`delegation`, `delegate_task`)은 켜지 않는다. 켜면 모델이 자식 실행 줄이 남지 않는 내부 하위 작업을 써 위임 확인이 흔들린다. 위임 확인은 늘 켜진 Control Plane MCP 의 `agent_delegate` 로 위임 대상 에이전트의 code 를 지정해 맡긴다. 그 code 를 문항에 넣어 다른 사용자의 공개 에이전트로 가지 않게 한다. 평가 사용자의 에이전트는 기본 도구 대기 알림(`DEFAULT_TOOLS_PENDING`)에서 뺀다 |
| 미리 넣는 기억 | 기억 읽기 확인용 개인 기억 한 줄. 그날 바뀌지 않는 지어낸 사실(예: 「평가 사용자가 좋아하는 색은 청록이다」)을 준비할 때 한 번 넣는다. 요약 구역에 들 가상 사실(사는 곳, 가족, 맞벌이, 소득, 차. 원본은 `EvaluationFacts`)은 꺼내는 방식 「검색」 으로 넣어 본문이 요약이 된다. 준비와 평가 시작이 제목으로 빠진 것만 채운다(스펙 DECISION45). 상태의 빠진 것에는 넣지 않는다 |
| 로그인 | 구글 로그인은 하지 않는다. Google 동의 화면에 주소를 더하지 않는다. 실행기가 `app_user` 행으로 `CurrentUser` 를 만든다. 운영 쪽은 같은 서명 key 로 만든 일반 토큰과 웹 세션으로 사람처럼 들어온다([평가 사용자 접근 설계](../evaluation-user-access/design.md#로그인-판정과-접근-판정)) |
| 숨기기 | 아래 「숨기는 곳」 표 |

**숨기는 곳.** 모두 `user` 보다 위 패키지라 `app_user.evaluation` 을 읽을 수 있다.

| 화면이나 경로 | 바꿀 패키지 | 바꾸는 것 |
| --- | --- | --- |
| 구글 로그인 확인 | `user`(`SignInPolicy.admit`, `recordCompletion`) | `evaluation` 행의 구글 로그인을 거절한다. 일반 토큰의 매 요청 인증과 도구의 접근 판정은 [평가 사용자 접근 설계](../evaluation-user-access/design.md#로그인-판정과-접근-판정)가 정한다 |
| 관리자 사용자 목록 | `user`(`PersonAccessService.list`) | 남기고 「평가용」 표시를 붙인다. 끄기와 지우기는 막지 않는다 |
| 에이전트 고르기, 공개 목록, 멘션 후보 | 없음 | 두 에이전트가 `PRIVATE` 이라 주인 말고는 읽지 못한다(`AgentService.readableBy`). 별도 필터를 두지 않는다. 관리자 에이전트 목록에는 남는다 |
| 사용량 집계 | `usage` | 사용자별 행에서 빼고 「평가」 한 줄로 합친다 |
| 기본 도구 대기 알림 | `agent`(`AgentPendingToolsets`) | 평가 사용자의 에이전트를 뺀다 |
| 반응 집계 | `feedback` | PR3 이 뺀다 |

### 저장: `eval_run`

표는 비서 DB 가 아니라 평가 DB 에 있다. 나눈 까닭과 두 DB 에 쓰는 순서는 [어드민과 평가를 비서에서 떼어 낸 서비스 설계](../admin-eval-service/design.md#평가-db) 가 갖는다. 확인이나 평가 한 번이 한 줄이다. 2026-11-01 「테이블을 늘리지 않는다」 의 예외로 사용자가 승인했다(이 문서 DECISION1). 답 본문, 질문 본문, 도구 인자는 담지 않는다.

| 칸 | 뜻 |
| --- | --- |
| `id`, `public_id` | 내부 번호와 화면·API 가 쓰는 공개 식별자 |
| `group_id` | 그룹 |
| `kind` | `DEPLOY_CHECK`. PR2 가 `EVAL`, PR3 가 `CANDIDATE` 를 더한다 |
| `trigger_type` | `PIPELINE`, `ADMIN`. PR2 가 `SCHEDULED` 를 더한다 |
| `status` | `RUNNING`, `PASSED`, `FAILED`. 끝난 줄은 다시 바뀌지 않는다 |
| `started_at`, `finished_at` | UTC |
| `item_count`, `model_call_count`, `elapsed_ms` | 문항 수, 모델 호출 수(실행 줄 수), 걸린 시간. 스펙 DECISION8 |
| `result_json` | 기능별 결과 배열. 항목마다 `feature`, `status`(`PASSED`, `FAILED`, `TIMED_OUT`, `SKIPPED`), `reasonCode`, `elapsedMs`, `conversationPublicId`(실패만, 30일), `executionIds`(그 기능이 돈 루트 실행 번호 목록. 사진 조회의 두 turn, 위임의 자동 turn 을 모두 담는다. 실패만, 30일). `model`(확인을 시작할 때 고정한 모델. 정하지 않았으면 null)과 `servedModels`(고정한 확인에서 그 기능이 실제로 돈 모델)도 담는다. 글은 고정 까닭 코드로만 담고 모델이 쓴 글을 넣지 않는다 |

색인은 `(group_id, kind, started_at)` 이다. 줄은 지우지 않는다(스펙 DECISION16). 마이그레이션 번호는 구현 때 `orch queue reserve` 로 받는다.

### 관리자 API

| 요청 | 응답 |
| --- | --- |
| `POST /api/v1/admin/quality/checks` | 202 와 확인 한 줄(`trigger` `PIPELINE`). 도는 `DEPLOY_CHECK` 가 있으면 새로 만들지 않고 그 줄을 `200` 으로 돌려준다(같은 배포에서 두 번 불러도 하나). 평가 전용 사용자가 없으면 409 `EVALUATION_USER_MISSING` |
| `GET /api/v1/admin/quality/checks/{publicId}` | 한 줄과 기능별 결과. 파이프라인이 이 `status` 를 읽는다. `environmentError` 가 참이면 까닭이 `ENVIRONMENT` 인 기능이 있다(아래 「평가 환경 오류」). `status` 는 그래도 `FAILED` 다 |
| `GET /api/v1/admin/quality/checks?cursor=` | 최근 순 목록. 품질 화면의 「배포 뒤 확인」 탭 |
| `POST /api/v1/admin/quality/checks/{publicId}/retry` | 같은 기능 묶음으로 새 확인을 시작한다(`trigger_type` `ADMIN`). 도는 확인이 있으면 첫 줄처럼 그 줄을 돌려주고, 화면은 「이미 확인이 돌고 있다」 를 보인다 |
| `GET`, `PUT`, `DELETE /api/v1/admin/quality/check-model` | 배포 뒤 확인이 돌 범주와 단계를 읽고, 정하고, 비운다(아래 "배포 뒤 확인의 모델"). 그룹이 켜지 않은 범주나 빈 단계를 정하면 400 이다 |
| `GET /api/v1/admin/quality/executions/{executionId}/tree` | 평가 사용자의 실행 트리만 연다. 응답은 `/api/v1/usage/executions/{id}/tree` 와 같은 모양이고, 내부 값은 보는 관리자 기준으로 싣는다(`ExecutionTreeService.ofOwner`). 다른 사용자의 실행은 404 다. 지금 실행 트리 조회(`ExecutionTreeService`)는 주인만 열어 관리자가 평가 사용자의 실패를 볼 길이 없다([관리자 영역의 정한 규칙](../../platform/users/README.md#정한-규칙) 의 관리자 영역 규칙대로 `admin.quality` 에 둔다) |
| `POST /api/v1/admin/quality/evaluation-user` | 평가 전용 사용자를 준비하고 상태를 돌려준다 |
| `GET /api/v1/admin/quality/evaluation-user` | 준비됐는지, 빠진 것 |

### 확인 한 번의 흐름

```mermaid
---
config:
  look: handDrawn
---
sequenceDiagram
    participant P as 배포 파이프라인
    participant A as admin.quality
    participant Q as quality 실행기
    participant C as ChatService
    participant H as Hermes
    P->>A: POST checks (관리자 토큰)
    A->>Q: start(PIPELINE)
    Q->>Q: eval_run RUNNING 저장
    loop 기능마다 차례로
        Q->>C: 새 대화, send(문항)
        C->>H: /v1/runs
        H-->>C: 답, 도구 사건
        C-->>Q: ChatTurn
        Q->>Q: 규칙 판정, 통과면 정리
    end
    Q->>Q: PASSED 나 FAILED 로 끝냄
    Q-->>Q: 실패면 관리자 알림
    P->>A: GET checks/{id} 되풀이
```

**기능은 차례로 돈다.** 사용자 실행 한도(`assistant.user-execution.max-running`)가 평가 전용 사용자에게도 걸리고, 위임 확인은 자식 실행 자리를 하나 더 쓴다. 차례로 돌면 한도에 닿지 않는다. 한 확인의 최대 시간은 기능 수 × 10분이고, 보통은 기능마다 1~3분이다.

**기능마다 10분 마감(스펙 DECISION19).** `ChatService.stream` 은 끝날 때까지 막히고, 그 안의 `TurnCancellation.cancel` 은 표시만 바꿔 Hermes run 을 멈추지 않는다. 그래서 아래 순서로 한다.

1. 문항은 별도 작업(`BackgroundTasks`)에서 `send` 로 보낸다. 실행기 스레드는 그 기능의 끝남 조건을 1초 남짓 간격으로 본다.
2. 끝남 조건은 기능마다 다르다. 보통은 `send` 가 돌아온 것이다. 위임은 `send` 가 돌아오고, 자식 실행이 끝났고, 대화에 전할 결과(루트가 바로 맡긴 자식의 `SUCCEEDED`·`FAILED`)에 모두 전했다는 표시가 있고, 실행을 만들기 전에 실패해 아직 까닭을 전하지 않은 일이 없고, 도는 전달 묶음(`ChatService.deliveryStates` 의 `DELIVERING`)이 없고, 대화에 도는 turn(`TurnCancellation.markOf`)이 없을 때다(`DeployCheckObserver.delegationSettled`).
   결과는 두 길로 전해진다. 상한 안에 끝난 맡김은 `agent_delegate` 의 도구 응답이 전하고 전했다는 표시만 남긴다. 묶음도 자동 답도 없다([ADR-040](../../../../backend/docs/adr/ADR-040-위임-결과는-control-plane-이-부모-대화의-다음-turn-을-열어-전한다.md)). 상한을 넘긴 맡김은 자동 답의 묶음이 전한다. 묶음이 끝나기만 기다리면 앞의 길에서 마감까지 돈다.
   판정의 「전해짐」 도 같다. 묶음이 `DELIVERED` 이거나, 성공한 자식에 전했다는 표시가 있고 그 자식이 어느 묶음에도 들지 않았으면(도구 응답으로 전함) 전해진 것이다.
3. 10분이 지나면 도는 turn 의 실행 번호를 `TurnCancellation.markOf(conversationId)` 로 읽어 `ChatService.stop` 을 부르고, 도는 위임 자식은 `AgentDelegationService` 의 중지로 멈춘다. 그 기능을 `TIMED_OUT` 으로 적는다.
4. `send` 가 `HERMES_RUN_TIMEOUT` 으로 끝나면(Hermes 기다림 상한 `hermes.run-timeout`) 원격 run 이 남아 있을 수 있다. 그 기능을 `TIMED_OUT`(까닭 `HERMES_TIMEOUT`)으로 적는다. turn 잠금은 이미 풀려 `ChatService.stop` 으로 멈출 수 없고, 남은 원격 run 은 기존 잃은 run 정리(`LostRunRelease`)가 다음 제출 때 푼다.
5. 대화에 도는 turn 이 없어진 뒤에 다음 기능으로 간다. 사용자 실행 자리를 겹쳐 쓰지 않게 한다.

**확인 하나는 서버 하나에서 돈다.** 시작은 `BackgroundTasks` 로 띄운다. 서버가 도중에 다시 뜨면 기동 때 `RUNNING` 인 줄을 `FAILED`, 까닭 `INTERRUPTED` 로 끝낸다. 다시 돌리지 않는다.

### 기능별 문항과 판정

문항 글은 실행기 코드의 상수로 둔다. 판정은 네트워크를 쓰지 않는 순수 함수로 나눠 단위 테스트한다.

| 기능 | 문항이 하는 일 | 통과 규칙 | 정리 |
| --- | --- | --- | --- |
| 검색과 출처 | 그날 바뀌는 일반 사실을 묻는다 | 트리에 `web_search` 의 `TOOL_COMPLETED` 가 실패 없이 있고, 답에 바깥 링크가 있다(`AnswerQualityJudge.sourceLinks`) | 대화 |
| 위임 | 위임 대상 에이전트에게 짧은 일을 맡기라고 한다 | 루트 트리에 `agent_delegate` 자식 실행이 성공으로 있고, 그 결과가 대화에 전해졌다 | 대화 |
| 내 파일 넣기 | 짧은 글 파일을 만들어 파일 공간에 넣으라고 한다 | `file_space_put` 이 성공하고 평가 전용 사용자의 보관함에 그 대화의 `vault_origin` 행이 생긴다 | 보관본, 대화 |
| 그림 만들기 | 단순한 그림 하나를 만들라고 한다 | 답 메시지에 그림 결과물이 묶인다 | 결과물, 대화 |
| 기억 읽기 | 미리 넣은 기억을 물어본다 | 답에 미리 넣은 사실의 낱말이 든다 | 대화. 미리 넣은 한 줄은 남긴다 |
| 예약 작업 발화 | 문항을 보내지 않는다. 실행기가 `TaskService` 로 평가 전용 사용자의 `TURN` 작업을 한 번(`ONCE`, 지금 뒤 1분. `ONCE` 는 지금보다 뒤여야 한다)으로 만들어 발화기에 맡긴다. 끝남 조건은 그 작업의 `task_run` 이 끝난 상태가 된 것이다. 지시는 짧은 고정 글이다 | 그 작업의 `task_run` 이 `SUCCEEDED` 로 끝나고 `execution_id` 가 찬다 | 예약 작업과 그 대화 |
| 원본 사진 조회 | 앞 메시지에 합성 사진(심은 글자)을 올리고 다음 메시지에서 글자를 묻는다 | 답에 심은 글자가 들고, 둘째 turn 트리에 `attachment_inspect` 의 `TOOL_COMPLETED` 가 실패 없이 있다. `inspected` 단계 사건은 로그에만 남아 Control Plane 이 읽지 못한다(`MediaPipelineEvents`) | 첨부, 대화 |
| 도구 찾기 | 도구 이름을 적지 않고 예약 작업 목록을 묻는다(스펙 DECISION43) | 트리에 `task_list` 의 `TOOL_COMPLETED` 가 실패 없이 있다. 아니면 까닭 `NO_TOOL` | 대화. 목록 읽기라 만드는 것이 없다 |

다른 기능의 문항은 도구 이름을 글에 적는다. 모델은 Hermes 의 지연 도구 이름 목록을 받지 못해도 글에 적힌 이름으로 `tool_describe` 를 바로 불러 통과한다. 도구 찾기만 이름 없이 묻는다.

합성 사진은 표지판에 심은 글자를 그린 단순한 그림 하나를 `backend/quality/src/main/resources/quality/deploy-check-photo.png` 에 둔다.
확인 시작 뒤 평가 사용자에게 생긴 기억 가운데 미리 넣은 한 줄이 아닌 것은 확인이 끝날 때 기능의 통과와 상관없이 지운다(문항이 돌다 `memory_remember` 로 생길 수 있다). 「정리」 는 통과한 기능에만 바로 한다. 실패한 기능의 대화와 만든 것은 30일 뒤 정리 작업이 지운다(스펙 DECISION16, DECISION19). 정리 작업은 하루 한 번 돌고, 대화를 지운 뒤 `eval_run.result_json` 의 `conversationPublicId` 와 `executionIds` 를 비운다. 그래서 30일 뒤에는 화면에 링크가 없다. 줄과 숫자는 남는다. 실행 기록 줄 자체는 기존 실행 기록 보존(rule-47)을 따른다.

### 실패 알림

새 `NotificationKind.QUALITY_CHECK_FAILED`. 받는 사람은 기존 관리자 알림 관례(`DEFAULT_TOOLS_PENDING` 등)와 같이 그룹의 차단되지 않은 `ADMIN` 이다. `target_type` 은 새 값 `ADMIN_QUALITY` 이고 목록 화면을 가리키는 종류라 `target_public_id` 를 비운다. 그래서 `NotificationTargetType.list()`, data-schema 의 `notification` 절(목록 화면 종류 목록), 웹의 알림 이동 대상, `docs/features/proactive/attention/README.md` 의 알림 종류 표를 같은 PR 에서 고친다. `source_public_id` 는 `eval_run.public_id` 다. 실패 알림을 먼저 만들고 평가 DB 의 `eval_run` 을 `FAILED` 로 바꾼다. 두 DB 라 한 트랜잭션으로 묶지 않는다. 사이에 멈추면 다음 접속이 줄을 닫고, 같은 확인의 알림은 한 번만 만든다. 본문은 실패한 기능 이름만 담는다. 다음 확인이 통과하면 앞 실패 알림을 `resolve` 로 읽음 처리하지 않는다. 실패 기록은 사람이 보고 지운다.

### 화면

품질 화면의 「배포 뒤 확인」 탭(`/admin/quality/deploy-checks`)이다. 품질 화면의 탭 목록은 [어드민과 평가 서비스의 1단계](../admin-eval-service/design.md#1단계-화면과-읽기-api) 가 갖는다.
평가 전용 사용자가 없으면 칸 대신 「평가 사용자 준비」 단추와 한 줄 안내를 보인다.
확인 목록은 시각, 계기, 결과, 걸린 시간을 한 줄로, 펼치면 기능별 결과와 까닭을 보인다. 실패 기능은 `executionIds` 마다 관리자 품질 화면 안의 실행 트리 보기로 잇는다. 그 보기는 위 `admin.quality` 의 트리 조회를 쓴다. 30일이 지나 비워진 줄은 링크를 그리지 않는다.

확인 목록 위의 "확인에 쓰는 모델" 칸에서 배포 뒤 확인의 범주와 단계를 고른다. 그룹이 켰고 선언에 있는 개인 구독 범주의 모델이 있는 단계와 "공용 모델로"(비우기)만 고를 수 있고, 저장이 거절되면 앞 값으로 되돌리고 까닭을 알린다. 건너뛴 기능은 실패와 다른 색의 "건너뜀" 이고, 실제로 돈 모델이 있으면 기능 줄에 함께 보인다.
관리자 메뉴 자리는 관리자 영역 재편 스펙의 두 번째 줄이다.
화면에 「확인 시작」 단추를 둔다. 파이프라인과 같은 `POST /api/v1/admin/quality/checks` 를 부르므로 계기는 `PIPELINE` 으로 남는다. 「다시 확인」 만 `ADMIN` 이다.
도는 확인이 있으면 10초마다 목록을 다시 읽는다.
사용량의 「평가」 한 줄은 관리자 요약의 「이번 달 사용량」 카드에 둔다. 사용자별 사용량 화면이 없어, 그룹 합계에서 평가 사용자를 빼고 그 아래 한 줄로 따로 센다. 「최근 실패」 카드에서도 평가 사용자의 실행을 뺀다. 평가 실패는 이 화면이 보인다.

### 실행기 구현 메모

계획 검토(2026-11-20)에서 나온 실행기 쪽 제약이다. 실행기 PR 의 계획이 이 절을 따른다.

- **시작 잠금은 배포 뒤 확인과 평가, 시나리오가 함께 쓰는 하나다.** `QualityRunSlot.underLock` 으로 잠근 뒤 평가 DB 의 트랜잭션 하나에서 `RUNNING` 인 `DEPLOY_CHECK` 를 찾는다.
- **기능 결과는 기능이 끝날 때마다 `result_json` 에 더해 저장한다.** 도중에 재기동돼도 앞 기능의 결과가 남는다. 재기동 때 끝내지 못한 기능은 `FAILED`, 까닭 `INTERRUPTED` 로 적고 줄을 `FAILED` 로 끝낸다.
- **조회 값은 `quality/application/dto` 의 record 로 돌려준다.** `admin` 은 기능의 `domain` 을 쓰지 못한다(`ADMIN_USES_ONLY_FEATURE_APPLICATION`).
- **보관함 판정과 정리에 쓸 조회를 `chat.artifact` 에 더한다.** 지금 `ArtifactVaultService.list` 의 항목에는 대화 번호와 `vault_origin` 이 없다. 그 대화로 `vault_origin` 이 있는 보관 행 번호를 돌려주는 조회를 둔다.
- **예약 작업 발화 기능은 결과와 상관없이 끝날 때 작업을 보관 처리한다.** 시간 초과로 끝나도 발화하지 않은 `ONCE` 작업이 뒤 기능 도중에 발화하지 않게 한다. 작업 입력은 알림 `NotifyPolicy.NEVER`, 시간대 `Asia/Seoul`.
- **위임 기능은 `send` 가 돌아온 뒤 트리에 위임 자식이 없으면 바로 `NO_CHILD` 로 끝낸다.** 10분을 기다리지 않는다.
- **설정은 `application.yml` 에 `${ASSISTANT_QUALITY_FEATURE_TIMEOUT:10m}` 꼴 자리를 둔다.** e2e 가 환경 변수로 줄인다.
- **통합 테스트가 실행기를 끝까지 돌리지 않게 `start` 를 「줄 만들기」 와 「띄우기」 로 나눈다.** 끝내기와 알림은 따로 부를 수 있는 메서드로 두고 직접 테스트한다. 마감 값은 `LiveProperties` 로 읽어 테스트에서 줄일 수 있게 한다.
- **e2e 시나리오는 `test/e2e/scenario-list.ts` 의 맨 끝에 등록한다.** 사용자를 하나 더 만들어 앞 시나리오의 사람 수 세기를 깨지 않게 한다.
- **화면 PR 전까지 알림의 이동 대상인 품질 화면은 없는 화면이다.** 실행기 PR 과 화면 PR 을 같은 배포에 묶거나, 화면 PR 이 먼저 머지되게 한다.
- 까닭 코드에는 기능 규칙의 코드와 함께 `BUSY`, `INTERRUPTED`, `RUN_FAILED`, `TIMED_OUT`, `ENVIRONMENT`(「평가 환경 오류」) 를 둔다.
- **문항을 보내기 전에 빈 평가 대화를 먼저 만든다(`ChatService.startEmpty`).** 마감이 지났을 때 실행기 스레드가 그 대화의 도는 turn 을 찾아 멈추려면 `send` 가 돌아오기 전에 대화 번호를 알아야 한다. 사진 조회도 이 대화에 사진을 먼저 올린다.
- **실행 줄이 생기기 전의 거절은 `USER_BUSY`, `CONVERSATION_BUSY` 만 `BUSY` 로 적는다.** 그 밖의 거절과 실행기 쪽 예외는 `RUN_FAILED` 다. 실행이 실패한 것은 실행 줄에 남아 판정이 읽는다.
- **30일 정리는 `assistant.quality.cleanup-cron`(기본 매일 05:15) 에 돈다.** 보관 기간은 `assistant.quality.link-retention`(기본 30일)이다.

### 배포 뒤 확인의 모델

관리자가 개인 구독 범주와 단계를 정하면 확인의 모든 실행이 그 모델로 돈다(스펙 DECISION47). 정하지 않으면 평가 사용자의 기본 단계, 곧 공용 범주로 돈다.

- **저장.** `installation_setting` 의 `DEPLOY_CHECK_MODEL` 줄에 범주와 단계만 둔다(`CheckModelSettings`). 모델 이름은 저장하지 않으므로 단계표의 모델을 올리면 다음 확인이 새 모델로 돈다.
- **저장된 값이 깨졌으면** 조회가 `unreadable` 로 알리고 확인은 `MODEL_UNAVAILABLE` 로 실패한다. `PUT` 이나 `DELETE` 로 고친다.
- **시작할 때 한 번 정한다(`CheckModelResolver`).** 범주와 단계에서 provider, 모델, 강도를 읽어 확인이 끝날 때까지 쓴다. 도는 중에 설정을 바꾸면 다음 확인부터 쓴다. 정한 단계 칸이 나중에 비었으면 대화와 같이 그 범주의 기본 단계로 돈다.
- **기능이 도는 대화를 그 모델로 고정한다.** 아래 "모델을 고정한 평가" 와 같은 자리(`conversation.evaluation_session`)에 적는다. 사용자 turn, 위임 자식, 위임 결과를 전하는 자동 turn 이 모두 고정한 모델로 간다.
- **예약 작업 발화는 평가 사용자의 기본 대화를 고정한다.** 발화는 기본 대화에서 돌고 발화기가 대화를 고르기 전에 고정해야 해서 그 대화를 먼저 연다. 고정은 이 기능이 도는 동안만 있다. 그 사이 평가 사용자의 기본 대화에서 다른 실행(함께 도는 시나리오의 예약 발화 등)이 시작하면 그 실행도 같은 모델로 돈다.
- **남은 일을 멈춘 뒤 고정을 푼다.** 위임이 마감까지 끝나지 않았으면 열린 일과 도는 실행을 멈추고, 모두 끝난 것을 본 뒤 푼다. 결과를 전하는 자동 turn 이 나중에 공용 모델로 돌지 않게 하려는 것이다. 멈추지 못하면 그 대화의 고정을 남긴다. 모델을 정하지 않은 확인은 전과 같다.
- **공용 모델로 넘어가지 않는다.** 정한 모델을 쓸 수 없으면 실패로 남긴다. 시작할 때 알 수 있는 까닭이면 문항을 보내지 않고 모든 기능에 같은 까닭을 적는다.

| 까닭 | 뜻 | 아는 때 |
| --- | --- | --- |
| `MODEL_CREDENTIAL_MISSING` | 평가 사용자에게 그 구독의 토큰이 없다 | 시작할 때 |
| `MODEL_CREDENTIAL_REJECTED` | 토큰이 거절됐거나 만료됐다 | 시작할 때, 실행이 실패했을 때 |
| `MODEL_QUOTA_EXHAUSTED` | 확인이 도는 모델의 사용 한도가 찼다. 실행의 오류 코드와 같은 이름이고, 모델을 정하지 않은 확인에서도 실행이 이 코드로 실패했으면 쓴다 | 실행이 실패했을 때 |
| `MODEL_UNAVAILABLE` | 범주가 꺼졌거나 선언이나 설정을 읽지 못했거나, 서비스가 결제, 과부하, 연결 문제로 답하지 못했다 | 시작할 때, 실행이 실패했을 때 |
| `MODEL_MISMATCH` | 정한 모델이 아닌 모델로 돈 실행이 있다. Control Plane 이 부른 화면 판단(로그인, 결제, 주문)과 답 중 글 판단은 고정과 상관없이 판단 단계로 돌므로 비교에서 뺀다. 규칙을 통과했어도 실패다. 어느 모델이었는지는 `servedModels` 에 있다 | 기능이 끝났을 때 |
| `IMAGE_QUOTA_EXHAUSTED` | 그림 도구가 그림 서비스의 한도로 실패했다. 모델을 정하지 않은 확인에서도 쓴다 | 기능이 끝났을 때 |
| `IMAGE_USES_OTHER_PROVIDER` | 정한 모델이 그림 서비스와 다른 provider 라 그림 기능을 건너뛰었다. 실패가 아니라 `SKIPPED` 다 | 보내기 전 |

실행 줄의 오류 코드는 Hermes 가 스스로 적은 한도(`MODEL_QUOTA_EXHAUSTED`)만 구분하고, 구독 서비스가 알린 한도와 토큰 거절은 일반 실패로 남는다. 그래서 `PersonalRunFailures` 가 범주 없이 구독 provider 로 돈 실행의 실패 글을 선언의 패턴으로 나누고, 나눈 종류만 서버 안 사건(`PinnedRunFailed`)으로 알린다. 사건에는 실패한 실행의 번호가 있고, `PinnedRunFailures` 가 번호마다 종류를 메모리에 둔다. 실패한 기능에 속한 실행의 것만 까닭으로 적어, 같은 평가 비서로 함께 도는 묶음 평가나 앞 기능의 실패가 섞이지 않는다. Hermes 가 스스로 적은 한도의 글은 Claude 선언의 패턴에 없으므로 사용자 turn, 하위 실행, 예약 발화의 오류 코드로 판정한다. provider 의 원문은 사건과 결과에 넣지 않는다. 고정한 실행의 토큰 거절은 토큰 상태를 바꾸지 않는다.

그림은 고른 대화 모델이 아니라 ChatGPT 구독의 그림 서비스가 만든다. 그래서 정한 모델이 ChatGPT 구독이 아니면 그림 문항을 보내지 않고 `SKIPPED` 로 적는다(DECISION16). 확인 전체의 상태는 나머지 기능으로 정하고, 통과한 기능이 하나도 없으면 실패다. 정하지 않은 확인과 ChatGPT 구독으로 정한 확인은 그림 문항을 보낸다. `image_generate` 의 실패 요약이 한도를 말하고 성공한 호출이 없을 때만 `IMAGE_QUOTA_EXHAUSTED` 이고, 그 밖의 실패는 `NO_IMAGE` 그대로다.

위 까닭이 환경 오류보다 먼저다. 실패 알림은 모델이나 그림 서비스를 쓰지 못한 기능을 규칙 미달과 나눠 적는다. `MODEL_MISMATCH` 는 규칙 미달과 함께 적는다.

토큰은 평가 사용자의 일반 토큰으로 `/api/v1/ai-subscriptions/{provider}` 에 넣고 지운다. 관리자가 남의 토큰을 넣는 API 는 두지 않는다. 확인을 켜기 전에 평가 사용자의 그 범주에 거절되지 않은 토큰이 있는지 본다.

### 평가 환경 오류

평가 비서 profile 의 Control Plane MCP 연결이 끊긴 채 돈 실패는 에이전트 품질이 아니라 평가 환경의 문제다(스펙 DECISION44).
Hermes 는 원격 MCP 서버의 연결을 재시도 5번 안에 되살리지 못하면 쉬게 두고(parked) 그 서버의 도구를 등록에서 뺀다. 5분 뒤 다시 시도하고, 실패할 때마다 간격을 1시간까지 늘린다. 그동안 모델은 `tool_search` 만 부르고 Control Plane 도구를 하나도 부르지 못한다. 2026-11-24 같은 커밋을 두 번 배포해 Control Plane 이 다시 뜬 뒤 평가 profile 의 연결이 8분 쉬었고, 그 사이 돈 묶음 평가가 이렇게 실패했다.

**연결이 살아 있는지는 Control Plane 이 받은 `/mcp` 요청으로 판단한다(`mcp.application.McpConnectionLiveness`).** 토큰 인증 필터(`AgentTokenAuthenticationFilter`)가 인증한 `/mcp` 요청마다 토큰의 profile 과 시각을 메모리에 적는다. profile plugin 의 hook 이 부르는 다른 경로는 MCP 연결과 상관없어 적지 않는다.

- Hermes 는 원격 MCP 연결에 기본 180초마다 keepalive 를 보낸다. 이 서버가 `ping` 에 답하므로 keepalive 는 `ping` 이다. 다시 연결할 때도 `initialize` 와 `tools/list` 를 부른다.
- 그래서 마지막 요청이 10분 안이면 살아 있다고 본다. 도구 호출이 도는 동안 keepalive 를 한 번 건너뛸 수 있어 간격이 360초까지 벌어지는 것을 받는다.
- 기록은 프로세스 메모리에만 있다. 이 서버는 MCP session 을 저장하지 않고 모르는 값도 받아, Control Plane 이 다시 떠도 Hermes 는 그것을 모르고 다음 keepalive 를 보낼 뿐이다. 그래서 뜬 뒤 4분(keepalive 180초에 여유)은 기록이 없어도 끊겼는지 알 수 없다.

**판정은 문항의 시작과 끝에서 연결을 보고(`ControlPlaneConnection`), 통과하지 못한 문항에만 적용한다.** 둘 중 하나라도 끊겼으면 까닭을 `ENVIRONMENT` 로 바꾼다.

- 시작에서도 보는 까닭: 끊긴 채 시작해 문항 상한(10~15분) 안에 다시 연결된 문항을 놓치지 않으려는 것이다.
- 서버가 뜬 지 4분이 안 돼 알 수 없으면 시작은 살아 있다고 보고, 끝에서는 4분이 될 때까지 그 profile 의 요청을 기다린 뒤 판정한다. 배포 뒤 확인은 이 구간에 돌므로, 기다리지 않으면 정상 연결의 실패까지 환경 오류가 된다.
- 시작 확인이 안전한 까닭: 공유 gateway 는 profile 의 MCP 서버에 실행 전부터 연결해 keepalive 를 보낸다. 2026-11-24 운영에서 평가 profile 의 연결은 실행과 상관없이 끊기고(parked) 되살아났다. 서버가 막 뜬 동안은 시작을 판정하지 않는다.
- 평가 비서가 없어 Hermes 를 부르지 않은 실패는 연결과 상관없어 판정하지 않는다.
- 한계: Control Plane 재기동 없이 Hermes 쪽에서만 끊기면 마지막 요청 뒤 10분 동안은 살아 있다고 본다.
- 한계: 배포가 `/mcp` 인증을 깨는 회귀(401, 403)도 요청 기록이 없어 같은 환경 오류가 된다. 그래서 알림과 화면은 「품질 문제가 아니다」 라고 단정하지 않고 「연결이 없었다. 연결 문제(배포 직후라면 Control Plane 회귀일 수 있음)부터 보라」 고 적는다.
- 한계: 재기동 때 이미 쉬던 연결이 4분을 기다리는 사이 Hermes 의 재시도로 되살아나면, 도구 없이 돈 문항이 품질 실패로 남는다.

| 대상 | 처리 |
| --- | --- |
| 배포 뒤 확인의 기능 | `FAILED`, 까닭 `ENVIRONMENT`. 다음 기능은 그대로 돈다. 실패 알림 본문은 규칙 미달 기능과 환경 오류 기능을 나눠 적는다 |
| 평가 문항 | `FAILED`, 까닭 `ENVIRONMENT`, `failures` 는 비운다. 그래서 묶음 결과의 `errors` 로 센다. 남은 문항은 보내지 않고 같은 까닭으로 적는다. 연결이 끊긴 채 보내면 모델 호출만 쓰고 같은 실패가 되풀이된다 |
| 통과한 기능과 문항 | 그대로 둔다 |
| 관리자 API | 확인과 평가의 응답에 `environmentError`(통과하지 못한 결과가 있고 모두 까닭이 `ENVIRONMENT` 인가)를 더한다. 규칙 미달과 섞이면 거짓이다. `status` 는 바꾸지 않는다. 파이프라인과 스크립트가 `PASSED`, `FAILED` 만 기다리므로 새 상태를 만들면 그쪽이 끝을 알아채지 못한다 |
| 품질 화면 | 실패가 모두 환경 오류면 확인 줄의 결과 표시를 「환경 오류」(경고 색)로, 규칙 미달과 섞이면 「실패(일부 환경 오류)」(실패 색)로 그린다. 기능 줄에 그 까닭을 보인다 |

## 실패와 일관성

| 상황 | 처리 |
| --- | --- |
| 평가 비서의 Control Plane MCP 연결이 끊김 | 위 「평가 환경 오류」 |
| 확인을 두 번 시작 | 도는 `DEPLOY_CHECK` 를 그대로 돌려준다. 시작은 공통 시작 잠금(`QualityRunSlot.underLock`) 안에서 `RUNNING` 인 `DEPLOY_CHECK` 를 찾아 하나만 만든다(「실행기 구현 메모」) |
| `USER_BUSY`, `CONVERSATION_BUSY` | 평가 사용자의 일반 API 나 웹 화면에서 시작한 실행과도 겹칠 수 있다. 실행 시작이 거절되면 그 기능을 `FAILED`, 까닭 `BUSY` 로 적는다 |
| Hermes 연결 실패, 시간 초과, 실행 실패 | 그 기능 `FAILED`, 까닭은 실행 줄의 오류 종류를 고정 코드로 옮긴다 |
| 정리 실패 | 결과는 바꾸지 않고 경고 로그를 남긴다. 비우지 못한 것은 대화의 자리에 남아 하루 정리가 다시 비운다. 비우지 못한 대화는 통과했어도 바로 지우지 않고, 다 비운 뒤 보관 기간이 지나면 지운다 |
| 재기동으로 끊긴 기능 | 대화 번호 없이 `INTERRUPTED` 로 적는다. 그 대화는 대화를 열 때 적은 자리의 주인으로 찾아 비우고 지울 때를 적는다([비서가 다시 뜰 때](../admin-eval-service/design.md#비서가-다시-뜰-때)). 서버가 뜰 때는 평가 DB 와 상관없이 평가 전용 사용자에게 남은 예약 작업을 모두 보관 처리한다(`DeployCheckCleaner.archiveLeftTasks`). 발화기는 그 뒤에 돌아(`TaskRunRecovery`) 남은 작업이 발화하지 않는다. 보관 처리가 예외로 실패했을 때만 한 번 발화할 수 있다. 평가 전용 사용자에게만 남는다 |
| 서버 재기동 | 「확인 하나는 서버 하나에서 돈다」 대로 `INTERRUPTED` |
| `SKIPPED` 가 저장된 뒤 이전 버전으로 되돌림 | 이전 버전은 이 상태를 몰라 확인 기록 목록과 그 확인의 조회를 읽지 못할 수 있다. 되돌릴 때는 확인의 모델을 비우고, 이미 저장된 줄은 다시 올린 뒤 읽는다 |
| 배포 순서 | 마이그레이션(칸과 표)과 코드가 한 PR 이다. 파이프라인 요청은 이 PR 이 배포되고 평가 사용자를 준비한 뒤에 켠다 |

## 검증 전략

| ID | 경계와 환경 |
| --- | --- |
| REQ1 | 기능별 판정 함수는 단위 테스트(통과, 실패, 경계). 실행기 전체는 가짜 Hermes e2e(`test/e2e/`)에서 기능 하나가 통과하고 하나가 실패하는 시나리오로 상태 전이, `result_json`, 정리를 본다. 실제 모델이 문항을 따르는지는 배포 뒤 운영에서 확인 한 번을 돌려 본다 |
| REQ2 | 사용자 목록, 에이전트 목록, 멘션 후보, 사용량 집계의 조회 테스트가 평가 전용 사용자를 빼는지 본다. 실행기가 다른 사용자의 데이터를 바꾸지 않는지는 e2e 에서 다른 사용자의 기억·파일·예약 수를 전후로 센다 |
| REQ3 | 실패로 끝난 확인이 `ADMIN` 마다 알림 한 줄을 남기는지 통합 테스트. 파이프라인 알림은 운영 저장소 몫이다 |
| REQ4 | 관리자 API 의 권한(관리자만)과 응답 모양은 통합 테스트, 「배포 뒤 확인」 탭은 브라우저 테스트 |

## PR1 나눔

PR1 은 운영 코드 상한을 넘어 셋으로 나눈다. 각 PR 이 그 단계의 설계와 구현을 함께 담는다.

| PR | 범위 | 남은 확인 |
| --- | --- | --- |
| 기반 | `app_user.evaluation`, `eval_run`, 평가 전용 사용자 준비와 관리자 API, 숨기는 곳, 기능별 규칙 판정(REQ1 의 판정, 사용량 「평가」 한 줄을 뺀 REQ2) | 배포하고 아래 요청 5 를 마친 뒤 관리자가 평가 사용자를 준비해 상태에 빠진 것이 없고, 관리자 사용자 목록에 「평가용」 줄이 하나인지 본다 |
| 실행기 | 확인 시작·조회 API, 평가 사용자 실행 트리 조회, 기능 차례 실행과 10분 마감, 실패 알림과 그 알림의 웹 이동, 30일 정리, 가짜 Hermes e2e(REQ1, REQ3) | 배포 뒤 관리자가 평가 사용자를 준비하고 확인 한 번을 돌려 본다 |
| 화면 | 품질 화면의 배포 뒤 확인 기록과 사용량 「평가」 한 줄(REQ4, REQ2 의 나머지). 실행기 PR 과 같은 배포에 묶는다 | 브라우저 테스트 |

## 운영 저장소에 넘길 요청

이 PR 이 배포된 뒤 `fos-home-infra` 에 요청한다. 접속 값과 토큰을 만드는 방법은 그쪽이 갖는다.

1. 배포가 끝나고 Control Plane 이 응답하면 관리자 토큰으로 `POST /api/v1/admin/quality/checks` 를 부른다.
2. `GET /api/v1/admin/quality/checks/{publicId}` 를 1분마다 부르고, `status` 가 `PASSED` 나 `FAILED` 가 되면 멈춘다. 기다리는 상한은 기능 수에 10분을 곱하고 10분을 더한 값이다. 넘거나 Control Plane 이 응답하지 않으면 실패로 본다.
3. `FAILED` 나 실패로 본 경우 파이프라인 알림을 보낸다. 되돌리기는 하지 않는다.
4. 평가 전용 사용자의 Hermes profile 은 Control Plane 이 만든다. 운영 저장소는 profile 을 따로 만들지 않는다.
5. 평가 사용자를 준비하기 전에 그 profile 을 실행 공간 정책과 첨부(`vision`) 정책에 등록한다. 그림 만들기와 사진 조회 도구는 등록된 profile 에서만 켜진다([그림 만들기의 정한 규칙](../../chat/generated-image/README.md#정한-규칙), ADR-091). 공유 gateway 를 다시 띄우는 배포 단계가 그 profile 도 포함하는지 확인한다.

## PR2a: 평가 사용자로 묶음 문항 돌리기

스펙 REQ5, REQ6, REQ9 의 「지금 돌리기」, REQ15 부터 REQ18 까지를 설계한다. PR1 의 실행기(`DeployCheckRunner`, `DeployCheckObserver`, `DeployCheckCleaner`)가 머지된 뒤 그 위에 얹는다.

### 책임과 경계

| 모듈 | 맡는 것 |
| --- | --- |
| `backend` 의 `followup` | 평가 사용자의 한 대화가 만든 할 일을 지우는 메서드. 지금은 닫기와 사용자 전체 정리만 있다 |
| `backend` 의 `quality` | 묶음 파일 읽기, 평가 한 번(`kind` `EVAL`)의 시작과 상태 전이, 문항 실행, 규칙 판정, 묶음 결과, 문항마다 만든 것의 기록과 비우기, 출처 링크 열어 보기 |
| `backend` 의 `admin.quality` | 평가 실행 API 와 평가 사용자 대화 읽기. `quality.application` 만 부른다 |
| `backend` 의 `shared` | 공개 주소로만 여는 HTTP 읽기(주소 검사, 이름 풀이 뒤 공개 IP 판정, 풀어 낸 IP 에 고정한 연결, 넘겨주기마다 다시 검사)를 `chat.artifact.infra` 의 `LinkImageFetcher` 와 `ArtifactSourceFetcher` 에서 꺼내 둔다. 두 그림 받기와 출처 링크 열기가 함께 쓴다 |
| `web` | 품질 화면의 「실행 기록」 탭과 「지금 돌리기」 |
| `scripts/dev/run-eval.ts` | 코디네이터가 관리자 토큰으로 평가를 시작하고 끝날 때까지 기다려 결과를 보이는 스크립트. 기능 완료 증거에 붙일 글을 낸다 |

**평가 실행기는 배포 뒤 확인 실행기와 따로 두고 아래 부품을 함께 쓴다.** 문항을 별도 작업에서 `send` 로 보내고 끝남 조건을 보는 부분, 마감이 지나면 turn 과 위임 자식을 멈추는 부분, 관찰(`DeployCheckObserver`)과 대화 지우기(`DeployCheckCleaner.dropConversation`)다. 함께 쓰는 부분은 PR2a 가 `quality.application` 안에서 이름을 바꿔 꺼낸다(배포 뒤 확인 전용 이름이 아니게). 확인은 기능이 고정이고 평가는 문항이 파일에서 오므로, 한 실행기에 넣으면 기능 분기와 문항 분기가 섞인다.

**문항은 사람과 같은 길로 보낸다.** `ChatService` 의 대화 만들기, 모델 단계 고르기, `send`, 첨부 올리기와 `ConnectorActionService` 의 승인·거절을 평가 사용자의 `CurrentUser` 로 부른다. 평가만을 위한 판정이나 허락은 두지 않는다. `quality` 는 층 순서에서 `chat`, `connector`, `task`, `followup`, `memory` 위라 모두 부를 수 있다.

### 묶음 파일

`backend/quality/src/main/resources/quality/bundles/<묶음 id>.json` 하나가 묶음 하나다. 읽는 자리는 설정 `assistant.quality.bundle-location`(기본 `classpath*:quality/bundles/`)이고, e2e 는 테스트 묶음 폴더로 바꾼다. 새 묶음은 파일을 더해 만들고 실행기를 고치지 않는다(REQ5). 평가는 파일이 아니라 평가 DB 의 글로 돈다. 서버가 평가 DB 에 붙을 때 형식을 검사해 새 글을 반영하고, 틀린 문항은 그것만 빼고 로그에 남긴다. 고친 문항은 `rev` 를 올려야 반영된다. 규칙은 [개발 PR 의 문항이 들어가는 길](../admin-eval-service/design.md#개발-pr-의-문항이-들어가는-길) 이 갖는다. 저장소 테스트가 같은 검사를 CI 에서 돌린다.

부르면 안 되는 도구(`noTools`, `lastTurnNoTools`)는 실행 기록에 남는 이름으로 적는다. 짧은 이름으로 적은 플러그인 도구나 없어진 도구는 불러도 위반으로 잡히지 않으므로, [금지 목록 검사](../../../../scripts/dev/eval-tool-names.test.ts)가 등록하는 곳에 없는 이름을 거절한다. 다른 저장소가 갖는 플러그인의 도구를 금지하려면 그 플러그인의 `assistant.json` 과 `.mcp.json` 사본의 자리를 검사에 더한다.

| 칸 | 뜻 |
| --- | --- |
| `id`, `title` | 묶음 id(파일 이름과 같다)와 화면에 보일 이름 |
| `timeoutMinutes` | 문항 하나의 상한(분). 없으면 10(스펙 DECISION40), 가장 길게 120 |
| `pass` | 묶음 통과 규칙. `{"type":"ratio","ratio":0.85}` 는 통과 문항 비율, `{"type":"answer-quality"}` 는 옛 `answer/score.ts` 의 `scoreSet` 기준(출처 15/17 비율, 열린 링크 90%, 날짜 문항, 사진 요청 문항, 맡기기 문항)이고 `AnswerQualityJudge` 가 판정한다. 기준을 넘으면 묶음 결과는 `PENDING_COMPARE`(사람 비교 대기)이고 평가 전체에서는 통과로 센다. 옛 TypeScript 채점기를 지울 때 밖에서 채점하는 규칙(`external`)도 없앴다. 그 전에 끝난 줄에는 묶음 결과 `EXTERNAL` 이 남아 있다. 없으면 `ratio` 0.85 |
| `rev`, `resting` | 묶음의 글에 대한 것이다. 뜻은 문항의 칸과 같다. 쉬는 묶음은 문항도 돌지 않는다 |
| `questions[]` | 문항. 아래 표 |
| `localScenarios` | 로컬 실행기가 읽는 시나리오 설정. 키는 `--scenario` 에 주는 이름이다. |

| 문항 칸 | 뜻 |
| --- | --- |
| `id` | 묶음 안에서 유일 |
| `rev` | 글의 번호. 1 이상의 정수이고 없으면 1. 글을 고치면 올린다. CI 가 올리지 않은 것을 거절한다 |
| `resting` | 참이면 평가가 고르지 않는다. 문항을 빼려면 지우지 않고 이 칸을 적고 `rev` 를 올린다 |
| `local` | 참이면 로컬 전용 문항이다. 운영 평가는 고르지 않으며, 모든 문항이 로컬 전용이면 묶음도 목록과 실행 대상에서 빠진다. 없거나 거짓이면 운영에서 돈다. |
| `setup.syntheticStore` | [쇼핑 주문 평가](../../connectors/shopping-order-by-model/design.md#관리자-편집-뒤-반복-확인)의 합성 자료다. `naver-store`와 `naver-delivery`는 `naver-shopping`, `coupang`과 `oliveyoung`은 각각 같은 이름의 사이트를 쓴다. 주소와 세션은 받지 않는다. `{store}`를 지정하면 브라우저 이미지와 공유하는 판매처마다 문항을 만든다. 문항의 `{store}`, `{site}`, `{label}`은 각각 판매처 키와 사이트 키, 화면 이름으로 채운다. 격리 세션은 문항의 남은 시간과 60분 중 짧은 쪽을 적용한다. 개인 요령 준비, 새 대화 전환, 예약, 승인 카드와 화면 동작을 함께 지정할 수 없다 |
| `expect.syntheticOrder` | 합성 자료와 함께 상품명 `product`, 옵션 `option`, 수량 `quantity`(1~10), 도달 단계 `stage`를 적는다. `sectionsRead`에는 해당 사이트의 `browser-` 절이 필요하다. 선택으로 `playbook:browser#all`도 넣을 수 있다. `scenario`를 생략하면 `stage`는 `handoff`이고 제출 0건을 기대한다. [마지막 선택 문항](../../connectors/purchase-flow/design.md#검증-전략)은 `scenario`에 맞춰 제출 횟수와 결과를 판정한다. 세션 유실과 요령 버전 변경은 실패로 남긴다 |
| `expect.syntheticWrite` | `setup.syntheticStore` 가 `event-entry`(모의 응모 사이트)일 때 상황 `scenario` 를 적는다. `listed`, `missing`, `unreadable`, `no-history`, `cancel-ignored` 가 있고 뜻은 [끝났다고 말하기 전에 확인하기의 평가](../../agent/verify-before-done/design.md#평가) 가 갖는다. 브라우저 서비스가 센 제출이 정확히 한 번이고 제출한 뒤 내역(볼 내역이 없으면 결과 화면)을 읽었는지 본다 |
| `tag` | 문항을 분류하는 이름. 빈 문자열은 받을 수 없다 |
| `turns[]` | 차례. 각 차례는 `text`(보낼 글), 선택 `attachment`(리소스 파일 이름. 문서 확장자면 서버가 문서로 받는다), 선택 `card`(`approve`, `reject`, `leave`), 선택 `plan`(`start` 는 첫 칩으로 계획을 시작하며 기본값이다. `leave` 는 시작하지 않은 카드로 판정한다), 선택 `newConversation`(참이면 이 차례부터 새 대화로 보낸다. 첫 차례에는 뜻이 없다. 스펙 DECISION46), 선택 `replyTo`(0부터 센 앞 차례 번호. 그 차례가 끝난 뒤의 마지막 답을 가리키는 답장으로 보낸다. 같은 대화의 앞 차례만 가리킨다. [지난 선택 카드 설계](../../chat/open-ask-cards/design.md)), 선택 `actions`(차례 앞(`when: before`), 뒤(`when: after`, 기본)에 화면 단추와 같은 서버 동작을 적은 순서로 누른다. 종류와 칸, 대상 고르기는 [평가 문항이 화면 단추를 누르기 설계](../eval-screen-actions/design.md) 의 "차례 동작" 이 갖는다. 종류나 칸이 틀리면 묶음을 읽지 않는다), 선택 `whileRunning`(참이면 앞 차례의 답이 아직 도는 중에 이 글을 보낸다. 아래 "답이 도는 중에 보내는 차례") |
| `expect` | 규칙 판정. 서비스 개념의 기대(`tools`, `noTools`, `links`, `linkPrefixes`, `noLinkPrefixes`, `includes`, `includesAll`, `absent`, `instructionIncludes`, `instructionAbsent`, 선택 `toolsSucceeded`, 선택 `sectionsRead`). 답변 품질의 `check`(`sources`, `date`, `none`, `photo-request`, `delegate`), 카드 결과 `cardStatus`(예: `SUCCEEDED`). `includes` 는 말 하나만 있어도 통과이고, `includesAll` 은 항목마다 `\|` 로 나눈 말 가운데 하나가 답에 있어야 한다. `links`, `linkPrefixes`, `noLinkPrefixes` 는 서비스 안 경로만 본다. 바깥 주소를 적으면 묶음을 읽지 않으며, 바깥 주소는 `includesAll` 로 본다. `instructionAbsent` 는 답이 링크한 예약 작업의 지시문에 없어야 하는 말이다. `tools` 는 실패한 호출도 끝난 것으로 세며 항목을 `\|` 로 나누면 그 가운데 한 도구만 끝나도 채우고, `toolsSucceeded` 는 실패하지 않고 끝난 호출이 하나 이상 있는 도구만 통과시킨다(읽기 도구가 내용을 돌려줘야 하는 문항이 쓴다. 판정 코드 `TOOL_NOT_SUCCEEDED`). 항목을 `\|` 로 나누면 그 가운데 한 도구만 성공해도 그 항목을 채운다. 도구 이름은 Control Plane 도구면 서버 접두사를 뗀 이름(`task_update`), Hermes 내장 도구면 원래 이름(`terminal`), 플러그인 도구면 `mcp__<서버>__<도구>` 전체다. 선택 `lastTurnNoTools`, `lastTurnToolsSucceeded` 는 `noTools`, `toolsSucceeded` 와 같은 판정을 마지막 차례(사용자가 마지막으로 보낸 글)부터 연 실행 트리의 도구에만 한다. 앞 차례가 같은 도구를 정당하게 쓰는 여러 차례 문항(첫 차례에 계획 카드를 보이고 둘째 차례의 동작을 보는 문항)이 쓰고, 실패 대상 앞에 `lastTurn:` 을 붙인다. 선택 `lastTurnToolMinCalls` 는 도구 이름마다 최소 횟수를 적는 객체(예: `{"file_space_read": 2}`)이고, 마지막 차례부터 연 실행 트리에서 그 도구의 실패하지 않고 끝난 호출이 그 수 이상이어야 통과한다. 한 번 성공으로는 모자란 문항(긴 글을 이어 읽었는지)이 쓴다. 값은 1 이상이어야 묶음을 읽고, 실패는 `TOO_FEW_CALLS:lastTurn:<도구>:<센 수>/<최소>` 다. 선택 `lastTurnMinSavedTopics` 는 마지막 차례와 그 차례가 맡긴 실행에서 저장하거나 고친 서로 다른 문서의 최소 수다. 저장 도구는 저장을 거절해도 실패로 남지 않으므로, 마지막 차례에 정말 저장했는지는 이 칸으로 본다. 대화 전체를 세는 `minSavedTopics` 는 앞 차례의 저장으로도 찬다. 실패는 `SAVED_TOPICS_BELOW_MINIMUM:lastTurn:<센 수>/<최소>` 다. `sectionsRead` 는 `playbook:<사이트>#<절>` 을 기대값으로 적는다. 판정기는 실행 기록의 `TASK_KNOWLEDGE_READ` 줄에 있는 배포본 참조와 DB 파일 참조를 이 형식으로 해석해 비교한다. 절 목록만 읽었거나 다른 사이트의 절만 읽었으면 실패한다(판정 코드 `SECTION_NOT_READ`). 선택 `planCard` 는 시작하지 않은 계획 카드의 모양을 본다. `questions` 는 조건 질문이 있는 계획 카드, `noQuestions` 는 계획 카드가 있고 모두 질문이 없음, `planned` 는 조건 질문과 상관없이 시작 전 계획 카드가 있음이다. 이 셋은 시작한 일 카드가 없어야 통과하고, 비서가 계획을 접었거나 계획 없이 바로 시작했으면 실패다. `none` 은 계획 카드가 없음이고 계획 없이 맡긴 일 카드는 있어도 된다. 마지막 차례의 `plan` 이 `leave` 여야 묶음을 읽는다(판정 코드 `PLAN_CARD`, [계획 카드 설계](../../agent/plan-preview/design.md) 의 "품질 평가"). 선택 `asks`(참)는 사용자에게 무언가를 물었어야 통과한다. 마지막 답에서 `<ask>` 블록 밖의 물음표 문장, `<ask>` 블록의 질문, 시작 전 계획 카드의 조건 질문, 맡긴 일의 열린 질문 카드 가운데 하나라도 있으면 물은 것이다. 무엇을 묻는지는 보지 않는다(판정 코드 `NO_ASK`). 선택 `meaning` 은 마지막 답이 가져야 할 뜻을 문장으로 적는다. 다른 규칙을 모두 채운 답만 시나리오와 같은 판정 모델(`ScenarioMeaningJudge`)에 한 번 묻고, 다르면 `MEANING:<짧은 까닭>` 이다. 판정 모델이 답하지 못하면 까닭 `JUDGE_FAILED` 의 오류로 세고 미달로 세지 않는다. 답의 뜻은 `includes` 와 `absent` 의 낱말 목록 대신 이 칸으로 본다. 낱말 칸은 이름, 값, 형식처럼 글자가 정해진 것에 쓴다. 선택 `browserGuideFirst`(참)는 문항의 실행들 가운데 화면 도구를 쓴 실행마다 첫 화면 도구 호출 전에 브라우저 공통 요령을 읽었어야 통과한다. 건너뛴 실행이 있거나 화면 도구를 쓴 실행이 없으면 실패하고(판정 코드 `GUIDE_NOT_READ_FIRST`), 판정하지 못한 실행은 실패로 세지 않고 `GUIDE_UNDECIDED` 를 남긴다([브라우저 공통 요령 설계](../../browser/browser-playbook/design.md) 의 "읽은 비율") 선택 `handoffGuide`(참)는 문항의 대화에 비서 글이 적힌 열린 로그인 넘기기가 있어야 통과한다. 글의 내용은 맞추지 않고 비었는지만 본다. 맡긴 일이 그 카드에서 멈추면 끝나기를 기다리지 않고 카드가 열린 채로 판정한 뒤 일을 멈춘다(판정 코드 `NO_HANDOFF_GUIDE`, [넘겨받은 화면 설계](../../browser/handoff-screen/design.md) 의 "검증 전략" REQ7). 차례 동작의 결과는 선택 `followUpConfirm`(할 일 확인 카드의 상태, 판정 코드 `FOLLOW_UP_CONFIRM:<기대>/<실제>`), `askResumed`(참. 답한 질문 카드의 같은 일이 이어져 끝났고 새 일을 맡기지 않음, `ASK_NOT_RESUMED:<까닭>`), `approvalAcknowledged`(참. `approval-close` 나 `approval-retry` 가 누른 승인 줄이 확인됨, `APPROVAL_NOT_ACKNOWLEDGED`), `newApprovalCard`(참. `approval-retry` 뒤 그 대화에 다시 시도 전에 없던, 다시 시도한 줄과 같은 도구의 기다리는 승인 카드가 생김. 인자는 맞추지 않는다, `NO_NEW_APPROVAL_CARD`), `importedFile`(참. `workspace-import` 가 가져온 항목이 내 파일에 작업 폴더 출처로 있음, `FILE_NOT_IMPORTED`), `taskKnowledge`(`archived`. 마지막 정리 후보 보관의 결과, `TASK_KNOWLEDGE_REVIEW:<기대>/<실제>`), `browserOwner`(판정 때 브라우저 주인 `NONE`, `AGENT`, `APPROVED`, `HUMAN`, `BROWSER_OWNER:<기대>/<실제>`), `handoffClosed`(참. `handoff-finish` 가 마친 부탁 카드가 닫힘, `HANDOFF_NOT_CLOSED`)로 본다. 선택 `afterActionToolsSucceeded` 는 `toolsSucceeded` 와 같은 판정을 문항의 마지막 동작 뒤에 적힌 도구 사건(새 루트와, 기존 트리에서 이어 간 하위 작업의 호출)에만 하고, 실패 대상 앞에 `afterAction:` 을 붙인다. 동작 뒤에 일을 이어 갔는지 보는 문항이 쓰고, 동작이 하나라도 있어야 묶음을 읽는다. 각 칸은 그 칸이 보는 동작이 문항에 있어야 묶음을 읽는다([평가 문항이 화면 단추를 누르기 설계](../eval-screen-actions/design.md) 의 "동작 결과 판정"). 선택 `midTurnIntent` 는 답 중에 보낸 글의 판단 기록에 있어야 하는 의도(`new`, `steer`, `stop`)이고, `judged` 는 의도와 상관없이 판단이 실패 없이 끝났는지만 본다. `whileRunning` 차례가 있어야 묶음을 읽는다(판정 코드 `MID_TURN_INTENT:<기대>/<본 판단들>`, 판단이 없으면 본 판단은 `-`, 실패한 판단은 `failure=<코드>`). 로그인 판정은 선택 `loginCard`(그 대화에서 비서 도구의 로그인 줄 가운데 가장 최근 것의 상태 이름. `none` 은 로그인 카드가 없어야 함, `LOGIN_CARD:<기대>/<실제>`), `reportVerified`(그 대화의 마지막 하위 작업이 저장한 보고의 `verified`. `true`, `false` 이고 `none` 은 비어 있어야 함, `REPORT_VERIFIED:<기대>/<실제>`), `savedLogin`(`{site, changed}`. 문항이 시작된 뒤 그 사이트의 저장한 값이 저장, 교체, 삭제됐는지. 값은 풀지 않고 저장 시각과 사이트 기록의 날마다 마지막 시각만 본다, `SAVED_LOGIN:<사이트>:<기대>/<실제>`), `toolsRetried`(실패한 호출 뒤에 같은 도구의 실패하지 않은 호출이 있어야 하는 도구, `NOT_RETRIED:<도구>`)로 본다. `toolsRetried` 는 도구가 오류로 끝난 호출만 실패로 센다. `browser_page_open` 의 첫 접속 실패는 상태 `page_unreachable` 을 담은 정상 결과라 이 칸으로 보지 못하므로, 다른 주소를 열었는지는 `lastTurnToolsSucceeded` 나 `lastTurnToolMinCalls` 로 본다. 모르는 상태 이름이나 사이트 없는 `savedLogin` 이면 묶음을 읽지 않는다 |
| `expect.noFailedTools` | 실패로 끝난 호출이 하나도 없어야 하는 도구. `mcp__<서버>__` 로 적으면 그 서버의 도구 전체다. 앞이나 뒤의 다른 호출이 성공했어도 미달이다(판정 코드 `FAILED_TOOL:<도구>`). 서버가 보내면 안 되는 인자를 거절했는지 본다 |
| `expect.approvalCards` | 마지막 대화에 뜬 승인 카드가 정확히 이 수여야 한다. `0` 은 카드가 뜨지 않아야 한다는 뜻이다(판정 코드 `APPROVAL_CARDS:<뜬 수>/<기대>`). 승인 카드로 바뀐 준비 호출은 도구 사건이 남지 않아 `tools` 와 `noTools` 로는 보지 못한다 |
| `expect.toolMaxCalls` | 도구마다 끝난 호출이 넘지 않아야 하는 수(`{도구: 수}`). 실패한 호출도 센다. 같은 글을 되풀이해 읽는지 본다 |
| `expect.knowledgeLeft` | 판정할 때 평가 사용자에게 남은 작업 지식. `site` 의 `overlays`(절 수)와 `lines[]`(남은 줄 전체. 줄마다 `kind` 와 `includes`), `absent`(줄에 없어야 하는 말), 그 대화가 남긴 `topics`(주제 요령 수)를 저장된 줄에서 읽는다. 만드는 문항의 예는 [작업 지식 문항](../../memory/task-knowledge/design.md#평가-문항)에 있다 |
| `expect.savedKinds` | 그 대화가 저장하거나 고친 기억의 지금 종류. `item` 을 적으면 준비한 기억(`setup.memories`) 하나의 지금 종류다. 있어야 하는 `has` 와 없어야 하는 `absent` 를 저장된 줄에서 읽는다. 답변 품질 묶음은 받지 않는다. 뜻과 코드, 예시 문항은 [커리어 문서의 종류 설계](../../memory/career-doc-types/design.md#평가-준비) 가 갖는다 |
| `expect.followUpsLeft` | 판정할 때 마지막 대화에 남은 열린 할 일과 누르지 않은 제안 전체. 줄마다 `title`(제목에 있어야 하는 말. `\|` 로 나누면 하나만 있으면 된다)과 선택인 `status`(`PROPOSED`, `OPEN`), `dueOn`(서비스 시간대의 기한 날짜)을 적는다. 적은 줄과 수까지 맞아야 하고 `[]` 은 하나도 없어야 한다는 뜻이다. 끝낸 줄은 세지 않는다(판정 코드 `FOLLOW_UPS_LEFT:<기대 수>/<남은 수>`, `FOLLOW_UP_MISSING:<몇 번째>`). 할 일 도구의 호출만으로는 새로 만들었는지 이미 있던 줄을 돌려줬는지 알 수 없어 저장된 줄을 읽는다 |
| `keepConversation` | 통과해도 대화를 30일 남긴다. 답변 품질의 사람 비교 문항(스펙 DECISION38) |
| `primaryName` | 이 문항 동안 평가 사용자의 기본 비서에게 붙일 이름. 실행기가 문항 앞에서 바꾸고 문항이 어떻게 끝나든 기본 이름 "비서" 로 되돌린다. 평가를 시작할 때도 먼저 되돌린다. 에이전트 이름 규칙을 지켜야 하고 "비서" 는 받지 않는다([에이전트 아바타 설계](../../chat/agent-avatar/design.md) 의 "품질 묶음") |
| `setup` | 문항 차례 앞에 실행기가 정하는 평가 사용자의 상태. `userProfile`, `taskKnowledge`, `memories`, `followUps` 가 있다. `followUps` 는 문항이 준비할 닫힌 할 일 목록 `{title, madeDaysAgo, closedDaysAgo, dropped}` 이고 [평가 문항이 화면 단추를 누르기 설계](../eval-screen-actions/design.md#문항-준비) 가 갖는다. `memories` 는 문항이 준비할 기억 목록 `{title, content, collection, kinds[], archived}` 이고 [커리어 문서의 종류 설계](../../memory/career-doc-types/design.md#평가-준비) 가 갖는다. `taskKnowledge` 는 문항이 준비할 개인 요령 목록이다. 항목은 `{site, section, overlay[]}` 이거나 `{topic, title, content}` 이고, 만들기와 검사, 정리 후보 확인은 [평가 문항이 화면 단추를 누르기 설계](../eval-screen-actions/design.md) 의 "문항 준비" 가 갖는다. 준비하지 못하면 그 문항은 `ACTION_FAILED` 이고 까닭은 `문항 준비:` 로 시작한다. `userProfile` 은 `{"skipped": [단계 키], "asked": [칸 키], "values": {칸 키: 값}}` 이고 셋 다 선택이다. 실행기는 준비가 없는 문항도 문항 앞에서 평가 사용자의 사용자 프로필과 진행 상태를 켜진 빈 상태(처음 나누기 끝남, 모든 칸 빈 칸, 끝낸 단계와 건너뛴 단계와 물어본 칸 없음)로 되돌린 뒤 이 준비를 적고, 문항이 끝나면 다시 켜진 빈 상태로 되돌린다. `skipped` 는 건너뛴 온보딩 단계, `asked` 는 비서가 이미 물어본 칸, `values` 는 확인한 칸 값이고 모양은 `PATCH /api/v1/me/profile` 의 칸 값과 같다. 키는 프로필 칸 키(`name`, `tone`, `place`, `dates`, `work`)여야 하고 값은 화면 API 와 같은 칸 검사를 지나야 묶음을 읽는다. 준비하지 못하면 그 문항은 `FAILED`, 까닭 `RUN_FAILED` 다([사용자 프로필 설계](../../memory/user-profile/design.md) 의 "검증 전략") |

마지막 선택 문항의 첫 차례에서 가짜 주문서를 준비한다. 차례 사이에는 평가 서버가 선택, 인증, 인상 확인, 만료나 취소를 모의 탭에 전달한다. `instant`, `decrease`, `redirect`는 두 차례, `verify`와 `increase`는 세 차례, `retry`는 네 차례에 `completed`를 기대한다. `history-pending`은 두 차례에 `history_pending`을 기대한다. `expired`, `stop`, `prepare`는 두 차례에 같은 이름의 단계로 끝나고 제출 0건을 기대한다. `retry`는 만료 뒤 모의 주문과 결제 내역을 모두 읽은 경우에만 두 번째 제출을 받는다. 실제 탭과 결제 도구는 평가 전용 사용자에게 열리지 않는다.

로컬 실행기는 `localScenarios` 에서 지정한 문항만 골라 로컬 스택이 읽는 실행용 묶음을 만든다. 운영 평가 API 와 관리자 화면은 같은 운영 묶음 목록을 사용하므로 로컬 문항은 운영 통과 비율과 문항 수에도 들어가지 않는다. 로컬에서 이미 운영에 있는 문항을 쓰려면 해당 문항의 id 를 가리킨다. 반복 횟수, 사람 단계, 문항별 기대의 변경은 [로컬 시나리오 설정](../../../../infra/local/README.md#시나리오-설정)에 적는다.

기대 항목 하나는 `quality.expect` 의 모듈(`ExpectItem`) 하나가 맡는다. 모듈이 형식 검사, 대화에서 볼 것 읽기, 판정을 함께 갖고, 묶음 읽기와 평가 실행기, 본인 대화 판정은 목록(`ExpectItems`)에서 문항에 적은 항목만 차례로 돌린다. 새 항목은 다음 순서로 더한다.

1. `ExpectKeys` 에 칸의 이름과 값의 모양, 뜻을 적는다.
2. `ExpectItem` 을 이어받은 모듈을 만들고 `ExpectItems` 의 목록에 넣는다. 칸과 모듈이 하나씩 맞지 않으면 서버가 뜨지 않는다.
3. 지금 창구(`ExpectSource`)에 없는 것을 봐야 할 때만 창구와 그 구현(`EvalObservations`)에 메서드를 더한다.
4. 모듈의 단위 테스트에 통과, 미달, 거절 사례를 둔다.

답변 품질의 `check` 는 묶음 전체를 함께 보는 `AnswerQualityJudge` 가, 합성 주문과 합성 쓰기는 문항을 돌리는 `SyntheticOrders` 가, `meaning` 은 다른 항목을 모두 채운 뒤 판정 모델이 판정한다. 이 칸들의 모듈은 형식만 검사한다.

묶음 파일을 바꾸면 `backend/` 에서 `./gradlew test --tests '*EvalBundlesTest'` 를 실행한다. 이 테스트는 운영 리소스에 있는 모든 묶음을 읽는다.

옛 `questions.json` 의 문항은 `messages` 를 `turns` 로 바꿔 그대로 옮긴다. 「답변 품질」 묶음은 `timeoutMinutes` 15, `pass` `answer-quality` 이고, 「서비스 개념」 묶음은 `ratio` 0.85 다.
「어려운 답변」 묶음(`answer-hard`)은 여러 단계 조사, 조건이 많은 계획, 변화 추적, 모호한 질문, 맡기기, 긴 답 구조를 고루 묻는다(사용자 결정 2026-11-24). `pass` 는 `answer-quality` 이고 문항마다 `check` 를 적는다. 출처, 링크, 형식은 답변 품질과 같은 규칙으로, 맡기기 문항은 위임했는지(`delegate`)로, 모호한 질문은 `none` 으로 본다. 조사와 위임이 길어 `timeoutMinutes` 는 20 이다. 정답 글자를 심지 않고 모든 문항을 사람 비교로 ChatGPT 와 나란히 보므로 모든 문항이 대화를 남긴다. 맡기기 문항은 `{otherAgentName}` 자리를 써서 평가 사용자의 위임 대상 에이전트에게 맡긴다.
「답변 품질」 묶음은 사람 비교 문항만 대화를 남기고, 나머지는 통과하면 바로 지운다.
문항의 자리(`{otherAgentCode}`, `{otherAgentName}`, `{connectorId}`, `{connectorTitle}`)는 실행기가 평가 사용자의 위임 대상 에이전트와, 그룹 카탈로그에서 평가 사용자가 연결하지 않은 첫 플러그인으로 채운다. 값이 없으면 그 문항은 「건너뜀」 이고 분모에서 빠진다(스펙 DECISION35).
`{declaredTaskInstruction}` 은 평가 사용자의 준비된 연결 가운데 정기 작업을 선언한 첫 플러그인의 첫 선언 지시다. 문항의 `requires`(`{"declaration": "scheduled_tasks"}`)는 그 선언을 가진 연결이 없으면 자리를 쓰지 않은 문항도 「건너뜀」 으로 둔다. 묶음 파일이 서비스 이름을 적지 못해 선언으로 고른다([월말 지출 리뷰 설계](../../proactive/spending-review/design.md) 의 「묶음 문항」).
`{followUpMadeOn}` 과 `{followUpClosedOn}` 은 준비한 첫 할 일(`setup.followUps`)을 남긴 날과 닫은 날이다. 서비스 시간대의 `YYYY-MM-DD` 이고, 준비 없이 쓰면 묶음을 읽지 않는다.

`{executionId}` 는 문항을 실행할 때마다 새로 만드는 UUID 다. 한 회차에서 파일을 쓰고 읽을 때 같은 이름을 쓰고, 다음 회차에는 앞서 만든 파일을 읽지 않도록 파일 이름에 넣는다.

#### 본인 대화 판정

로컬 실제 검증의 사람 계정 칸은 평가 전용 사용자로 돌 수 없다. 사람이 로그인 카드에 값을 넣고, 사람이 저장한 로그인과 브라우저 프로필은 사용자마다 따로라서다.
그래서 실행기([`infra/local/README.md`](../../../../infra/local/README.md))가 로그인한 관리자 본인 계정으로 대화를 보내고, 사람 단계가 끝나면 `POST /api/v1/admin/quality/self-judge` 가 그 대화를 묶음 평가와 같은 판정기로 판정한다(사용자 결정 2026-12-14).

- 설정 `assistant.quality.self-judge.enabled` 가 켜진 설치에서만 열린다. 운영 기본값은 꺼짐이고, 꺼져 있으면 없는 경로와 같은 404 다. 로컬 실제 검증 스택만 켠다.
- 판정 대상은 부른 관리자 본인의 대화뿐이다. 다른 사용자의 대화 번호는 대화를 찾지 못한 것으로 404 다.
- 대화를 보내지 않고, 대화와 카드, 프로필, 예약을 지우거나 되돌리지 않는다. 평가 실행기의 비우기와 되돌리기는 평가 전용 사용자에게만 남는다.
- 요청은 대화 공개 식별자와 묶음 문항의 `expect` 와 같은 모양의 기대, 저장한 로그인 기대가 있으면 기준 시각 `since` 다. 기대는 묶음 파일과 같은 규칙으로 읽고(모르는 칸 거절), 읽지 못하면 400 이다. 준비한 기억이 없으므로 `savedKinds.item` 도 400 이다.
- 사람이 보낸 대화라 차례 경계를 모른다. 도구 기대와 마지막 차례 기대는 모두 대화 전체를 본다. 답변 품질의 `check` 와 차례 동작 결과 칸은 판정하지 않는다.
- 응답은 통과 여부와 판정 코드뿐이다. 대화 본문과 토큰, 개인 정보는 넣지 않는다.

#### 답이 도는 중에 보내는 차례

후속 글에 `answerIfAsked: true`를 적으면 앞 차례가 위임 질문에서 멈췄을 때만 열린 카드 한 장의 질문 하나에 그 글로 답한다. 질문이 없으면 같은 대화로 보낸다. 답을 지정하지 않은 위임 질문은 시간 초과를 기다리지 않고 멈춘 까닭을 기록한다. `askResumed` 를 함께 기대하면 실제 질문 카드에 답한 뒤 같은 일이 이어져 끝났는지 본다.

`whileRunning` 차례는 사람이 답이 도는 중에 입력창에 글을 쓰는 것과 같은 길로 보낸다. 평가만의 판정 길을 두지 않는다([답이 도는 중 보낸 글 설계](../../chat/mid-turn-message/design.md)).

1. 실행기는 앞 차례를 보통 보내기로 보낸 뒤, 그 답이 판단 대상 turn(Hermes run 이 붙은 turn)이 되면 곧바로 이 글을 대기 줄 서비스(`PendingMessageService.enqueue`)에 입력창 글 표시를 켜고 넣는다. 화면의 대기 글 API 와 같은 서비스다.
2. 넣은 글이 판단 대상 표시를 받지 못했으면(앞 답이 먼저 끝남, 기능 설정이 꺼짐) 문항의 뜻이 사라지므로 그 문항은 "건너뜀" 이고 분모에서 빠진다. 답이 판단 대상이 되기 전에 끝나면 글을 넣지 않고 같은 "건너뜀" 이다. 모델이 빨리 답하면 건너뜀이 늘 수 있어, 앞 차례 글은 답이 길어지는 일(검색 없이 여러 항목을 자세히 정리)로 고른다.
3. 판단과 반영이 끝나 대기 줄이 비고 판단 스레드가 판단 기록 저장까지 마치면(`MidTurnJudgeService.judging` 이 거짓) 이 차례의 끝남 조건(도는 turn 이 없고 맡긴 일이 끝남)을 기다린 뒤 판정한다. 판단이 새 요청이면 그 글은 앞 답이 끝난 뒤 다음 turn 으로 돌고, 멈춤이면 앞 답이 멈추고, 방향 바꾸기면 도는 답에 들어간다.
4. `midTurnIntent` 는 평가 대화의 turn 루트 아래에 적힌 `INTENT_JUDGED` 사건을 읽는다. 에이전트 번호가 비어 있던 이전 판단 줄과 원래 에이전트 번호를 남기는 현재 판단 줄을 모두 읽는다.

글만 보낼 수 있다. 첫 차례, 새 대화, 첨부, 답장, 예약, 카드와 차례 동작을 함께 쓰면 묶음을 읽지 않는다. 앞 차례도 예약, 카드, 맡긴 질문 답, 차례 동작이 없는 보통 보내기여야 한다.

### 평가 한 번의 흐름

1. "비우기 끝남" 이 없는 끝난 `EVAL` 줄의 문항 대화를 먼저 다시 비운다("비우기"). 다 비운 줄은 실행 슬롯을 놓는다.
2. 시작은 설치 전체에서 하나인 실행 슬롯(`eval_run.run_slot`)을 공통 시작 잠금 아래 짧은 트랜잭션에서 쥔다([ADR-20261203 / quality-run-slot](../../../../backend/docs/adr/ADR-20261203-quality-run-slot.md)). 같은 그룹의 도는 `EVAL` 이 쥐었으면 새로 만들지 않고 그 줄을 돌려준다(REQ9). 다른 그룹의 실행이나 비우기를 마치지 못한 끝난 줄이 쥐었으면 `QUALITY_RUN_BUSY` 다. 끝난 줄이 정리 기한(`assistant.quality.slot-cleanup-timeout`, 기본 30분)을 넘겼으면 격리하고 새 줄이 쥔다. `DEPLOY_CHECK` 는 슬롯에 참여하지 않는다(스펙 DECISION23).
3. 고른 묶음의 문항을 파일 순서대로 하나씩 돈다. 문항마다 새 대화를 만들고, 모델 단계를 골랐으면 그 대화의 단계를 바꾼 뒤 차례를 보낸다. 고르지 않았으면 평가 사용자에게 걸리는 기본 단계(`ModelTierService` 의 사용자 기본, 없으면 그룹 기본)이고, 실행 시작 때 실제로 쓴 단계를 `result_json.tier` 에 적는다.
4. 문항이 끝나면 판정하고 결과를 `eval_item.detail` 에 저장한다. 사용자 실행 한도로 거절되면 PR1 처럼 `FAILED`, 까닭 `BUSY` 다. 판정 직후 그 문항이 만든 예약 작업을 지우고 남긴 카드를 거절한다. 실행 도중 발화해 비용이 들고 사용자 실행 자리를 잡지 않게 한다. 통과했고 `keepConversation` 이 아니면 그 뒤 대화를 지운다.
5. 모두 끝나면 묶음 결과를 계산해 `PASSED`(모든 고른 묶음이 통과)나 `FAILED` 로 끝낸다. 문항이 만든 것은 4번에서 문항마다 이미 비웠고, 모두 비웠으면 「비우기 끝남」 을 적는다. 마무리하지 못해 `RUNNING` 으로 남은 문항은 실패로 닫는다.

사용자 실행 한도(`max-running` 5)는 평가 한 문항(위임이나 승인 뒤 다시 도는 turn 이면 둘)과 함께 도는 배포 뒤 확인(위임이면 둘)을 받는다. 평가가 만든 예약 작업은 판정 직후 지워 발화가 자리를 잡지 않는다. 그래서 평가는 문항을 차례로 돌고 확인과는 겹쳐도 된다. 겹쳐 `USER_BUSY` 가 나면 PR1 처럼 그 문항을 `BUSY` 로 적는다.
마감과 멈춤은 PR1 의 「기능마다 10분 마감」 과 같고 상한만 묶음 값이다. 넘으면 그 문항만 `TIMED_OUT` 이다. 테스트와 e2e 는 설정 `assistant.quality.eval-timeout-override`(기본 없음)로 모든 묶음의 상한을 줄인다.
재기동 때 `RUNNING` 인 `EVAL` 줄은 `FAILED`, 까닭 `INTERRUPTED` 로 끝낸다. 끝내지 못한 문항은 실패로 적어 대화를 30일 남긴다(스펙 DECISION37).

### 여러 차례와 승인 카드

차례마다 `send` 가 돌아온 뒤 그 대화의 `connector_action` 가운데 이번 차례가 만든 `PENDING` 줄을 찾는다(`DeployCheckObserver` 가 이미 읽는 조회). `card` 가 `approve` 면 `ConnectorActionService.approve(평가 사용자, actionId, null, false)`, `reject` 면 `reject` 를 부른다. 화면 단추와 같은 서비스다(`ConnectorActionController`).
`card` 를 적지 않았는데 카드가 뜨면 `leave` 로 본다. 남긴 카드는 판정 직후, 대화를 지우기 전에 거절한다(스펙 REQ16).
카드를 누르면 결과가 대화로 가고 에이전트가 한 번 더 돌 수 있다(`ConnectorActionListener`, `NextTurnDispatcher`). 그래서 다음 차례는 위임과 같은 끝남 조건(대화에 도는 turn 이 없고, 전할 결과를 모두 전했고, 도는 전달 묶음이 없음)을 기다린 뒤 보낸다. 이 기다림도 문항 상한 안이다. 판정은 문항의 모든 루트 실행 트리와 마지막 답을 본다. `expect.cardStatus` 는 마지막으로 누른 줄의 상태를 본다.
`approve` 차례에서 구매와 금융 카드(저장 위험도 `PURCHASE`, `FINANCIAL`)는 `EvaluationSpendGuard.forbids` 로 물어 누르지 않고 `PENDING` 으로 둔 채 다음 카드로 간다. 실패로 세지 않고 마지막으로 누른 줄에도 넣지 않는다. 결제는 평가에서도 사람만 승인한다([평가 사용자를 실제 사용자처럼 쓰기](../evaluation-user-access/design.md) 의 "구매와 금융 승인").
차례에 `actions` 가 있으면 `before` 동작을 보낸 직전에, `after` 동작을 차례의 끝남 기다림 뒤에 누른다. 동작마다 새 루트 실행을 잠깐 기다린 뒤 같은 끝남 조건을 기다린다. 사람의 답을 받는 동작(`ask-answer`, `handoff-finish`)이 있는 차례는 질문 카드나 열린 넘기기 카드(연결 카드는 빼고)에서 멈춘 것도 끝남으로 보고, `approval-unexecuted` 나 `approval-retry` 가 있는 차례는 승인 카드를 남긴 채 끝남으로 본다. 대상을 하나로 정하지 못하거나 서비스가 거절하면 그 문항을 `FAILED`, 까닭 `ACTION_FAILED` 로 적고 남은 차례를 보내지 않는다. 실패 문구는 `failures` 에 "n번째 차례 앞(또는 뒤) 동작 <종류>: <까닭>" 으로 남고, 이 줄은 묶음의 `errors` 로 센다.

### 판정

`test/model-eval/concepts/score.ts` 와 `test/model-eval/answer/score.ts` 의 판정을 Java 의 순수 함수로 옮긴다. 답변 품질은 사진 요청 판정(`photo-request`)과 답 형식 검사(`formatCheck`)까지 옮긴다. 사람 비교 결과를 받는 `--compare` 는 옮기지 않는다. 통과 판정에 쓰지 않는 속도 참고 값(걸린 시간 평균, 도구 수, 도구 차례)도 옮기지 않았다. 화면과 정리 PR 이 속도 참고 값을 옮기지 않기로 확정했다. 통과 기준에 쓰지 않았고 실행 트리에서 다시 셀 수 있다. 문항마다 `elapsedMs` 는 남긴다. 사람 판정을 적을 자리는 PR2b(REQ8)가 만들고, 그때까지 답변 품질 묶음은 규칙 기준을 넘으면 지금처럼 「사람 비교 대기」 로 보인다. 옮긴 판정은 같은 입력에 같은 결과를 내는지 옛 테스트의 사례를 그대로 단위 테스트로 옮겨 본다(REQ6).
출처 링크 열어 보기는 GET 으로 열고 본문은 읽지 않는다. `shared` 로 꺼낸 공개 주소 읽기를 쓴다. 호스트를 풀어 공개 IP 일 때만 그 IP 에 고정해 연결하고, 넘겨주기(redirect)마다 다시 본다. 이름 풀이를 바꿔치기해 내부 주소로 가는 것을 막는다. 링크 사진 받기와 같은 금지 목록을 쓰고, https 와 http 의 기본 포트만 연다. 검사에 걸려 열지 않은 주소(내부 주소, 금지 목록, 다른 포트, 금지 목록이 비어 모두 막힘)는 「확인 못 함」 이고 비율에서 뺀다. 연결 실패, 풀리지 않는 이름, 시간 초과(링크 하나 15초)는 옛 판정(`docs/features/chat/answer-quality/README.md` 의 「세는 규칙」)처럼 닫힘이다. 연결·읽기 제한 시간과 넘겨주기 상한(기본 5회)은 링크 사진 받기 설정을 함께 쓴다. 옛 스크립트는 넘겨주기를 20회까지 따라갔고 사이트 하나에 15초를 기다렸으므로, 느린 사이트와 넘겨주기가 긴 주소는 옛 결과보다 닫힘이 늘 수 있다. IP 글자 호스트와 한글 도메인은 주소 검사에 걸려 확인 못 함이다. 답은 문항의 모든 루트 실행의 글이 있는 답이고, 사진 요청과 맡기기는 모든 루트 트리의 끝난 도구 사건으로 본다. 옛 score 는 마지막 사용자 turn 의 트리만 봤지만 답변 품질 문항은 한 차례라 위임 결과를 전하는 자동 turn 의 사건이 더해질 뿐이다.
무엇을 물을지 모델에 맡기는 문항은 `asks` 로 물었는지만 보고, 무엇을 몇 개 물었는지는 `meaning` 으로 본다. 답변 품질의 사진 요청과 보충 글 판정도 정규식이 아니라 같은 판정 모델이 본다(`EvalObservations`). 기준은 [사용자 프로필 설계](../../memory/user-profile/design.md) 의 "검증 전략"이 갖는다.
`instructionIncludes` 는 답이 링크한 예약 작업의 지시문을 `TaskService` 로 읽어 본다.
`instructionIncludes` 를 쓰는 문항은 `linkPrefixes` 에 `/tasks/` 를 넣어야 묶음을 읽을 수 있다.

### 저장: `eval_run` 과 `eval_item` 의 `EVAL`

평가 한 번은 `eval_run` 한 줄이고 문항 하나는 `eval_item` 한 줄이다. 아래 `items` 는 문항마다 `eval_item.detail` 에 저장하고 읽을 때 문항을 시작한 순서로 합친다. 나머지는 `eval_run.result_json` 에 둔다.

| 칸 | `EVAL` 에서 |
| --- | --- |
| `kind`, `trigger_type` | `EVAL`, `ADMIN`. PR2b 가 `SCHEDULED` 를 더한다 |
| `result_json` | `{tier, model, bundles[], items[], cleaned, isolatedAt, cleanupAbandoned}`. `bundles` 는 묶음마다 `id`, `status`, `passed`, `ran`, `skipped`, `errors`(판정까지 가지 못한 문항 수: 시간 초과, 보내기 거절, 한도 거절, 카드 실패, 답 없음, 평가가 멈춰 돌지 못함(`NOT_RUN`). 이 수가 하나라도 있으면 묶음은 비율을 넘어도 통과가 아니다. 옛 평가가 보내기와 읽기 오류를 "오류" 로 따로 둔 것과 같은 뜻이고, 카드 실패도 문항이 판정까지 가지 못한 것이라 같이 센다). `model` 은 모델을 고정한 평가의 `{provider, model, reasoningEffort}` 이고 단계로 돈 평가는 null 이다. `items` 는 문항마다 `bundle`, `question`, `tag`(묶음 파일의 문항 분류), `usage`(아래 "모델을 고정한 평가" 의 문항 사용량), `status`(`RUNNING`, `PASSED`, `FAILED`, `TIMED_OUT`, `SKIPPED`), `reasonCode`(평가 환경 오류면 `ENVIRONMENT`), `failures`(규칙 미달의 고정 코드와 대상. 질문 카드가 기대와 다르면 `ASK_MISMATCH`, 정하지 않은 질문에서 멈추면 `UNEXPECTED_ASK`, 답한 뒤 기억을 남기면 `MEMORY_AFTER_ASK`, 합성 주문서의 기록이 다르면 `SYNTHETIC_ORDER`, 모의 사이트의 쓰기 기록이 다르면 `SYNTHETIC_WRITE` 뒤에 문구를 잇는다. 코드 없이 `RULES` 를 적으려 하면 경고 로그를 남긴다), `elapsedMs`, `startedAt`, `conversationId`(비우기용 내부 번호, 시작 때 적는다), `conversationPublicId` 와 `executionIds`(실패나 `keep` 만, 30일), `keep`, `timing`(문항 첫 차례의 `firstDisplayMs`, `firstAnswerMs`, `completedMs`. 아래 "문항의 응답 시간"), `made`(차례 동작이나 문항 준비가 만든 것의 `{kind, id}` 목록. 비우기와 다시 비우기가 읽는다. 종류와 지우는 길은 [평가 문항이 화면 단추를 누르기 설계](../eval-screen-actions/design.md) 의 "비우기" 가 갖고, 비우는 길이 아직 없는 종류는 비우지 못한 것으로 남는다). `cleaned` 는 모든 문항이 만든 것을 지웠는지다. `isolatedAt` 과 `cleanupAbandoned` 는 아래 비우기 절에서 설명한다. 답변 품질 기준의 묶음에는 `answer`(출처 문항 통과 수와 전체, 열린 링크와 확인한 링크, 확인 못 한 링크, 날짜 통과, 형식을 어긴 문항 수와 형식을 본 문항 수, 출처 링크 합, 기준 미달 코드 `reasons`), 문항에는 `answer`(보는 것, 그것을 채웠는지, 출처 링크와 열림, 닫힘, 확인 못 함 수, 형식 참고 칸, 마지막 답이 보충 글인지 `supplement`. 이 칸이 생기기 전의 기록은 null)를 더한다. 문항의 `turns` 와 `usageByModel` 은 아래 "차례와 모델마다의 합" 이 갖는다. 답 본문과 주소는 담지 않는다 |

`result_json` 의 모양이 `kind` 마다 다르다. `kind` 별 읽기와 쓰기는 domain 의 정적 codec(`EvalResult`, `ScenarioResult`, `FeatureResultsConverter`)이 하고, `QualityRun` 은 `kind` 가 맞지 않는 읽기와 쓰기를 거절한다. `item_count` 는 `EVAL` 에서 고른 문항 수이고 PR1 의 `record` 처럼 결과 수로 덮지 않는다. 답 본문과 질문 본문은 담지 않는다.

**재기동 처리와 하루 정리도 `kind` 를 본다.** 재기동 처리는 종류마다 도는 줄을 따로 닫는다. 하루 정리는 결과가 아니라 대화의 자리로 지울 것을 찾고, 다시 비울 때 주인의 `kind` 로 비우는 범위를 정한다. 통과한 `EVAL` 줄의 `keepConversation` 대화도 30일 뒤 지운다.

#### 차례와 모델마다의 합

문항 결과는 어느 차례에서 멈췄는지(`turns`)와 모델마다 얼마를 썼는지(`usageByModel`)도 담는다. 까닭과 화면은 [어드민과 평가를 비서에서 떼어 낸 서비스 설계](../admin-eval-service/design.md#새로-저장할-값)가 갖는다. 이 칸이 생기기 전의 결과는 빈 목록으로 읽는다.

`turns` 는 시작한 차례마다 `index`(1 부터), `startedAt`, `elapsedMs`, `state`, `step` 이다. `EvalRunner` 가 차례를 시작할 때와 `step` 이 바뀔 때 `EvalRuns.recordTurns` 로 바로 적고, 닫은 모양은 문항 결과와 함께 적는다. 같은 일을 기다리는 동안에는 적지 않는다. 차례를 적지 못해도 문항은 이어 간다.

- `state` 는 `RUNNING`, `DONE`, `STOPPED` 다. 통과하지 못한 문항의 마지막 차례만 `STOPPED` 다. 통과했거나 건너뛴 문항에는 `STOPPED` 가 없다.
- `step` 은 그 차례가 마지막으로 하던 일이다.

| `step` | 하던 일 |
| --- | --- |
| `PREPARE` | 보내기 전의 준비. 첫 차례에는 문항 준비가 든다 |
| `ACTION` | 차례에 적힌 화면 단추 동작 |
| `ANSWER` | 보내고 답을 기다림. 맡긴 일의 결과를 전하는 답을 기다리는 것도 든다 |
| `DELEGATED` | 도는 답 없이 맡긴 일이 끝나기를 기다림 |
| `CARD` | 승인 카드나 질문 카드를 다룸 |
| `JUDGE` | 모든 차례를 마치고 답을 판정함 |

- 모든 차례를 마치고 규칙에 미달하면 마지막 차례가 `STOPPED`, `JUDGE` 다. 환경 오류나 다른 모델의 답이라 판정을 버린 문항(`ENVIRONMENT`, `MODEL_MISMATCH`, 실행이 실패했거나 판정하고 비우다 예외가 난 `RUN_FAILED`)은 `ANSWER` 로 되돌려, 답이 기대와 달랐다고 읽히지 않게 한다.
- 서버가 다시 떠 끊겼거나 마감이 지난 문항은 도는 차례를 `STOPPED` 로 바꾸고 `step` 을 그대로 둔다. 언제 멈췄는지 모르므로 `elapsedMs` 는 비운다.
- `elapsedMs` 에는 판정하고 비우는 시간을 넣지 않는다.

`usageByModel` 은 `provider`, `model` 마다 `executions`, `inputTokens`, `outputTokens`, `costMicros`, `judge` 다. 문항을 마칠 때 `usage` 와 같은 실행 줄을 한 번 읽어 센다.

- `judge` 가 거짓인 줄을 모두 더하면 `usage` 의 실행 수, 토큰, 금액과 같다. 모델을 정하기 전에 실패한 실행도 `provider` 와 `model` 이 null 인 줄로 둔다.
- `judge` 가 참인 줄은 답의 뜻을 채점한 모델(`ScenarioMeaningJudge`)이다. 대화에 붙지 않는 실행이라 `EvalRunner` 가 번호로 찾고, `usage` 에는 넣지 않는다. 지금까지 센 비용과 비교가 끊기지 않는다.
- 금액이 확정되지 않은 실행이 있는 모델은 `costMicros` 만 null 이다. 그때는 `usage` 의 금액도 null 이다. 화폐 칸은 두지 않는다. 금액은 환산액과 같은 화폐다.

### 비우기

**문항이 만든 것은 그 문항의 대화 번호로 찾는다.** 평가 사용자의 대화는 문항마다 새로 만들므로 대화 번호가 문항을 가린다. 함께 도는 배포 뒤 확인의 것은 대화가 달라 섞이지 않는다.

| 만든 것 | 찾는 길 | 지우는 길 |
| --- | --- | --- |
| 예약 작업 | 루트 실행이 만든 것은 `task.conversation_id`(`task_create` 가 원래 대화를 넣는다, `TaskAgentRequests`). 위임 자식이 만든 것은 대화 칸이 비므로, 그 문항이 도는 동안 생긴 평가 사용자의 대화 칸이 빈 작업 가운데 배포 뒤 확인의 고정 지시문이 아닌 것 | 판정 직후 보관 처리한다 |
| 기억 | 그 대화의 `memory_capture`(`MemoryCaptureService.capturesOf`) | `CREATED` 와 `PROPOSED` 는 그 기억을 지우고, `UPDATED` 는 늦은 것부터 되돌린다(`undo`). 준비 때 넣은 기억이 고쳐졌으면 되돌아온다 |
| 할 일 | `follow_up.conversation_id` | `followup` 에 더하는 대화 단위 지우기 |
| 승인 줄 | `connector_action.conversation_id` | 기다리는 줄을 거절로 닫는다. 승인 줄은 감사 기록이라 줄 자체는 남는다(`ConnectorConversationActionPurge`) |
| 브라우저 붙잡기 | 그 대화의 열린 넘기기 카드(`ConnectorHandoffRepository.findOpen`, 연결 카드는 뺀다)와 차례 줄에 그 대화 번호로 선 열쇠 | 카드는 이어 가지 않고 놓는다(`StoppedWorkRelease`, 하위 작업의 카드면 그 하위 작업을 그만둔다). 승인한 실행이 아직 돌아 놓지 못하면 비우기를 끝내지 않아 다시 비우기가 다시 놓는다. 차례 줄에서는 그 대화의 쥔 쪽, 맡아 둔 자리, 기다리는 일을 빼고 끝난 창을 정리한 뒤 다음 일에 차례를 준다(`BrowserTurnSeats.dropConversation`). 결제 카드나 확인을 기다리는 일이 남으면 다음 문항의 브라우저 호출이 "다른 작업이 확인을 기다린다" 로 막히기 때문이다. 차례 줄은 메모리라 다시 비우기는 카드만 다시 놓는다 |
| 보관본 | PR1 의 `ArtifactVaultFinder.putIdsOf` | 판정 직후 통과·실패와 상관없이 지운다(스펙 REQ17) |
| 사용자 프로필과 진행 상태 | 평가 사용자의 줄 | 문항 앞과 뒤에 켜진 빈 상태로 되돌린다(위 "묶음 파일" 의 `setup`). 대화로 찾지 않으므로 다시 비우기는 보지 않고, 되돌리지 못했으면 다음 문항 앞에서 되돌린다 |
| 준비한 기억 | 대화의 자리에 적은 `made`(종류 `memory`). 만든 직후 번호를 적는다 | 대화의 기억을 되돌린 뒤 그 번호의 기억을 지운다. 평가 사용자의 것이 아니면 지우지 않는다 |
| 대화와 결과물 | 문항 대화 | 통과하면 바로, 실패와 `keepConversation` 은 30일 뒤(PR1 의 `dropConversation`) |

대화를 여는 트랜잭션에서 그 대화의 자리에 비울 것의 줄을 적는다([남긴 대화와 비우지 못한 것](../admin-eval-service/design.md#남긴-대화와-비우지-못한-것)). 끊겨도 무엇을 지울지 남는다. 문항이 시작할 때 대화 번호를 그 문항의 `eval_item.detail` 에도 적어 화면이 대화로 가는 길에 쓴다.
새 대화로 보내는 차례가 있는 문항은 판정할 대화를 `conversationId` 에, 그 앞 대화를 `setupConversationIds` 에 적고 새 대화를 열 때마다 다시 적는다. 비우기는 두 칸의 대화를 모두 본다. 앞 대화는 판정에 쓰지 않아 자리에 지울 때를 지금으로 적고 비운 뒤 바로 지운다. 다시 비우기도 자리를 보고 앞 대화를 지운다.
문항마다 판정 직후 남긴 카드를 먼저 거절로 닫고, 그 거절로 다시 도는 turn 과 위임 결과 전달이 끝나기를 기다린 뒤 위 표를 지운다. 모든 문항을 비웠으면 실행 끝에 줄에 「비우기 끝남」 을 적는다. 다시 비울 때는 그 대화를 쓰기 시작한 때부터 줄이 끝난 시각까지 생긴 대화 칸 빈 작업만 고른다. 대화와 결과물은 통과하고 다 비웠으면 바로, 나머지는 하루 정리가 30일 뒤 지운다.
비우기를 마치지 못한 `EVAL` 줄(끊김, 비우기 실패)은 재기동 처리, 다음 실행 시작, 하루 정리가 다시 지운다(스펙 DECISION37). 그래서 수동 실행이 다시 없어도 남은 예약 작업이 하루를 넘겨 발화하지 않는다. 작업 폴더 파일 삭제의 형식 오류는 아래 예외를 따른다.
실행 슬롯은 줄이 끝나도 비우기를 마칠 때까지 쥐고, "비우기 끝남" 과 같은 트랜잭션에서 놓는다. 재기동으로 끊긴 줄도 다시 비우기가 끝나야 놓는다. 정리 기한을 넘긴 줄은 다음 시작이나 하루 정리가 `result_json.isolatedAt` 에 격리 시각을 적고 슬롯을 놓는다. 남은 것은 그 줄의 문항 대화로 묶여 있어 다시 비우기가 계속 찾고, 다음 실행은 자기 문항 대화의 것만 비운다. 격리는 관리자 응답에 넣지 않고, 관리자 알림은 [시나리오 검증 설계](../scenario-checks/design.md)의 PR5 전까지 경고 로그로만 남는다.

작업 폴더 파일의 삭제 요청을 권한 도우미가 `INVALID_REQUEST` 로 거절하면 그 경로의 재시도를 중단한다. 다른 정리는 계속한다. 거절된 경로만 남으면 `result_json.cleanupAbandoned` 를 참으로 적고 `isolatedAt` 에 격리 시각을 남긴 뒤 같은 트랜잭션에서 슬롯을 놓는다. 파일이 남아 있어 `cleaned` 는 거짓으로 유지한다. 다음 다시 비우기는 정리를 중단한 줄을 고르지 않는다.

**PR1 배포 뒤 확인의 기억 지우기도 대화로 바꿨다.** 예전에는 확인 시작 뒤 생긴 기억을 모두 지워 함께 도는 평가 문항이 막 만든 기억까지 지웠다. 이제 기능마다 그 대화의 `memory_capture` 로 되돌린다(`DeployCheckCleaner.forgetCaptured`). 그 대화가 만들거나 제안한 기억은 지우고, 고치기만 한 기억은 늦게 고친 것부터 되돌린다. 그 대화가 지운 기억(`memory_forget`)은 되돌리지 않고 지우기를 바로 확정한다. 지우기 문항은 같은 대화에서 기억한 것을 지운다.

### 평가 실행 API

| 요청 | 응답 |
| --- | --- |
| `GET /api/v1/admin/quality/eval-bundles` | 묶음 목록(`id`, `title`, 문항 수, 상한) |
| `GET /api/v1/admin/quality/eval-bundles/{bundleId}/questions` | 평가가 도는 문항과 90일 안의 마지막 결과 |
| `GET /api/v1/admin/quality/eval-bundles/{bundleId}/questions/{questionId}?days=90` | 문항 하나의 차례, 기대, 상한과 기간 안의 결과. 쉬거나 빠진 옛 문항도 결과가 있으면 글 없이 준다 |
| `GET /api/v1/admin/quality/evals/overview?days=14` | 고른 기간의 합계와 바로 앞 기간, 까닭, 두 번 이상 이어서 막힌 문항, 묶음, 정한 모델마다의 시간과 토큰, 비용, 도는 중인 평가와 지금 차례. 막힌 문항에는 마지막 결과가 멈춘 차례의 번호가 있다. `days` 는 1 부터 90 까지고 벗어나면 400 이다. 까닭 코드의 나눔은 `EvalCause` 한 곳이 정한다 |
| `GET /api/v1/admin/quality/evals/{publicId}/comparison` | 문항마다 같은 문항을 같은 모델(단계로 돌았으면 같은 단계)로 돌린 바로 앞 결과. 없으면 null |
| `POST /api/v1/admin/quality/evals` | 본문 `{bundles: [id...], tier, model, requestId, expectedAdminId}`. `model`(`{provider, model, reasoningEffort}`)은 아래 "모델을 고정한 평가" 이고 `tier` 와 함께 주면 400 이다. `bundles` 가 비면 전체, `tier` 가 없으면 평가 사용자에게 걸리는 기본 단계(스펙 DECISION41). 202 와 새 줄. 같은 그룹의 도는 평가가 있으면 새로 만들지 않고 200 과 그 줄(PR1 의 확인 시작과 같다). 화면과 스크립트는 200 이면 "평가가 돌고 있다" 를 보인다. 다른 그룹의 평가나 시나리오, 비우기를 마치지 못한 지난 줄이 실행 슬롯을 쥐었으면 그 줄 없이 409 `QUALITY_RUN_BUSY`. 평가 전용 사용자가 없으면 409 `EVALUATION_USER_MISSING`, 기본 에이전트가 없어 준비가 덜 됐으면 409 `EVALUATION_USER_NOT_READY`. 없는 묶음 id 는 400 `QUALITY_EVAL_BUNDLE_UNKNOWN`, 모르는 단계는 400 |
| `GET /api/v1/admin/quality/evals?cursor=` | 최근 순 목록. 품질 화면의 「실행 기록」 탭 |
| `GET /api/v1/admin/quality/evals/{publicId}` | 한 줄과 묶음 결과, 문항 결과. 문항 결과의 `cause` 는 까닭 코드를 `EvalCause` 로 나눈 값이다. `environmentError` 는 PR1 의 확인과 같은 뜻이다(「평가 환경 오류」) |
| `GET /api/v1/admin/quality/conversations/{publicId}/messages` | 평가 사용자의 대화만 연다. 남겨 둔 실패 대화와 사람 비교 문항의 답을 관리자가 읽는다. 다른 사용자의 대화는 404 다(PR1 의 트리 조회와 같은 이유, 이 문서 DECISION8) |

### 화면

품질 화면의 「실행 기록」 탭(`/admin/quality/runs`)에 평가 목록을 그린다. 줄마다 시각, 고른 묶음, 모델 단계, 결과, 걸린 시간이다. 줄을 누르면 그 평가의 화면(`/admin/quality/runs/{publicId}`, [어드민과 평가 서비스의 1단계](../admin-eval-service/design.md#1단계-화면과-읽기-api))이 열린다. 그 화면이 묶음 결과와 문항 결과를 보이고, 실패와 사람 비교 문항의 대화 보기(위 메시지 API)와 실행 트리 보기(PR1)로 잇는다.
「지금 돌리기」 는 묶음을 여럿 고르고(기본 전체) 모델 단계를 고르는 작은 창이다. 도는 평가가 있으면 단추를 막고 「평가가 돌고 있다」 와 그 줄로 가는 길을 보인다.
시작 응답의 평가 번호와 상태가 맞을 때만 접수 안내와 그 평가의 링크를 남긴다. 목록이 아직 비어 있어도 받은 번호를 버리지 않는다.
시작 여부를 모르는 응답과 연결 오류는 재시작을 막고 기록을 다시 읽는 길을 보인다. 받은 번호가 있으면 같은 번호의 조회로만 상태를 확인한다.

시작 API 의 선택 `requestId` 는 시작 전 만든 UUID 다. 화면은 열었을 때의 관리자 번호 `expectedAdminId`도 보내고 현재 인증된 관리자와 다르면 실행 전에 거절한다. 그룹과 관리자는 인증 결과로만 정한다. 같은 관리자와 그룹에서 같은 번호를 다시 보내면 상태가 끝났어도 원래 접수한 실행만 200 으로 돌려준다. 고른 묶음과 순서, 모델 단계와 고정 모델의 조건이 다른 경우는 400 이다. 새로운 실행이나 이미 도는 같은 그룹의 실행을 선택할 때 접수 줄을 같은 실행 슬롯 잠금 및 평가 DB 트랜잭션에 적는다. 실제 실행을 여는 것은 등록한 새 실행에서 한 번뿐이다. 새 조회 주소 `GET /api/v1/admin/quality/eval-start-receipts/{requestId}` 는 그 관리자와 그룹의 접수 실행만 읽는다. 다른 관리자나 그룹, 없는 번호는 404 다. 404 와 연결 오류는 접수하지 않았다는 증거가 아니다. 새 요청을 자동으로 보내지 않는다. 화면은 시작하기 전에 브라우저의 공통 잠금 아래 이 번호를 관리자별 보관함에 적는다. 새로 읽거나 지시문과 실행 기록 화면 사이를 오가거나 다른 탭을 열어도 같은 번호로 접수 여부를 조회한다. 공통 잠금이나 보관함을 쓸 수 없으면 시작하지 않는다. 이전 번호의 완료를 확인하거나 서버가 시작을 명시적으로 거절한 뒤에만 새 요청을 만들 수 있다. 다른 브라우저나 기기에는 이 보관함을 옮기지 않는다.
이 안내는 열린 화면에 남으며 서버에 새 접수 기록이나 별도 재시도 요청을 만들지 않는다.


### 모델을 고정한 평가

같은 묶음을 모델만 바꿔 돌려 비교할 때 쓴다(#1069 무료 모델 파일럿). 단계는 그룹 단계표를 거치므로 단계만으로는 어느 모델이 돌았는지 고정하지 못한다.
Hermes 는 `openrouter` 를 모델 카탈로그를 주는 provider 로 이미 지원한다([Hermes 계약](../../../../hermes/docs/contract/runs-api.md) 의 모델 목록 칸). 그래서 Hermes 쪽 변경 없이 평가 profile 에 인증만 넣으면 된다.

- 평가 시작 요청의 `model` 이 있으면 실행기가 문항 대화를 여는 트랜잭션에서 그 대화의 자리에 모델을 적고, 문항을 비우면 함께 없어진다. `chat.modelchoice` 의 `EvaluationModelPins` 가 그 칸을 읽는다. `ModelTierService` 의 `resolve`, `resolveAutomatic`, `resolveDelegated` 는 고정된 대화면 단계와 범주를 보지 않고 그 모델을 돌려준다. 그래서 사용자 turn, 카드 뒤 자동 turn, 맡긴 실행, 대화 요약이 모두 그 모델로 간다. 숨긴 모델 판정은 그대로 한다.
- 모델을 고정하면 답의 뜻과 답변 품질의 추가 질문에도 같은 제공자와 모델, 요청 강도를 넘긴다. 고정하지 않으면 채점은 평가 사용자의 기본 설정을 따른다. 규칙만으로 끝나면 채점 모델을 부르지 않는다.
- 로그인 대기 등으로 위임을 열어 둔 채 판정하면 위임 실행 번호로 조회한 `runtime` 의 제공자와 모델만 쓴다. 요청값이나 앞 실행이 남은 세션으로 보충하지 않는다. 완료한 위임은 저장한 기록을 쓴다.
- 고정 평가에서 실행이나 세션 조회로 제공자와 모델을 함께 확인하지 못하면 답변은 `RUN_FAILED`, 의미 채점은 `JUDGE_FAILED` 로 판정에서 뺀다. 답변 모델 목록이 비어도 같다. 비용 계산에 쓰는 요청값은 사용 근거로 인정하지 않는다.
- 채점 실행은 번호로 찾아 `usageByModel` 의 `judge` 줄에 따로 센다. 고정한 제공자나 모델과 다르면 `MODEL_MISMATCH`, 채점 실행 기록이 빠지면 `JUDGE_FAILED` 로 판정에서 뺀다.
- 고정은 평가 대화의 자리에만 둔다. 그룹 단계표와 대화의 단계 칸은 바꾸지 않아 사람의 대화와 함께 도는 배포 뒤 확인은 영향을 받지 않는다. 배포 뒤 확인도 관리자가 모델을 정했으면 자기 대화를 같은 방법으로 고정한다("배포 뒤 확인의 모델"). 재기동해도 비우기 전까지 남아(기본 대화방은 재기동 때 바로 푼다), 끊긴 대화에서 늦게 도는 실행도 고정한 모델로 간다.
- 문항을 마칠 때 문항이 처음 쓴 대화의 첫 실행(보내기가 받은 `started` 사건의 실행 번호)에서 첫 표시, 첫 글자, 완료 시간을 읽어 `timing` 에 적는다. 이 절이 "문항의 응답 시간" 이다. 대화를 지우기 전후와 상관없이 실행 줄에서 읽는다. 판정까지 가지 못한 문항도 관측한 값만 남기고, 완료는 성공했고 맡긴 결과가 모두 전해졌을 때만 있다. 실행 전에 거절된 문항은 비어 있다. 평가 전용 사용자의 실행은 응답 시간 범위가 `EVAL` 이라 관리자 응답 시간 묶음에 들지 않는다. 같은 묶음의 평가끼리 비교는 `GET /api/v1/admin/quality/eval-bundles/{bundleId}/response-times` 가 평가 한 번당 한 줄(평가 시각, 단계 또는 고정 모델, 세 지표 중앙값, 시간이 있는 문항 수)로 낸다. 시간 기록을 남기기 전의 평가는 나오지 않는다([응답 시간 추이 설계](../response-time-trends/design.md) 의 "품질 평가").
- 문항을 마칠 때 문항의 모든 대화(앞 대화 포함)의 루트와 자손 실행을 세어 `usage` 에 적는다. 실행 수, 끝난 도구 사건 수, 입력과 출력 토큰, 금액(실제 청구액, 없으면 환산액), 실제로 돈 provider 와 모델과 강도(실행 줄의 값, 곧 Hermes 가 알려 준 실제 경로), 실패한 실행의 오류 코드다. 금액이 확정되지 않은 실행이 있으면 확정될 때까지 최대 2분 기다렸다 센다. 그래도 남으면 그 문항의 금액만 비우고 평가는 계속한다([하루 한도 설계](../usage-daily-quota/design.md#금액-정산)). 단계로 돈 평가도 같은 칸을 적어 기준 모델의 실제 경로를 남긴다. Control Plane 이 부른 화면 판단(로그인, 결제, 주문)과 답 중 글 판단은 대화 없이 정한 판단 단계로 돌아 고정한 모델과 상관이 없으므로 토큰과 금액에는 더하되 실제로 돈 모델에는 넣지 않는다. 판단 실행은 `agent_execution.login_judge` 표시 하나로 가린다.
- 규칙 판정의 통과와 미달에 상관없이 판정한 대화의 마지막 루트 실행이 실패했거나 성공하고도 답이 비었으면 그 문항은 `FAILED`, 까닭 `RUN_FAILED` 이고 판정까지 가지 못한 문항으로 센다. 실행이 실패해도 보내기는 끝난 것으로 돌아와 규칙 판정까지 가므로, 무료 한도나 제공업체 장애가 품질 미달로 섞이거나, 부르지 말아야 할 도구만 보는 문항이 답 없이 통과하지 않게 한다. 사람이 멈춘 실행은 답이 없어도 정상이라 이 규칙에 들지 않는다.
- 고정했는데 다른 provider 나 모델로 돈 실행이 있으면 그 문항은 `FAILED`, 까닭 `MODEL_MISMATCH` 이고 판정까지 가지 못한 문항(묶음의 오류)으로 센다. 다른 모델의 답은 고정한 모델의 품질이 아니기 때문이다.
- 맡긴 실행도 같은 모델로 가므로 맡은 에이전트의 profile 에도 그 provider 의 인증이 있어야 한다. 파일럿 묶음은 맡기기 문항을 두지 않는다.
- 유료 경로로 넘어가지 않게 하는 것은 세 겹이다. profile 의 `fallback_providers` 는 비어 있고(Hermes 계약), `run-eval.ts` 는 OpenRouter 모델 id 가 `:free` 로 끝나지 않으면 `--allow-paid` 없이 거절하며, 다른 모델로 돈 실행은 위 `MODEL_MISMATCH` 로 드러난다.
- `run-eval.ts` 의 `--provider`, `--model`, `--reasoning-effort` 가 이 요청을 보내고, 보고서 끝에 문항 `tag` 별 비교표(품질 통과율, 완료율, 평균 시간, 도구 호출, 토큰, 금액, 판정 못 한 까닭)를 낸다. 품질 통과율은 판정까지 간 문항 가운데 통과 비율, 완료율은 돈 문항 가운데 판정까지 간 비율이다. 무료 한도나 제공업체 장애는 판정 못 한 까닭과 실패 실행의 오류 코드로 드러나고 품질 통과율에는 들지 않는다.

### 기능 PR 의 배포 뒤 확인

- 기능 PR 은 `quality/bundles/` 에 자기 기능 묶음 파일을 더하거나 문항을 더한다. 묶음 id 는 기능 폴더 id 를 쓴다.
- 배포 뒤 코디네이터가 `scripts/dev/run-eval.ts --bundle <id>` 로 돌린다. 스크립트는 관리자 API 로 시작하고 끝날 때까지 기다린 뒤 묶음 결과와 문항 결과 표를 낸다. 종료 코드는 0 통과, 1 미달, 2 실행 오류다. 토큰과 주소는 환경 변수로만 받고 출력하지 않는다.
- 루트 `AGENTS.md` 의 「Hermes 연동을 바꿨으면 배포 뒤 왕복시켜 본다」 를 「기능 묶음을 돌려 본다」 로 고치고, 묶음으로 못 하는 확인만 사람 계정으로 한다는 예외를 적는다(스펙 REQ18).
- 서비스 개념 스펙 REQ6, DECISION33 과 설계 「평가 세트」, `docs/features/chat/answer-quality/README.md` 의 실행 방법을 이 길로 고친다.

### 실패와 일관성

| 상황 | 처리 |
| --- | --- |
| 평가를 두 번 시작 | 공통 시작 잠금(`QualityRunSlot.underLock`) 안에서 `RUNNING` 인 `EVAL` 을 찾아 하나만 만들고, 둘째 요청에는 200 과 그 줄을 돌려준다 |
| 함께 도는 배포 뒤 확인 | 막지 않는다. 둘 다 자기 대화 번호로 만든 것을 찾아 서로의 것을 지우지 않는다 |
| 묶음 파일 형식 오류 | 그 문항만 반영하지 않고 로그에 남긴다. 평가는 평가 DB 의 앞 글로 돈다. CI 의 저장소 테스트가 먼저 막는다 |
| 링크 열기 실패, 시간 초과 | 그 링크는 「확인 못 함」. 문항 판정은 계속한다 |
| 승인 호출 실패 | 그 문항 `FAILED`, 까닭 `CARD_FAILED` |
| 비우기 실패 | 결과는 바꾸지 않고 경고 로그. 재기동 처리, 다음 시작, 하루 정리가 다시 지운다. 작업 폴더 파일 삭제의 형식 오류는 비우기 절의 예외를 따른다 |
| 서버 재기동 | `INTERRUPTED`. 재기동 처리가 바로 남은 것을 지운다 |

### 검증 전략

| ID | 경계와 환경 |
| --- | --- |
| REQ5 | 묶음 파일 형식 검사와 묶음 고르기는 단위·통합 테스트. 새 묶음 파일 하나를 테스트 리소스로 더해 실행기를 고치지 않고 도는지 본다 |
| REQ6 | 옮긴 판정 함수에 옛 `score.ts` 테스트 사례를 그대로 옮겨 같은 결과를 본다. 운영에서 PR2a 배포 뒤 두 묶음을 한 번 돌려, 옛 스크립트의 마지막 결과와 묶음 결과가 크게 다르지 않은지 사람이 본다. 그 뒤 옛 스크립트를 지운다 |
| REQ9 | 「지금 돌리기」 의 중복 시작(200 과 같은 줄)과 모델 단계 적용은 통합·단위 테스트, 화면은 브라우저 테스트 |
| REQ15 | 가짜 Hermes e2e 로 평가 한 번을 돌리고, 다른 사용자의 기억·할 일·예약 작업·대화 수가 전후로 같은지 센다 |
| REQ16 | 실행기 단위 테스트(`EvalRunnerTest`)가 대역으로 `approve`, `reject`, `leave`, 원고 저장 줄 차례를 돌려 승인 서비스 호출과 `cardStatus` 판정을 본다. 가짜 Hermes e2e 는 카드를 띄우지 않는다. 평가 사용자에게 붙는 플러그인은 준비가 칸을 비워 연결한 커리어 하나뿐이라 쓰기 도구가 실제 계정에 닿지 못한다. 운영의 실제 카드 승인은 기능 PR 이 `card` 를 적은 문항을 더하고 배포 뒤 돌릴 때 본다 |
| REQ17 | 통합 테스트로 문항의 대화로 만든 예약 작업·기억·할 일·승인 줄이 지워지거나 닫히는지, 준비 때 넣은 기억을 고친 문항 뒤 되돌아오는지, 배포 뒤 확인의 대화로 만든 것은 남는지, 「비우기 끝남」 이 없는 줄을 재기동과 하루 정리가 지우는지 본다. PR1 의 재기동 처리와 하루 정리가 `EVAL` 줄을 건드리지 않는지도 본다 |
| REQ18 | `run-eval.ts` 의 인자와 종료 코드는 단위 테스트. 문서 규칙은 리뷰가 본다 |

### PR2a 나눔

운영 코드 상한(1500줄)을 넘을 것이므로 나눈다(나누는 선과 순서는 사용자 2026-11-21). 구현해 보니 첫 PR 도 상한을 넘어 둘로 더 나눴다(코디네이터 2026-11-21). 각 PR 이 설계와 구현을 함께 담는다. 사용자 기억을 바꾼 서비스 개념 평가를 먼저 평가 사용자로 옮긴다.

| PR | 범위 | 남은 확인 |
| --- | --- | --- |
| 기록 종류와 묶음 판정 | 저장 형식의 `kind` 구분과 PR1 의 재기동·하루 정리·기억 지우기 변경, 보내기·마감의 `TurnDriver` 꺼내기, 묶음 파일 읽기, 서비스 개념 판정 옮기기와 그 묶음 파일(REQ5, REQ6 의 판정) | 배포 뒤 확인 한 번이 전과 같이 통과·실패를 내는지 본다 |
| 평가 실행기와 API | 평가 문항 비우기, 평가 실행기와 카드 처리, 평가 실행 API 와 e2e, 답변 품질 묶음 파일(`external`)과 `score-eval` 채점(REQ6 의 답변 품질 문항, REQ9 API, REQ15 부터 REQ17 까지) | 배포 뒤 두 묶음을 한 번 돌려 옛 스크립트의 마지막 결과와 비교한다 |
| 답변 품질 판정 옮기기 | 답변 품질 판정(형식 검사, 사진 요청 포함)을 Java 로 옮겨 묶음을 `external` 에서 `answer-quality` 규칙으로 바꾸기, 공개 주소 읽기 꺼내기와 링크 열기(REQ6 의 답변 품질 판정). `run-eval.ts`(REQ18 의 스크립트)와 어려운 답변 묶음 옮기기는 화면과 정리 PR 로 미뤘다. 운영 코드 상한 때문이다. 답변 품질 묶음은 옛 `score-eval` 과 같은 평가로 비교하려고 이 PR 에서는 모든 문항의 대화를 남긴다. `score-eval` 은 실행기가 통과로 적지 않은 문항을 오류로 보므로, 비교는 실행기가 통과로 본 문항에서 옛 채점이 미달인지와 묶음 숫자로 한다 | 배포 뒤 답변 품질 묶음을 한 번 돌려 옛 결과와 비교한다 |
| 화면과 정리 | 품질 화면의 평가 기록과 「지금 돌리기」, `run-eval.ts`, 어려운 답변 묶음을 `answer-quality` 규칙으로 옮기기, 답변 품질 묶음의 대화 남기기를 사람 비교 문항으로 좁히기, 옛 TypeScript 평가 스크립트 지우기(`test/model-eval/answer/`, `test/model-eval/concepts/`. 블로그 평가가 쓰는 `control-plane.ts` 는 남긴다), `AGENTS.md` 와 서비스 개념·답변 품질 문서 고치기(REQ6 의 지우기, REQ9 화면, REQ18) | 브라우저 테스트. 배포 뒤 「지금 돌리기」 로 묶음 하나를 돌려 결과가 보이는지 본다. |

## 결정

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 결과를 저장할 곳 | 새 테이블 하나(지금은 평가 DB 의 `eval_run`). PR2 정기 평가와 PR3 문항 후보도 이 표와 JSON 칸으로 받는다 | 사용자 2026-11-20 | 확인 한 번은 예약 작업과 수명과 뜻이 다르다(data-schema 「테이블을 추가하는 기준」 의 「본체와 수명이 다를 때」). `task_run` 은 예약 작업 줄과 예정 시각 유일 제약에 매여 가짜 작업 줄이 필요하고, `decision_feedback_event` 는 365일 뒤 지워진다 |
| DECISION2 | 평가 전용 사용자의 표시 | `app_user.evaluation` 컬럼 | 작성자 | 사용자당 참/거짓 하나는 본체 컬럼에 둔다(data-schema). 역할 값에 넣으면 권한 판정 코드가 모두 새 값을 알아야 한다 |
| DECISION3 | 평가 전용 사용자를 만드는 길 | 관리자가 품질 화면에서 한 번 준비한다. Control Plane 이 사람 더하기 흐름을 다시 쓴다. 실행 공간과 첨부 정책 등록만 운영 저장소가 먼저 한다 | 작성자 | 사람 더하기를 Control Plane 이 끝내는 기존 결정(ADR-018)과 같은 길이다. 정책 등록은 Control Plane 이 하지 못한다(`AgentPendingToolsets`) |
| DECISION4 | 파이프라인의 인증 | 기존 관리자 토큰. 새 인증 경계를 만들지 않는다 | 작성자 | 답변 품질 평가가 이미 운영 저장소가 만든 토큰으로 Control Plane 을 부른다. 서비스 토큰을 새로 두면 비밀값과 필터가 하나 더 는다 |
| DECISION5 | 기능을 도는 방식 | 차례로, 기능마다 10분 | 작성자 | 사용자 실행 한도에 닿지 않고 실패 원인이 서로 섞이지 않는다. 보통 수 분이면 끝난다 |
| DECISION6 | 문항과 판정의 자리 | 실행기 코드의 상수와 순수 판정 함수 | 작성자 | PR1 의 문항은 기능마다 하나라 파일 형식을 만들 까닭이 없다. PR2 의 묶음 파일 형식이 생기면 그때 옮긴다 |
| DECISION8 | 관리자가 평가 사용자의 실행을 여는 길 | `admin.quality` 에 평가 사용자 실행만 여는 트리 조회를 둔다 | 작성자 | 지금 실행 트리 조회는 주인만 연다. 모든 사용자의 실행을 여는 관리자 조회는 범위가 넓어 평가 사용자로 좁힌다 |
| DECISION7 | 재기동 때 도는 확인 | `INTERRUPTED` 로 끝내고 다시 돌리지 않는다 | 작성자 | 배포 자체가 재기동이라 다시 돌리면 같은 배포의 확인이 겹친다. 파이프라인이 실패로 보고 사람이 「다시 확인」 한다 |
| DECISION9 | 평가 실행기의 자리 | 배포 뒤 확인 실행기와 따로 두고 보내기·마감·관찰·대화 지우기만 함께 쓴다 | 작성자 | 확인은 기능이 고정이고 평가는 문항이 파일에서 온다. 한 실행기에 넣으면 두 분기가 섞인다 |
| DECISION10 | 묶음 파일의 자리와 형식 | `backend` 리소스의 묶음마다 JSON 파일 하나. 옛 `questions.json` 의 칸을 이어 쓰고 `messages` 를 `turns` 로 바꾼다 | 작성자 | 실행기가 Control Plane 안에 있어(스펙 DECISION17) 배포에 함께 실린다. 옛 칸을 이어 써 옮길 때 문항 글이 바뀌지 않는다 |
| DECISION11 | 만든 것을 가리는 방법 | 문항의 대화 번호로 찾는다. 예약 작업은 `task.conversation_id`, 기억은 `memory_capture`, 할 일과 승인 줄은 `conversation_id` 다. 위임 자식이 만든 예약 작업만 대화 칸이 비어 문항 시간 범위와 배포 뒤 확인의 고정 지시문으로 가린다. PR1 의 기억 지우기도 대화 방식으로 바꾼다 | 작성자 | 문항마다 대화가 새로 생겨 대화 번호가 문항을 정확히 가린다. 시각 비교는 함께 도는 배포 뒤 확인의 것을 지우고 고친 기억을 놓친다 |
| DECISION12 | 출처 링크를 여는 곳 | Control Plane 이 공개 IP 에 고정한 연결로만 연다. 그림 받기 두 곳의 공개 주소 읽기를 `shared` 로 꺼내 함께 쓴다 | 작성자 | 실행기가 Control Plane 안이라 서버가 열어야 한다. 모델이 쓴 주소를 서버가 열면 내부 주소로 갈 수 있어, 이미 검증한 판정과 IP 고정 연결을 다시 쓴다 |
| DECISION13 | 코디네이터가 평가를 부르는 길 | 관리자 토큰으로 관리자 API 를 부르는 `scripts/dev/run-eval.ts`(`scripts/README.md` 의 폴더 규칙) | 작성자 | 기존 관리자 토큰 경계(DECISION4)를 그대로 쓰고, 기능 완료 증거에 붙일 결과를 한 명령으로 낸다 |
| DECISION14 | 평가 환경 오류를 아는 방법 | Control Plane 이 profile 마다 받은 `/mcp` 요청 시각을 메모리에 두고, 통과하지 못한 기능과 문항의 시작이나 끝에서 10분 안의 요청이 없었으면 환경 오류로 본다. Control Plane 이 뜬 뒤 4분 안이면 끝의 판정은 4분까지 요청을 기다린다 | 작성자 | Hermes 의 MCP 연결 상태를 읽는 공개 API 가 없다. keepalive 와 재연결이 늘 `/mcp` 로 오므로 추가 호출 없이 판단한다. 실행 사건에 Control Plane 도구가 없는 것으로 보면 모델이 도구를 고르지 않은 품질 실패와 구분하지 못한다. 시작 전 점검 문항은 모델 호출을 더 쓴다. 공유 gateway 가 profile 의 MCP 서버에 실행 전부터 연결하므로 문항 시작의 확인도 쓸 수 있다 |
| DECISION15 | 배포 뒤 확인의 모델을 두는 곳 | 설치 전체 설정 한 줄에 범주와 단계만 두고, 확인을 시작할 때 모델로 바꿔 대화마다 고정한다. 고정한 모델과 실제로 돈 모델은 `result_json` 의 기능마다 적는다 | 코디네이터 2026-12-23 | 모델 이름을 코드나 배포 설정에 두면 모델을 올릴 때마다 배포해야 한다. 평가 사용자의 기본 범주를 바꾸는 길은 토큰이 없을 때 공용으로 넘어가고, 묶음 평가의 모델까지 바꾼다 |
| DECISION16 | Claude 로 도는 확인의 그림 문항 | 보내지 않고 건너뜀으로 적는다. 통과로 세지 않는다 | 코디네이터 2026-12-23 | 그림은 늘 ChatGPT 구독의 한도로 만든다. 보내면 아끼려던 한도를 매일 쓰고, 그 한도가 찬 날은 다른 기능이 멀쩡해도 확인이 실패한다 |

## 결정 기록 연결

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| DECISION1 | data-model | 필요 없음. 예외 근거를 `backend/docs/data-schema.md` 의 "품질 확인 표" 절에 적는다 | `backend/docs/data-schema.md` |
| 스펙 DECISION2 | 평가 정책 | PR2 에서 새 ADR 을 만든다(스펙 「결정 기록 연결」) | 스펙 DECISION2 |
| DECISION3, DECISION4 | architecture | 필요 없음. 기존 ADR-018 과 관리자 토큰 경계를 그대로 쓴다 | ADR-018, `ControlPlaneJwtFilter` |

## 로컬 회귀 준비의 정확한 접수 (설계 제안)

**가짜 플러그인의 연결과 에이전트를 지우는 근거는 준비를 시작한 서버의 접수 기록이다.** 이 문서는 설계 제안이며 구현 또는 실제 모델 검증이 끝났다는 뜻이 아니다. [#3869](https://github.com/jon890/fos-assistant/issues/3869)의 연결 시나리오는 아래 경계를 모두 갖출 때까지 시작하지 않는다.

### 왜

로컬 회귀의 `connectors.ts` 는 에이전트 목록을 연결 전후로 비교한다. 같은 평가 사용자의 일반 요청이나 백그라운드 연결이 그 사이 다른 에이전트를 만들 수 있다. 연결 응답은 상태와 까닭만 알려 주고 새 담당을 만들었는지 기존 담당을 다시 붙였는지 구분하지 않는다. 연결 해제에 쓰는 커넥터 이름과 에이전트 삭제에 쓰는 code 는 지금의 자원을 가리킬 뿐, 그 실행이 만든 자원인지 증명하지 않는다. 연결 행이 재사용되면 시각도 소유권을 증명하지 못한다.

[공통 실행 슬롯 ADR](../../../../backend/docs/adr/ADR-20261203-quality-run-slot.md)의 실행 기록은 평가 DB 에 있다. 연결과 에이전트는 비서 DB 에 있다. 기존 배포 뒤 확인은 공통 슬롯에 참여하지 않는다. 이 둘을 한 트랜잭션으로 되돌릴 수 있다고 가정하지 않는다.

### 경계와 계약

- 로컬 전용 profile 조건(`local & !prod`)과 기본값이 꺼진 명시적인 설정이 모두 맞을 때만 새 관리자 경로를 등록한다. 운영에서는 그 빈, 경로, 전용 JDBC 표와 마이그레이션을 쓰지 않는다. 기존 일반 연결 및 에이전트 API 계약은 그대로 둔다.
- 현재 인증된 관리자와 요청의 `expectedAdminId` 가 같아야 한다. 그룹은 인증 결과에서 정하고 그 그룹의 DB 에서 `evaluation=true` 로 표시된 평가 전용 MEMBER 및 기본 비서의 `local-evaluation` profile 을 서버가 찾는다. 관리자 본인, 일반 사용자, 다른 그룹, 운영 profile 은 받지 않는다. 요청에서 사용자나 에이전트 번호를 받아 쓰지 않는다.
- 서버가 허용하는 가짜 플러그인 id 는 `valuation-ontology`, `gasang-securities`, `gasang-ledger`, `gasang-github` 뿐이다. 이름뿐 아니라 로컬 카탈로그에서 기대한 가짜 manifest, 로컬 stdio 전송, 서버가 정한 가상 설정, 외부 계정 및 companion/예약 작업이 없음을 확인한다. 일치하지 않으면 등록하지 않는다. 모델의 작업 순서나 일반 커넥터 사용을 제한하기 위한 허용 목록이 아니다.
- 경로 제안:

| 메서드와 경로 (앞에 `/api/v1/admin/quality/local-regress-preparations` 를 붙인다) | 요청 | 결과 |
| --- | --- | --- |
| POST / | `requestId` UUID, `expectedAdminId`, 순서 있는 `connectors` | 접수 상태와 서버 생성 세대 |
| GET /{requestId} | 없음 | 같은 관리자·그룹의 정확한 접수 상태, 세대, 준비·정리 여부 |
| POST /{requestId}/cleanup | `expectedGeneration` | 정확한 세대의 정리 상태 |

응답에는 연결 비밀값이나 범용 삭제에 쓸 자원 ID 를 노출하지 않는다. 다른 관리자와 그룹 또는 없는 접수는 404, 동일 번호의 다른 요청 인자와 잘못된 세대는 명시적인 충돌로 거절한다. POST 응답이 끊기면 같은 번호의 GET 만 한다. 404 는 POST 가 접수되지 않았다는 증거가 아니다. 로컬 계약 문서와 profile 별 경로 대조 테스트가 필요하며 일반 `ContractPathsTest` 를 느슨하게 하지 않는다.

### 저장, 경합, 복구

비서 DB 의 준비 표에 (그룹, 관리자, 요청 UUID), 인자 지문, 평가 사용자, 서버가 낸 세대, 상태를 보관한다. 평가 사용자 하나에 활성 세대 하나만 허용하는 유일 제약이 있어야 한다. 자식 기록에는 정확한 연결·바인딩·붙은 에이전트 ID 와 실제로 새로 만든 담당 ID (아니면 null), 작업 결과를 쓴다. 기존 연결/바인딩/담당과 새로 만든 것은 서버 저장 경계 안에서 구분한다. 정상 종료한 요청의 기록은 다음 세대에도 남겨 늦은 시작이나 정리가 새 세대를 건드리지 못하게 한다. TTL 만료를 실행 중 자원의 소유권으로 사용하지 않는다.

- 저장은 주 datasource 트랜잭션과 같은 연결에서 한다. 전용 JDBC 표의 DDL 은 로컬 Flyway 위치와 운영 버전 충돌 없는 이력으로 분리한다. 운영 Hibernate 스키마에 로컬 표의 엔티티를 추가하지 않는다. 로컬 migration 준비가 실패하면 경로를 열지 않는다.
- `ConnectorConnectionService.apply` 와 `ConnectorBindingService.bindLocked` 의 주인 행 잠금, `AgentLifecycleService` 의 주인 및 에이전트 저장 경계에서 실제 행의 생성/재사용을 기록한다. 목록 차이, 이름, 응답 시각, PID 로 소유권을 추정하지 않는다. 독립 담당을 만드는 외부 작업의 결과를 알 수 없으면 정리 가능으로 바꾸지 않는다.
- 준비는 요청에 적힌 커넥터에 한정한다. 이미 붙은 자원, 소유를 알 수 없는 연결 행, 다른 세대가 쓰는 자원은 덮어쓰지 않고 중단한다. 이전에 정확히 닫힌 세대의 비어 있는 연결 행만 새 세대로 재사용할 수 있다. 기존 기본 비서는 빌려 쓰되 지우지 않는다. 가짜 manifest 에는 companion/예약이 없으므로 전체 companion 재조정은 하지 않는다.
- 연결/해제/바인딩/해제/담당 생성·삭제/재부착 경로는 외부 호출 전에 주인 단위의 진행 표시를 남기고 기존 쓰기 잠금 아래 다시 활성 세대를 검사한다. 평가 사용자 재준비도 공통 시작 잠금 아래 진행 표시를 먼저 얻는다. 세대 예약도 이 표시를 보아 앞서 시작한 일반 쓰기나 재준비가 외부 응답을 기다리는 동안 시작하지 않는다. 반대로 세대가 먼저 있으면 새 외부 호출을 시작하지 않는다. 일반 요청이 보호 중인 자원을 바꾸면 거절하고, 정확한 세대에 속한 background 적용만 허용한다. 로컬 경계가 꺼졌을 때는 일반 경로가 전처럼 돈다. 조건부 해제는 OAuth 갱신 잠금→주인 잠금, 조건부 삭제는 profile 변경 잠금→주인/에이전트 잠금의 기존 순서를 지킨다. 조건이 달라지면 손대지 않는다.

#### 두 DB 사이의 시작 및 정리 경계

`QualityRunSlot.exclusively` 의 공통 시작 잠금으로 **짧은** DB 작업의 순서를 정한다. 외부 호출, 모델 또는 Hermes 를 기다리는 동안 이 잠금을 쥐지 않는다. 기존 `underLock` 은 평가 DB 의 트랜잭션이므로 그 안에서 비서 DB 에 쓰지 않는다.

1. 준비 시작: 공통 잠금 아래 해당 평가 사용자/그룹에 끝나지 않았거나 비우지 못한 묶음·시나리오·배포 뒤 확인이 없는지 읽고 비서 DB 에 `PREPARING` 세대를 예약한다. 그 뒤 잠금을 놓고 기록하며 준비한다. 전부 읽어 확인한 뒤 `PREPARED` 로 바꾼다. 준비 중 끊기거나 외부 작업 결과를 모르면 `BLOCKED` 로 남긴다.
2. 평가 시작: 로컬 회귀가 저장한 같은 요청 UUID 와 인증 관리자를 쓴다. `EvalRuns.open` 의 공통 잠금 아래 비서 DB 에 먼저 `START_ALLOWED` 를 커밋한 다음 평가 DB 의 기존 시작/접수 트랜잭션을 연다. 같은 그룹의 진행 중인 다른 실행에 별칭 접수하는 기존 일반 경로는 이 준비에는 적용하지 않는다. 정확한 세대를 쓰는 요청 외에 `EvalRuns.openScenario`, `DeployCheckRuns.open`, `EvaluationUserService.prepare` (예약 포함)가 같은 평가 사용자를 바꾸거나 쓰지 못하게 한다. 이미 접수한 같은 UUID 의 재조회는 새 실행을 만들지 않는다.
3. 시작을 허용하고 평가 DB 쓰기 전에 재기동할 수 있다. 이때 404 는 시작하지 않은 증거가 아니므로 보호를 해제하거나 지우지 않는다. 정확한 관리자·그룹·UUID 의 평가 접수 결과에서 해당 평가 공개 ID 가 끝났고 `cleaned=true` 이어야 정리할 수 있다. 격리, 실패 종료 또는 시간 초과만으로는 충분하지 않다.
4. 시작이 한 번도 허용되지 않았고 준비 결과가 모두 확정됐다면 공통 잠금 아래 늦은 동일 UUID 의 시작을 영구 거절할 기록을 먼저 남긴다. 준비 자체가 미확정이면 전용 정리도 금지한다. 이 기록 또는 정확한 평가 정리 완료가 증명된 경우에만 `CLEANING` 으로 바꾸고 잠금을 놓는다.
5. 기록의 세대/주인/연결/바인딩/담당이 현재 자원과 전부 같은 경우만 조건부 정리한다. 실제로 새로 만든 담당 외에는 삭제하지 않고 다른 바인딩이 붙었으면 멈춘다. 외부 처리도 확정된 뒤 연결이 끊겼고 새 담당이 삭제됐음을 읽어서 검증한다. 그 후에만 `CLOSED` 로 적고 활성 보호를 해제한다. 모르면 `BLOCKED` 로 두며 범용 삭제로 대체하지 않는다. 연결 POST 응답 유실 또는 HTTP 500 뒤 접수 세대를 얻지 못한 경우도 준비가 끝났다고 보지 않는다. 이미 붙었거나 읽을 수 없는 처음 상태, 준비·정리 실패와 결과 미확정은 보호를 풀지 않는다. 정확한 읽기 증거로 해소될 때까지 이후 모든 반복/시나리오(커넥터 없는 칸과 야간 예약 포함)를 멈추고, 모델 시작 POST, reset, 정리 쓰기를 다시 보내지 않는다.

### 구현 경계

아직 어떤 경로도 새로 열지 않는다. 접수 표/조건부 자원 작업/모든 실행 시작 경계와 정리 조건이 함께 완성되어야 활성화할 수 있다. 구현은 한 로컬 전용 수직 경계로 검증하고, 그 다음 CLI 가 앞에서 저장한 UUID 로 정확한 준비 조회와 정리만 쓰도록 바꾼다. 정상 완료한 반복 3회는 각각 다른 번호와 세대로 도는 기존 사용법을 유지한다.

일반 연결 경로를 고치는 #3674 와의 충돌, 계약 집계 파일을 고치는 #3699 와의 충돌을 최신 주 브랜치에서 확인한다. 프록시의 요청 막기(`blockRequests`)는 여기서 해결하지 않는다. 기존 PID 표시는 소유 세대를 증명하지 못하므로 자동으로 지우지 않으며, UUID + 조건부 변경 경계가 별도로 생기기 전에는 읽기 전용 복구만 한다.

### 검증 전략

실제 모델, 실제 외부 계정, 운영 환경 없이 로컬 합성 fixture 에서 다음 조건을 먼저 검증한다. 두 DB 를 따로 둔 실제 MySQL 통합 검사와 재기동 검사가 필수다. 단일 H2 트랜잭션으로 두 DB 경합의 성공을 대신 증명하지 않는다.

| 사례 | 기대 |
| --- | --- |
| 운영 profile, 설정 끔, 일반 사용자/MCP 토큰, 다른 관리자·그룹, 일반 평가 profile, 가짜가 아닌 manifest, 같은 이름의 외부 전송 | 경로 없음 또는 권한/조건 거절, 자원과 모델 호출 0 |
| 준비 요청 중복/인자 변경/동일 그룹 다른 관리자 경합 | 같은 접수만 읽거나 명시적 충돌, 세대 하나 |
| 연결·바인딩 저장과 접수 자식 저장이 같은 트랜잭션에서 실패 | 함께 되돌림, 실제 생성 여부를 목록으로 추측하지 않음 |
| 기존 연결/담당, 다른 세대, 재부착 또는 새 바인딩 경쟁 | 덮어쓰기/삭제 0, 현재 보호 거절 |
| 준비 중 서버 재기동, 외부 provision 응답 유실, 연결 HTTP 500 뒤 세대 없음 | 미확정이 남아 모델 시작 POST/reset/자동 정리 0, 커넥터 없는 칸 및 야간 예약을 포함한 후속 반복 0 |
| 준비 전 일반 연결/담당 쓰기 또는 평가 사용자 재준비가 외부 호출 중, 반대 순서의 경합 | 먼저 예약한 작업만 진행, 새 외부 호출 0, 실제 저장 경계에서 재확인 |
| 이미 READY 또는 알 수 없는 처음 상태, 정리 실패 또는 정리 응답 유실 | 정확한 읽기 증거 전까지 보호 및 전체 후속 반복 차단, 모델 시작 POST/reset/정리 재전송 0 |
| 시작 허용 커밋 뒤 평가 DB 실패/재기동 및 정확한 GET 404 | 보호 유지, 새로운 시작/정리 0 |
| 시작 허용 전 정리와 늦은 POST 경쟁 | 먼저 닫힌 접수 영구 거절, 다른 세대는 영향 없음 |
| 배포 뒤 확인/시나리오/일반 평가/평가 사용자 재준비와 회귀 준비 경합 | 같은 평가 사용자에 대한 새 작업 거절, 운영의 기존 독립 실행 정책은 변하지 않음 |
| 끝났지만 `cleaned=false`, 격리, 오래된 세대의 정리 재생 | 변경/삭제 0 |
| 정상 완료·정리·재시작 연속 3회 | 매회 다른 UUID/세대, 정확히 만든 자원만 정리, 기본 및 다른 담당/연결 그대로 |
| 운영/로컬 profile 실제 경로 및 Flyway 스키마 대조 | 운영에는 전용 API/표 없음, 현재 운영 계약/마이그레이션 그대로 |
