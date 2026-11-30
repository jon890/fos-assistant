# 월말 지출 리뷰와 절감 목표 기술 설계

스펙은 [spec.md](spec.md), 지금 동작은 [기능 파일](../spending-review.md)이 갖는다.
플러그인이 선언한 정기 작업과 브리핑의 꼭 넣을 줄이라는 새 경계의 결정과 근거는 [ADR-20261130 / plugin-routines](../../adr/ADR-20261130-plugin-routines.md) 가 갖는다.

## 지금 구조

| 무엇 | 지금 |
| --- | --- |
| 예약 작업 | `task`(`kind = TURN`)의 발화기와 `TaskRunStarter` 가 기본 대화에서 기본 비서의 turn 을 돌린다. 지시가 `/<에이전트 이름> · <스킬>` 로 시작하면 대화 turn 없이 그 에이전트에게 스킬로 맡기고(`SkillDelegations.runScheduled`), 결과는 깨우기가 비서 답으로 전한다. 에이전트는 발화 때 이름으로 찾는다 |
| 작업 수 상한 | `TaskService` 가 사용자의 `TURN` 작업 가운데 `ARCHIVED` 가 아닌 것을 세어 `assistant.task.max-per-user`(10)에 닿으면 `TASK_LIMIT_REACHED` 로 거절한다 |
| 아침 브리핑 | `kind = BRIEFING` 줄의 시작 단계가 `BriefingTargets` 에서 맡길 전문 에이전트를 고르고 `ProactiveCheckService.startBriefing` 을 부른다. 무엇을 넣을지는 모델이 고르고, 답 전체가 `[SILENT]` 면 대화와 푸시를 남기지 않는다([기본 대화 하나 설계](../single-chat-ui/design.md) 의 「아침 브리핑(PR5)」) |
| 플러그인 선언 | 대시보드 plugin 이 `assistant.json`(옛 이름 `connector.json`)을 검사해 카탈로그로 내고, backend 는 `ConnectorCatalogDecoder` 로 `ConnectorManifest` 를 읽는다. 둘 다 서비스 이름을 모른다(rule-65) |
| 실행 밖 도구 호출 | 대시보드의 `POST /api/connectors/<id>/call` 은 확인 도구와 선택지 도구만 보관 파일이나 후보 값으로 한 번 부른다(`connector_manifest.py` 의 `call_tools`) |
| 연결이 처음 준비될 때 | [기본 대화 하나 스펙](../single-chat-ui/spec.md) 의 PR2(#954, 아직 열림)가 값 등록, 「연결 다시 확인」, 단추 연결의 돌아오기 세 길이 커밋한 뒤 `ConnectorAutoSpecialist` 를 부르게 한다 |
| 연결 해제 | `ConnectorConnectionService.disconnect` 가 바인딩을 떼고 연결을 `DISCONNECTED` 로 둔다. 행은 남는다 |
| 층 순서 | `connector` 가 `task` 보다 아래다(`TopLevelPackageOrder`). `connector` 가 `task` 를 부르려면 `connector` 에 port 를 두고 `task` 가 구현한다 |
| 가계부 | fos-accountbook 의 `plugin/connector.json`(schema 2)이 조회와 기록, 예산 요약 도구를 선언한다. 목표 도구는 없다. 스킬은 `accountbook-api` 하나이고 월 리포트 절차와 계산 스크립트가 그 안에 있다 |

## 요구사항 연결

| ID | 해결 방법 |
| --- | --- |
| REQ1 | 가계부 플러그인이 `scheduled_tasks` 에 말일 리뷰(`0 20 L * *`, 스킬 `accountbook-api`)를 선언한다. 연결이 처음 `READY` 가 되면 `task` 의 `ConnectorScheduledTasks` 가 그 사용자의 `TURN` 작업을 만든다. 발화 때 그 연결이 붙은 전문 에이전트를 바인딩으로 찾아 선언한 스킬로 맡기고, 결과가 기본 대화에 비서 답 하나로 남는다. 리뷰의 내용과 숫자, 「마감 전」 표기는 가계부 스킬(AB5)이 갖는다 |
| REQ2 | 목표 제안과 산식(DECISION22)은 가계부 스킬의 계산 스크립트(AB5)가 낸다. Control Plane 은 관여하지 않는다 |
| REQ3 | 목표 저장 도구는 `WRITE`, 승인 `required`, `grant: false` 로 선언한다(AB4). 그래서 어느 turn 에서 불러도 호출마다 승인 카드가 생기고, 예약 turn 과 브리핑 turn 은 사람의 승인 없이 저장하지 못한다. 낡은 카드는 가계부 API 의 버전 확인(AB2)이 거절한다 |
| REQ4 | 목표 대비 진행은 가계부 서버가 계산하고(AB3) 스킬이 리뷰에서 비교한다(AB5) |
| REQ5 | 가계부 플러그인이 `briefing.tool` 로 브리핑 줄 도구를 선언한다(AB7). 브리핑 시작 전에 `BriefingTargets` 가 그 도구를 `call` 로 부르고, 받은 줄을 브리핑 입력의 「꼭 넣을 줄」 로 넘긴다. 답이 그 줄을 빠뜨리면 Control Plane 이 덧붙이고, 답이 `[SILENT]` 면 그 줄을 답으로 쓴다. 푸시는 지금 브리핑의 `MORNING_BRIEFING` 한 건 그대로다 |
| REQ6 | 연결이 만든 작업은 보통 예약 작업이라 작업 화면에서 멈추고 시각을 바꾼다. 연결을 끊으면 `ConnectorScheduledTasks` 가 작업을 멈춘다. 연결이 없으면 작업을 만들지 않는다. 화면은 `M H L * *` 를 「매달 말일」 로 보인다 |

## 책임과 경계

| 모듈 | 맡는 것 |
| --- | --- |
| 대시보드 plugin(`hermes/plugins/dashboard-profile-api`) | `assistant.json` 의 `scheduled_tasks` 와 `briefing` 검사, 카탈로그 노출, `call` 이 `briefing.tool` 을 받게 하기 |
| `hermes`(backend) | `ConnectorCatalogDecoder` 가 두 선언을 `ConnectorManifest` 의 새 칸으로 읽는다 |
| `connector`(backend) | 연결이 처음 `READY` 가 된 때와 해제한 때를 port `ConnectionLifecycleListener` 로 알린다. 연결 응답에 `scheduledTasks` 를 더한다 |
| `task`(backend) | `ConnectorScheduledTasks` 가 port 를 구현해 작업을 만들고 멈추고 다시 켠다. 기동과 매일 한 번 이미 연결한 사용자의 빠진 작업을 만든다. `TaskRunStarter` 가 연결이 만든 작업을 바인딩의 전문 에이전트에게 맡긴다. `BriefingTargets` 가 브리핑 줄 도구를 부른다 |
| `proactive`(backend) | 브리핑 입력의 「꼭 넣을 줄」 구역과 답의 덧붙이기 |
| web | 연결 화면의 상한 한 줄, 작업 시각의 「매달 말일」 |
| fos-accountbook | 목표 데이터와 API, 목표 도구와 브리핑 줄 도구, 스킬의 리뷰 절차, 두 선언(아래 「fos-accountbook 에 보낼 요구」) |

Control Plane 과 대시보드 plugin 은 가계부라는 이름을 갖지 않는다(spec DECISION7). 선언의 칸 이름과 뜻이 일반 플러그인 계약이고, 어느 플러그인이든 같은 칸으로 정기 작업과 브리핑 줄을 선언한다.
새 테이블은 없다. `task` 에 컬럼 셋을 더한다.

## 인터페이스와 데이터

### 정기 작업 선언

`assistant.json` 의 `scheduled_tasks` 배열이다. 대시보드 plugin 의 선언 읽기가 검사하고, 어긋난 항목은 그 항목만 빼고 경고를 남긴다. 사용 사례(`use_cases`)와 같은 방식이다.

| 칸 | 뜻 | 검사 |
| --- | --- | --- |
| `id` | 플러그인 안에서 유일한 영문 소문자와 하이픈 | 필수, 40자까지 |
| `title` | 작업 이름. 「말일 지출 리뷰」 | 필수, 40자까지 |
| `instruction` | 발화마다 맡길 글 | 필수, `Task.INSTRUCTION_MAX` 까지 |
| `cron` | 다섯 칸 cron | 필수. 칸 수만 본다. 뜻은 Control Plane 의 `TaskSchedule` 이 만들 때 검사하고, 어긋나면 만들지 않고 로그를 남긴다 |
| `skill` | 맡을 때 부를 스킬 이름 | 필수. 그 플러그인의 `skills` 에 있어야 한다 |

한 플러그인에 3개까지다. 시간대는 선언하지 않고 `Asia/Seoul` 로 만든다(spec DECISION6).
카탈로그가 칸을 내지 않으면 빈 목록으로 읽는다. 옛 Control Plane 은 모르는 칸을 읽지 않으므로 배포 순서가 자유롭다.

### 브리핑 줄 선언

`assistant.json` 의 `briefing` 객체 `{tool}` 이다. `tool` 은 `tools` 에 `READ`, 승인 `none` 으로 선언한 도구여야 한다. 아니면 선언을 빼고 경고를 남긴다. 사건 감지의 `event_watch.tool` 과 같은 검사다.
`call` 은 지금 확인 도구와 선택지 도구만 받는다. 여기에 `briefing.tool` 을 더한다. 인자는 없다. 도구는 오늘 날짜(Asia/Seoul)를 스스로 정한다.

도구 결과는 `{"lines": ["..."]}` 다. Control Plane 이 다시 검사한다.

| 규칙 | 값 |
| --- | --- |
| 줄 수 | 플러그인 하나에 3줄까지. 넘으면 앞 3줄만 쓴다 |
| 줄 길이 | 앞뒤 공백을 뗀 뒤 1자 이상 200자 이하. 줄바꿈이 든 줄과 넘는 줄은 그 줄만 버린다 |
| 모양이 틀림 | `lines` 가 없거나 배열이 아니면 그 플러그인의 줄은 없는 것으로 보고 로그를 남긴다 |
| 실패와 시간 초과 | `call` 의 지금 시간 제한과 동시 한도를 그대로 쓴다. 실패하면 줄 없이 브리핑을 돌린다 |

### `task` 의 새 컬럼

| 컬럼 | 뜻 |
| --- | --- |
| `connector_id` | 이 작업을 선언한 플러그인 번호. 사람이 만든 작업은 비어 있다 |
| `connector_task_key` | 그 선언의 `id` |
| `connector_paused_at` | 연결 해제가 이 작업을 멈춘 시각(UTC). 다시 연결할 때 다시 켤 작업을 알아본다. 작업 상태를 사람이 바꾸면 비운다 |

`(owner_user_id, connector_id, connector_task_key)` 에 유일 색인을 둔다. 두 칸이 비어 있는 사람의 작업은 걸리지 않는다. 지운 작업(`ARCHIVED`)도 줄이 남으므로 같은 선언으로 다시 만들지 않는다(spec DECISION12).
마이그레이션 버전은 F1a 의 계획이 예약한다. 칸 설명은 [`backend/docs/data-schema.md`](../../../backend/docs/data-schema.md) 의 `task` 절에 그 PR 이 더한다.

### 연결이 만든 작업의 수명

`connector` 의 port `ConnectionLifecycleListener` 는 `ready(user, connectorId)` 와 `disconnected(user, connectorId)` 두 가지다. `task` 의 `ConnectorScheduledTasks` 가 구현한다.

| 때 | 하는 일 |
| --- | --- |
| 연결이 처음 `READY` 가 됐다(세 길이 커밋한 뒤, `ConnectorAutoSpecialist` 다음) | 선언마다 그 사용자의 줄을 찾는다. 없으면 만든다. `connector_paused_at` 이 있는 `PAUSED` 줄이면 다시 켜고 칸을 비운다. 사람이 멈춘 줄과 `ARCHIVED` 줄은 건드리지 않는다 |
| 만들 때의 값 | `kind = TURN`, `state = ACTIVE`, 선언의 `title`, `instruction`, `cron`, `time_zone = Asia/Seoul`, `missed_policy = SKIP`(spec DECISION14), `notify = ALWAYS`(spec DECISION13), `model_tier` 비움, `agent_id` 는 기본 비서. 다음 시각은 `TaskSchedule` 이 계산한다 |
| 작업 수 상한에 닿았다 | 만들지 않는다. 결과를 `LIMIT_REACHED` 로 돌려준다. 이 작업도 상한에 센다(spec DECISION12) |
| 연결을 해제했다(해제가 커밋한 뒤) | 그 플러그인이 만든 `ACTIVE` 줄을 `PAUSED` 로 두고 `connector_paused_at` 을 적는다. 이미 만든 `QUEUED` 발화는 지금 멈추기처럼 `SKIPPED`(`PAUSED`)로 닫힌다 |

만들기와 다시 켜기는 작업 줄 잠금과 유일 색인으로 겹침을 막는다. 같은 연결의 두 길이 함께 불려 진 쪽은 이미 있는 줄로 읽는다.
연결 응답(값 등록, 「연결 다시 확인」)에 `scheduledTasks: [{key, title, outcome}]` 를 더한다. `outcome` 은 `CREATED`, `RESUMED`, `UNCHANGED`, `LIMIT_REACHED` 다. 연결 화면은 `LIMIT_REACHED` 일 때만 「예약 작업이 가득 차 「<title>」 을 켜지 못했어요」 한 줄을 보인다. 단추 연결의 돌아오기는 응답이 화면 이동이라 이 칸이 없고 로그만 남는다.

**이미 연결한 사용자.** 기동 직후 한 번과 매일 한 번(`assistant.task.connector-task-sweep-cron`, 기본 04:00 Asia/Seoul) 같은 만들기를 돈다. 대상은 `READY` 연결을 가진 사용자 가운데 평가 전용 사용자와 허용 목록에서 꺼진 사용자, 기본 비서가 없는 사용자를 뺀 모두다. 줄이 없을 때만 만들고 다시 켜기는 하지 않는다. 상한이면 조용히 건너뛴다.
매일 도는 까닭은 플러그인 선언이 Control Plane 배포 없이 바뀌기 때문이다. fos-accountbook 이 선언을 더한 다음 날에 이미 연결한 사용자의 작업이 생긴다. 상한에 막혔던 사용자도 자리가 나면 다음 날 생긴다.

### 발화

`TaskRunStarter` 는 `connector_id` 가 있는 작업을 아래처럼 시작한다. 나머지 단계(놓친 발화, 잠금, 알림)는 지금 예약 작업 그대로다.

| 단계 | 하는 일 |
| --- | --- |
| 선언 찾기 | 지금 카탈로그에서 그 플러그인의 같은 `id` 선언을 찾는다. 없으면(선언이 빠졌거나 플러그인이 카탈로그에서 빠짐) 보통 작업처럼 기본 비서의 turn 으로 지시를 돌린다 |
| 맡을 에이전트 | 요청자가 주인이고 켜진 전문 에이전트 가운데 그 플러그인의 연결이 `READY` 바인딩으로 붙은 것이다. 지금의 맡기기 대상 목록(`SkillDelegations.delegable`) 안에서 고른다. 여럿이면 번호가 가장 작은 것이다. 없으면 `SKIPPED`(`AGENT_UNAVAILABLE`)와 지금 알림이다 |
| 스킬 | 선언의 `skill` 이 그 에이전트에 켜져 있어야 한다. 아니면 지금 스킬 맡기기처럼 `FAILED` 다 |
| 입력 | 작업의 지시(사람이 고쳤으면 고친 글) 뒤에 「직전 실행 시각: <그 작업의 앞선 `SUCCEEDED` 발화의 예정 시각, 작업 시간대의 ISO 8601>」 또는 「직전 실행 시각: 없음」 한 줄을 붙인다. 가계부 스킬이 이 시각 뒤에 기록된 지난달 지출로 차이 줄을 쓴다(spec DECISION13, AB10). 이 줄은 연결이 만든 작업에만 붙인다 |
| 맡기기 | `SkillDelegations` 에 에이전트를 직접 받는 길(`runScheduledOn`)을 더한다. 이름으로 찾는 지금 길과 질문 저장, 실행, 결과 전달을 같이 쓴다 |

에이전트를 이름으로 지시에 적지 않는다. 사용자가 전문 에이전트 이름을 바꾸거나 다시 만들어도 다음 말일 리뷰가 돌게 하려는 것이다.
작업을 고칠 때의 검사는 지금 그대로다. 지시를 사람이 `/스킬` 로 바꾸면 그 글이 스킬 커맨드로 다시 읽히지 않게, 연결이 만든 작업은 지시를 맡길 글로만 쓴다.

### 브리핑의 꼭 넣을 줄

| 자리 | 하는 일 |
| --- | --- |
| `BriefingTargets` | 맡길 곳을 고른 뒤, 맡길 곳에 붙은 `READY` 연결 가운데 `briefing` 을 선언한 플러그인마다 `call` 로 브리핑 줄 도구를 보관 파일 값으로 부른다. 받은 줄을 플러그인 제목과 함께 `startBriefing` 에 넘긴다. 맡길 곳이 없으면 지금처럼 `NO_CONNECTIONS` 로 끝나고 도구를 부르지 않는다 |
| `ProactiveCheckRun` | 줄이 있으면 브리핑 입력에 「꼭 넣을 줄」 구역을 더한다. 줄은 `<external-data>` 로 감싸고, 지시(`BRIEFING_RULES`)에 「이 구역의 줄은 고치지 말고 그대로 답에 넣는다. 그 줄만 있어도 `[SILENT]` 로 답하지 않는다」 를 더한다. 줄은 실행 객체가 끝까지 쥐고 저장하지 않는다 |
| 답 처리 | 답이 `[SILENT]` 면 꼭 넣을 줄을 줄바꿈으로 이어 답으로 쓴다. 답이 있으면 공백을 맞춘 뒤 답 안에 그대로 없는 줄만 답 끝에 덧붙인다. 그다음은 지금 「결과」 표 그대로라 기본 대화의 답 하나와 `MORNING_BRIEFING` 한 건이다 |

줄은 플러그인이 사용자의 연결 값으로 만든 글이다. 바깥 사람이 쓴 글이 아니지만 카테고리 이름처럼 가족이 입력한 글이 섞이므로 지시가 아니라 자료로 감싼다.
브리핑을 끈 사용자는 브리핑 줄이 `PAUSED` 라 도구를 부르지 않는다. 목표가 없거나 넘은 항목이 없으면 도구가 빈 목록을 돌려주고, 다른 고를 것도 없으면 지금처럼 남기지 않는다(spec REQ5).

### 화면

| 자리 | 바뀌는 것 |
| --- | --- |
| 연결 화면 | 연결 응답의 `scheduledTasks` 에 `LIMIT_REACHED` 가 있으면 한 줄 안내 |
| 작업 시각 | `web/src/lib/task.ts` 가 `M H L * *` 를 `monthly` 의 말일로 읽고, 「매달」 의 날 고르기에 「말일」 을 더한다. 지금은 「직접 입력」 으로 보인다 |

## 실패와 일관성

- **배포 순서.** 대시보드 plugin, Control Plane, fos-accountbook 의 선언은 어느 쪽이 먼저여도 된다. 선언이 없으면 아무 작업도 만들지 않고, 옛 대시보드는 칸을 내지 않으며, 옛 Control Plane 은 칸을 읽지 않는다. 목표 도구(A2)보다 정기 작업 선언이 먼저 가면 첫 리뷰는 지금 월 리포트대로 목표 없이 나간다(spec DECISION23). 선언은 A2 에 두므로 보통은 함께 간다
- **PR2(#954)와의 순서.** 연결이 처음 `READY` 가 되는 세 길의 훅 자리는 #954 가 만든다. F1a 는 #954 가 머지된 뒤 시작한다. 먼저 시작해야 하면 F1a 가 같은 자리에 훅을 두고 #954 가 그 위에 얹는다
- **작업을 만든 뒤 연결이 `PENDING` 이 됐다.** 작업은 그대로 두고 발화 때 맡을 에이전트가 없어 `SKIPPED`(`AGENT_UNAVAILABLE`)와 알림이다. 그 알림이 연결을 다시 확인하게 이끈다
- **사람이 연결이 멈춘 작업을 다시 켰다.** 사람이 상태를 바꾸면 `connector_paused_at` 을 비우므로 그 뒤의 다시 연결은 건드리지 않는다. 연결이 없는 동안 발화하면 위 줄과 같다
- **해제와 발화가 겹친다.** 멈추기는 지금 작업 줄 잠금 순서를 따른다. `RUNNING` 이 먼저면 그 발화는 끝까지 돌고, 맡은 실행의 도구 호출은 바인딩이 떨어져 실패한다
- **만들기가 실패한다.** 연결은 이미 커밋돼 `READY` 그대로다. 로그를 남기고 다음 날의 만들기가 다시 시도한다
- **브리핑 줄 도구가 느리다.** `call` 의 시간 제한까지 브리핑 시작이 늦어진다. 시작 단계는 트랜잭션 밖에서 부르므로 작업 줄 잠금을 쥐지 않는다
- **꼭 넣을 줄의 덧붙이기.** 모델이 줄을 고쳐 쓰면 원래 줄이 끝에 한 번 더 붙는다. 같은 뜻이 두 번 보일 수 있지만 빠지지 않는 쪽을 고른다(spec DECISION21)
- **낡은 목표 카드.** 카드의 인자에 읽은 목표 버전이 있어 가계부 API 가 거절한다(AB2). Control Plane 은 결과를 지금 승인 결과처럼 그 실행에 돌려준다

## 검증 전략

| ID | 경계와 환경 |
| --- | --- |
| REQ1 | 대시보드 plugin 단위 테스트로 `scheduled_tasks` 검사와 카탈로그 노출을 본다. backend 통합 테스트(H2, 가짜 Hermes, 가짜 카탈로그)로 연결이 `READY` 가 된 뒤 작업이 생기고, 말일 20:00 의 발화가 바인딩의 전문 에이전트에게 선언한 스킬로 맡겨져 기본 대화에 답 하나가 남는지 본다. 말일이 아닌 날에는 다음 시각이 말일인지 `TaskSchedule` 단위 테스트로 본다. 리뷰 내용은 fos-accountbook 의 테스트와 배포 뒤 `spending-review` 묶음이 본다 |
| REQ2 | fos-accountbook 의 계산 스크립트 테스트와 배포 뒤 묶음이 본다 |
| REQ3 | fos-accountbook 의 선언 검사(`grant: false`)와 API 테스트. backend 는 `grant: false` 도구가 예약 turn 과 브리핑 turn 에서 승인 카드가 되는 지금 판정 테스트로 충분하다 |
| REQ4 | fos-accountbook 의 테스트와 배포 뒤 묶음이 본다 |
| REQ5 | backend 통합 테스트로 가짜 카탈로그의 `briefing` 선언과 가짜 `call` 결과를 두고, 가짜 Hermes 가 `[SILENT]` 를 답할 때 그 줄이 답이 되고 푸시가 한 건인지, 줄을 빠뜨린 답에 줄이 덧붙는지, 줄이 비면 지금처럼 남기지 않는지 본다. 꼭 넣을 줄의 검사 규칙은 단위 테스트다 |
| REQ6 | backend 통합 테스트로 해제가 작업을 멈추고 다시 연결이 다시 켜는지, 사람이 멈춘 작업과 지운 작업은 그대로인지, 상한이면 `LIMIT_REACHED` 인지 본다. 웹은 `task.ts` 의 말일 읽기 단위 테스트와 연결 화면의 안내 컴포넌트 테스트다 |

배포 뒤에는 `spending-review` 묶음(`backend/src/main/resources/quality/bundles/spending-review.json`)을 평가 전용 사용자로 돌린다. 평가 전용 사용자에게 가계부 연결이 있어야 문항이 돈다. 연결이 없으면 그 문항은 건너뜀이다. 연결을 갖추는 일은 운영 저장소의 확인 항목이다.
말일 발화와 실제 가계부 연결, 브리핑의 꼭 넣을 줄은 묶음 문항이 타지 않는 길이라 배포 뒤 사람 계정으로 한 번씩 왕복시켜 본다(spec 「요구사항과 인수 조건」).

## PR 나눔

spec DECISION23 의 세 PR 이다. F1 은 운영 코드가 PR 하나의 상한을 넘을 것으로 보여 둘로 나눈다. 두 PR 모두 이 설계를 쓴다.

| PR | 저장소 | 담는 것 | 시작 조건 | 요구사항 |
| --- | --- | --- | --- | --- |
| A1 | fos-accountbook | 월 목표 데이터와 API, 목표 대비 진행 계산, 리뷰 뒤 기록 합, 연동 토큰 허용 목록(AB1-AB3, AB10) | 없음 | REQ3, REQ4 |
| A2 | fos-accountbook | 목표 도구와 브리핑 줄 도구, 스킬의 월말 리뷰 절차, 월 리포트 D23·D5 변경, 두 선언, 가족 선택 안내(AB4-AB9) | A1 이 배포됐다 | REQ1-REQ5 의 내용 |
| F1a | fos-assistant | 대시보드의 `scheduled_tasks` 검사와 노출, `task` 컬럼 셋, `ConnectionLifecycleListener` 와 `ConnectorScheduledTasks`, 매일 만들기, 연결이 만든 작업의 발화, 연결 응답의 `scheduledTasks`, 웹의 상한 안내와 「매달 말일」, `spending-review` 묶음 파일 | #954 가 머지됐다 | REQ1 의 발화, REQ6 |
| F1b | fos-assistant | 대시보드의 `briefing` 검사와 `call` 허용, `BriefingTargets` 의 줄 받기, 브리핑의 꼭 넣을 줄 구역과 덧붙이기 | 없음 | REQ5 의 브리핑 쪽 |

F1a 와 F1b 는 서로 기다리지 않는다. 합친 줄 수가 상한 안이면 한 PR 로 올려도 된다.

## fos-accountbook 에 보낼 요구

코디네이터가 fos-accountbook 메인 세션에 요청으로 보낸다. 번호는 spec 의 「fos-accountbook 에 필요한 것」 과 같다. 도구 이름은 제안이고 그 저장소가 정한다. 바꾸면 이 설계의 선언 예만 바꾸면 된다.

| ID | 요구 | fos-assistant 와 맞출 것 |
| --- | --- | --- |
| AB1 | 월 목표 데이터. 가족, 달(`YYYY-MM`), 카테고리마다 목표 금액과 근거 한 줄, 확정한 사람과 시각, 그 달 목표의 버전 | 없음 |
| AB2 | 월 목표 API. 한 달 목표 읽기와 통째 바꾸기. 바꾸기는 읽은 버전을 받아 그 사이 바뀌었으면 선언한 오류 코드로 거절한다. 연동 토큰 허용 목록에 둘 다 연다 | 거절 코드를 `errors` 에 선언한다. fos-assistant 는 그 코드를 지금 어휘로 실행에 전한다(ADR-092) |
| AB3 | 목표 대비 진행. 한 달의 카테고리마다 목표, 쓴 금액(예산 대상 지출만, spec DECISION19), 남은 금액, 비율, 80% 초과와 100% 초과 여부 | 없음 |
| AB4 | 도구 셋. 목표 읽기(`READ`, `none`), 목표 저장(`WRITE`, `required`, `grant: false`), 목표 대비 진행(`READ`, `none`) | `grant: false` 가 상시 허락과 대화 허락을 닫아 호출마다 카드가 된다 |
| AB5 | 스킬의 월말 리뷰 절차. 리뷰할 달(15일 뒤면 그 달, 아니면 지난달), 「마감 전」 표기, 평소 대비와 목표 제안(spec DECISION22)을 계산 스크립트로 내고, 목표가 있는 달은 목표 대비를 비교하고, 지시 끝의 「직전 실행 시각」 으로 차이 줄을 쓰고, 끝에 목표 저장 도구를 불러 카드를 띄운다. 일회성 확인(D18)과 고친 카드, 만료와 낡은 카드 안내(spec DECISION16)를 따른다 | 「직전 실행 시각: <ISO 8601>」 또는 「직전 실행 시각: 없음」 한 줄의 꼴 |
| AB6 | 월 리포트 D23 과 D5 의 변경(spec 「fos-accountbook 결정의 변경」) | 없음 |
| AB7 | 브리핑 줄 도구. 인자 없이 오늘(Asia/Seoul) 이번 달 목표의 80% 를 넘은 항목을 모두 한 줄로 묶어 `{"lines": ["카페 목표의 81%, 1만 9천 원 남음 · 외식 목표의 104%, 8천 원 넘음"]}` 처럼 돌려준다. 넘은 항목이나 목표가 없으면 `{"lines": []}`. `READ`, 승인 `none` | 결과 모양, 플러그인당 3줄과 줄당 200자 |
| AB8 | 두 선언. `scheduled_tasks: [{id: "month-end-review", title: "말일 지출 리뷰", instruction: "<리뷰 지시>", cron: "0 20 L * *", skill: "accountbook-api"}]`, `briefing: {tool: "<AB7 도구>"}` | 칸 이름과 검사(위 「정기 작업 선언」, 「브리핑 줄 선언」) |
| AB9 | 연결의 가족을 고르지 않았고 가족이 여럿이면 리뷰와 브리핑 줄 도구가 멈추지 않고 「연결에서 가족을 골라 주세요」 를 답한다. 브리핑 줄 도구는 그 글을 줄 하나로 돌려준다 | 없음 |
| AB10 | 리뷰 뒤 기록. 한 달의 예산 대상 지출 가운데 주어진 시각 뒤에 기록된 것의 합과 건수 | AB5 의 「직전 실행 시각」 을 그대로 받는다 |

## 결정

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 정기 작업 선언, 바인딩으로 맡기기, 꼭 넣을 줄의 길과 강제(아래 DECISION1, DECISION3, DECISION5, DECISION7) | architecture | [ADR-20261130 / plugin-routines](../../adr/ADR-20261130-plugin-routines.md). 플러그인 선언이 사용자의 예약 작업을 만들고, Control Plane 이 실행 밖에서 플러그인 글을 받아 답에 넣는 새 경계다 | 이 설계의 「인터페이스와 데이터」 |
| 나머지 | 해당 없음 | 기존 관례(사용 사례 선언, 바인딩 port, 지금 예약 작업 규칙)를 따르는 내부 선택이다 | 이 설계 |

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 정기 작업을 선언하는 칸 | `assistant.json` 의 `scheduled_tasks`(`id`, `title`, `instruction`, `cron`, `skill`). 플러그인당 3개, 시간대는 `Asia/Seoul` | 작성자 | spec DECISION11 의 「제목, 지시, cron」 에 맡을 스킬과 다시 찾을 `id` 를 더했다. 검사와 호환은 사용 사례 선언과 같다 |
| DECISION2 | 작업과 선언을 잇는 자리 | `task` 에 `connector_id`, `connector_task_key`, `connector_paused_at` 컬럼과 세 칸 유일 색인 | 작성자 | 작업 하나의 값이라 본체 컬럼이다. 지운 줄이 남아 「지운 작업은 다시 만들지 않는다」 를 색인이 지킨다. 사람이 멈춘 것과 연결이 멈춘 것을 나눠야 다시 연결이 사람의 선택을 되돌리지 않는다 |
| DECISION3 | 발화 때 맡을 곳 | 이름이 아니라 그 플러그인 연결의 `READY` 바인딩으로 전문 에이전트를 찾아 선언한 스킬로 맡긴다 | 작성자 | 이름을 지시에 적으면 전문 에이전트 이름을 바꾸거나 다시 만들 때 리뷰가 실패한다. 기본 비서의 turn 에 맡기면 비서가 맡길지 모델이 정해 리뷰가 빠질 수 있다 |
| DECISION4 | 리뷰 뒤 기록의 기준 시각 | 연결이 만든 작업의 입력 끝에 「직전 실행 시각」 한 줄을 붙이고 가계부가 그 시각 뒤 기록을 센다 | 작성자 | spec DECISION13 의 「리뷰 때와 다르면」 을 리뷰 숫자의 저장 없이 맞춘다. 목표를 확정하지 않은 달에도 된다. Control Plane 은 가계부를 모르고 작업의 앞선 발화만 안다 |
| DECISION5 | 꼭 넣을 줄을 받는 길 | 플러그인이 `briefing.tool` 을 선언하고 Control Plane 이 브리핑 시작 전에 `call` 로 부른다 | 작성자 | spec DECISION21 은 줄이 늘 들어가야 한다. 브리핑의 맡기기는 모델이 고르므로 전문 에이전트가 그날 가계부를 읽는다는 보장이 없다. `call` 은 이미 보관 파일 값으로 도구를 한 번 부르는 길이라 새 경로를 열지 않는다 |
| DECISION6 | 이미 연결한 사용자와 선언 변경 | 기동 직후 한 번과 매일 한 번 빠진 작업만 만든다 | 작성자 | 플러그인 선언은 Control Plane 배포 없이 바뀐다. 줄이 없을 때만 만들고 다시 켜지 않으므로 사람이 멈추거나 지운 작업을 되돌리지 않는다 |
| DECISION7 | 꼭 넣을 줄을 지키는 자리 | 지시로 넣게 하고, 답에 그대로 없는 줄은 Control Plane 이 덧붙이며, `[SILENT]` 면 그 줄을 답으로 쓴다 | 작성자 | 지시만으로는 모델이 빠뜨리거나 `[SILENT]` 로 답할 수 있다. spec DECISION21 의 「그 줄 하나로 브리핑 답과 푸시가 생긴다」 를 코드가 지킨다 |
| DECISION8 | 연결 수명의 의존 방향 | `connector` 의 port `ConnectionLifecycleListener` 를 `task` 가 구현한다 | 작성자 | `connector` 가 `task` 보다 아래층이다. `user` 의 `FirstSignInListener` 를 `task` 가 구현한 것과 같다 |
| DECISION9 | 목표 저장의 승인 | 저장 도구를 `required` 와 `grant: false` 로 선언하게 요구한다 | 작성자 | 상시 허락이 열리면 그 뒤 예약 turn 이 사람 확인 없이 저장한다. spec DECISION9, DECISION15 를 선언 하나로 지킨다 |
| DECISION10 | F1 나눔 | F1a(정기 작업)와 F1b(브리핑 줄)로 나눈다 | 작성자 | 둘은 서로 기다리지 않고, 합치면 운영 코드가 PR 하나의 상한을 넘을 것으로 보인다 |
