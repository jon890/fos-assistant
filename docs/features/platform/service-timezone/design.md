# 서비스 시간대 기술 설계

스펙은 [`spec.md`](spec.md) 다. 근거와 기각한 대안은 [ADR-20261201 / service-timezone](../../../adr/ADR-20261201-service-timezone.md) 가 갖는다.
지금 시각을 해석하는 곳은 둘로 나뉜다. 예약 작업, 매일 깨우기, 새 항목 살펴보기는 작업이나 상태에 저장한 시간대를 읽고, 나머지(아침 브리핑, 할 일 기한, 「오늘만 허락」, 사용량, 관리 화면)는 클래스마다 `Asia/Seoul` 상수를 따로 갖는다.
이 설계는 앞쪽을 서비스 시간대 하나로 바꾸고(PR1), 저장 자리를 지우고(PR2), 뒤쪽의 상수를 한 곳으로 모은다(PR3).

## 요구사항 연결

| ID | PR | 해결 방법 |
| --- | --- | --- |
| REQ1 | PR1 | 작업 폼, 매일 깨우기 소절, 새 항목 살펴보기 소절에서 시간대 입력과 상태를 지운다. 작업 폼의 시각 칸과 cron 칸, 매일 깨우기의 시각 칸 아래에 `SERVICE_TIME_ZONE_LABEL`(「한국 시간」) 안내를 둔다. 새 항목 살펴보기는 시각 칸이 없어 안내를 두지 않는다. 세 화면의 「다음 실행」, 「다음 브리핑」, 「마지막 확인」 을 그리는 `task-list.tsx` 의 `formatDateTime` 과 `format.ts` 의 `formatWhen` 이 브라우저 시간대 대신 서비스 시간대로 그린다 |
| REQ2 | PR1 | `TaskService`, `ProactiveScheduleService`, `BriefingSchedules`, `TaskFiring`, `TaskAgentRequests`, `TaskAgentLookup`, `EventWatchService`, `EventWatchPoller`, `DeployCheckRunner` 가 `ServiceTimeProperties.zone()` 으로 다음 실행과 하루를 계산한다. 발화기는 PR1 에서 옛 반복 일정을 거르는 데에도 저장된 시간대를 확인한다 |
| REQ3 | PR1 | 기동 정리(`TaskRunRecovery`)가 발화기를 열기 전에 시간대가 서비스 시간대와 다른 작업을 서울 기준으로 맞춘다(「옛 작업 정리」). 한 번 실행 작업은 순간(`fire_at`)을 바꾸지 않고, 응답의 `fireAt` 을 서비스 시간대로 바꿔 보여 준다. 고치기의 같은 시각 비교(`TaskService.sameSchedule`)에서 시간대를 뺀다. 새 항목 살펴보기는 상태의 시간대를 읽지 않아 다음 확인부터 서울 날짜로 센다 |
| REQ4 | PR1 | `ProactiveQuietHours` 가 시간대를 인자로 받지 않고 서비스 시간대로만 판정한다. 매일 깨우기(작업의 시간대), 새 항목 살펴보기(상태의 시간대), 아침 브리핑(`BriefingSchedules.ZONE`)이 같은 판정을 쓴다. 푸시 기기의 `timeZone` 은 판정에 쓰지 않는다. 2026-12-23 부터 판정은 `QuietHoursService` 가 사용자 설정으로 한다([알림 설계](../../proactive/attention/design.md) 의 "조용한 시간") |
| REQ5 | PR3 | 서버는 `assistant.service-time.zone` 하나, 화면은 `web/packages/shared/src/lib/service-time.ts` 하나만 값을 적는다. 남은 상수와 고정 9시간 차이를 그 둘을 읽게 바꾸고, 저장소 테스트가 다른 자리에 값이 다시 생기지 않게 막는다 |
| REQ6 | PR3 | 상수를 바꾸는 자리마다 결과가 같다. 사용량 날짜별 합계는 질의의 고정 9시간 대신 서버가 서비스 시간대로 날짜를 묶는다. 기존 테스트가 기대값을 고치지 않고 통과하는 것으로 확인한다 |
| REQ7 | PR1, PR3 | PR1 은 에이전트 작업 도구(`TaskAgentRequests`)와 조회 글(`TaskAgentLookup` 의 「(Asia/Seoul)」)이 작업의 시간대 대신 서비스 시간대를 쓰게 한다. PR3 은 `McpTaskTools` 의 도구 안내 글, `McpFollowUpTools` 의 기한 글, `ProactiveCheckRun` 의 브리핑 지시 「지금 시각 … (Asia/Seoul)」 을 설정 값으로 만든다. 값이 `Asia/Seoul` 이면 글자 하나 다르지 않다 |
| REQ8 | PR1, PR2 | 스펙 DECISION9 는 REQ8 을 PR2 에 뒀지만, 상태 JSON 칸은 PR1 이 읽기를 멈추는 것과 같은 변경이라 PR1 에 넣는다. PR1 이 `EventWatchState` 의 `timeZone` 칸을 지운다(옛 JSON 의 칸은 읽을 때 버리고 다음 저장 때 빠진다). PR2 가 새 마이그레이션으로 `task.time_zone` 을 지우고 엔티티 필드와 정리기를 지운다 |

## 책임과 경계

| 모듈 | 맡는 것 |
| --- | --- |
| `shared.config` | `ServiceTimeProperties`(`assistant.service-time`)가 서비스 시간대를 갖고 기동 때 검사한다. 다른 모듈은 이 record 를 주입받아 `zone()` 을 읽는다 |
| `task` | 예약 작업, 매일 깨우기, 아침 브리핑의 다음 실행과 조용한 시간, 새 항목 살펴보기의 하루와 미룬 알림을 서비스 시간대로 계산한다. PR1 의 옛 작업 정리도 맡는다 |
| `connector.connection` | `EventWatchState` 에서 시간대를 지운다. 상태를 켜고 덮어쓰는 일은 그대로 `ConnectorEventWatches` 가 한다 |
| `usage`, `admin.usage`, `context`, `chat`, `followup`, `quality`, `mcp`, `proactive.check`, `connector.approval`, `connector.financial`, `connector.action` | (PR3) 클래스마다 둔 `Asia/Seoul` 상수와 고정 9시간을 지우고 주입받은 값을 쓴다. 「오늘만 허락」(`ConnectorActionApproval`), 하루 구매 상한의 날짜(`FinancialOrderLimits`), 브리핑 지시의 지금 시각(`ProactiveCheckRun`), 대화 연결 동작 정리의 날짜(`ConnectorConversationActionPurge`)가 여기 든다. 도메인 객체와 정적 도우미(`GrantPeriod`, `GeneratedImageTitle`, `ResultHeader`, `TaskDtos.ScheduleView.from`)는 `ZoneId` 인자로 받는다. 주석의 `Asia/Seoul` 과 `KST` 는 「서비스 시간대」 로 고친다 |
| `web/packages/shared/src/lib/service-time.ts` | 화면의 서비스 시간대 이름과 안내 문구, 서울 벽시계와 순간을 바꾸는 도우미를 갖는다 |

새 모듈이나 새 테이블은 만들지 않는다. 시간대는 업무 기능이 아니라 모든 기능이 함께 읽는 운영 설정이라 `Clock` 과 같은 `shared.config` 에 둔다.

## 인터페이스와 데이터

### 서버 설정

| 키 | 값 | 바뀌는 것 |
| --- | --- | --- |
| `assistant.service-time.zone` | `Asia/Seoul`. `application.yml` 에만 적고 record 에는 기본값을 두지 않는다 | 비었거나 IANA 이름이 아니면 기동을 멈춘다(rule-24) |
| `assistant.task.default-time-zone` | PR1 에서 지운다 | `TaskProperties.defaultTimeZone` 과 `defaultZone()` 도 지운다 |

운영 설정이 옛 키를 덮어쓰고 있었다면 PR1 배포 뒤에는 읽지 않는다. 옛 값을 새 키로 그대로 옮기지 않는다. 화면 상수가 `Asia/Seoul` 이라 서버만 다른 값이면 화면 안내와 서버 해석이 갈라지기 때문이다.

**배포 조건.** PR1 배포 전에 코디네이터가 운영의 유효 설정(새 키와 옛 키 모두)을 운영 저장소에서 확인한다. 새 키를 두지 않았거나 `Asia/Seoul` 이어야 배포한다. 뒤에 값을 바꿀 때는 서버 설정과 화면 상수를 같은 배포에 바꾸고, 운영 설정이 화면 상수와 같은지 다시 확인한다. 저장소 테스트는 저장소 안의 두 값만 비교하므로 이 확인을 대신하지 못한다.

### API

예약 작업 계약은 [`schedule.md`](../../proactive/schedule/flow.md) 의 "API(예약 작업)", 매일 깨우기와 사건 감지 계약은 [`proactive/design.md`](../../proactive/proactive/design.md) 의 "Control Plane API(PR2)" 와 매일 깨우기 절이 갖는다. PR1 이 두 문서를 같이 고친다.

| 경로 | 요청 | 응답 |
| --- | --- | --- |
| 예약 작업 만들기와 고치기(`schedule`) | `timeZone` 은 옛 요청과의 호환에만 쓴다(「옛 화면의 요청」) | `schedule.timeZone` 을 지운다. `schedule.fireAt` 은 저장한 순간을 서비스 시간대의 벽시계로 바꾼 값이다 |
| `PUT /api/v1/agents/{code}/proactive-check/schedule` | `timezone` 을 필수에서 선택 칸으로 바꾸고 예약 작업과 같은 규칙으로 받는다 | PR1 은 `timezone` 을 서비스 시간대 이름으로 남기고 PR3 에서 지운다 |
| `PUT /api/v1/agents/{code}/event-watches/{connectorId}` | `timezone` 을 예약 작업과 같은 규칙으로 받는다 | PR1 은 `timezone` 을 서비스 시간대 이름으로 남기고 PR3 에서 지운다 |
| 아침 브리핑 설정 | 바뀌지 않는다 | PR1 은 `timezone` 을 작업 대신 설정 값에서 읽는다. PR3 에서 지운다 |

**옛 화면의 요청.** 배포 전에 열어 둔 예약 작업 고치기 화면은 런던 작업의 「12월 5일 07:00」 과 `Europe/London` 을 함께 보낸다. 시간대를 버리고 받으면 07:00 을 서울로 읽어 서울 16:00 이던 순간이 서울 07:00 으로 바뀐다. 세 API 모두 시간대 칸이 비었거나 서비스 시간대 이름이면 받고, 다른 값이면 저장 전에 `TASK_SCHEDULE_INVALID`(400)로 거절한다. 거절 메시지는 「화면을 새로 고친 뒤 다시 저장해 주세요」 이고, 옛 화면은 저장 실패 안내를 보인다.

PR3 에서 응답의 호환용 칸을 지운 뒤에도 서버는 요청 본문의 옛 시간대 값을 같은 규칙으로 검사한다. 요청 모델에서 칸을 지우려면 본문을 모델로 바꾸는 경계에서 같은 검사를 먼저 해야 한다. 이 검사는 옛 화면의 요청을 저장 전에 막는 장치가 생겨 세 API 모두에서 거절을 확인한 뒤에만 지울 수 있다. 배포 뒤 지난 시간만으로는 열린 탭이 사라졌다고 볼 수 없다.
매일 깨우기와 새 항목 살펴보기 응답의 `timezone` 을 한 배포 동안 남기는 까닭도 배포 전에 열어 둔 화면이다. 그 화면은 응답의 `timezone` 을 상태에 넣고 저장할 때 `trim()` 을 불러, 칸이 없으면 저장이 실패한다. 예약 작업 화면은 응답의 시간대가 없어도 기본값으로 채워 PR1 에서 지운다.
에이전트의 작업 도구(`McpTaskTools`)는 이미 시간대를 받지 않는다. 조회 결과에 붙이는 「(Asia/Seoul)」 글(`TaskAgentLookup`)은 서비스 시간대 이름으로 만들어 같은 글을 유지한다.

### 저장

| 자리 | PR1 | PR2 |
| --- | --- | --- |
| `task.time_zone` | 옛 일정의 정리 여부를 판정할 때 쓴다. 새 줄에는 서비스 시간대 이름을 쓴다. 기존 반복 작업의 시간대는 예정 시각을 서비스 시간대 기준으로 계산해 저장하는 쓰기에서만 바꾼다. 정리기가 멈추거나 보관한 작업을 처리할 때는 아래 표를 따른다 | 새 마이그레이션(`ALTER TABLE task DROP COLUMN time_zone`)으로 지우고 엔티티 필드, `Task.timeZone()`, 발화기의 옛 일정 검사도 지운다. 버전은 구현 worker 가 예약한다 |
| `agent_connector_binding.event_watch_state` 의 `timeZone` | record 칸과 `inZone()` 을 지운다. 다시 켜기는 상태를 그대로 둔다 | 할 일 없다(스펙 DECISION12) |
| `push_devices` 의 기기 `timeZone` | 바뀌지 않는다. 표시용이다(스펙 DECISION3) | |

### 옛 작업 정리(PR1)

`TaskRunRecovery.onReady` 는 끊긴 발화를 닫은 뒤, 발화기를 열기 전에 옛 일정을 맞춘다. `time_zone` 이 서비스 시간대와 다른 작업의 id 를 읽고, 작업마다 새 트랜잭션에서 줄을 잠근 뒤 아래를 한다.

| 작업 | 하는 일 |
| --- | --- |
| `CRON`, `ACTIVE` | `next_fire_at` 을 서비스 시간대로 지금 뒤 첫 시각으로 바꾼다. 배포 중에 옛 시간대의 시각이 지나 발화를 기다리던 작업도 같다. 옛 일정의 발화는 남기지 않는다(스펙 DECISION10) |
| `ONCE` | `fire_at` 과 `next_fire_at` 을 그대로 둔다 |
| 멈춘 작업과 보관한 작업 | 시각을 그대로 둔다. 다시 켤 때 서비스 시간대로 계산한다 |

정리기는 같은 트랜잭션에서 `time_zone` 을 서비스 시간대 이름으로 바꾼다. 정리한 작업은 다음 기동에서 대상에서 빠진다. 정리기는 PR2 에서 컬럼과 함께 지운다.

### 화면

`web/packages/shared/src/lib/service-time.ts` 가 `SERVICE_TIME_ZONE`(`"Asia/Seoul"`), `SERVICE_TIME_ZONE_LABEL`(`"한국 시간"`), 서비스 시간대의 벽시계와 순간을 바꾸는 도우미를 갖는다.
PR1 은 `formatWhen` 과 작업 목록의 `formatDateTime` 에 서비스 시간대를 주고, 세 화면의 시간대 상태와 `ScheduleRequest.timeZone`, `ScheduleView.timeZone`, `ProactiveCheckSchedule.timezone`, `EventWatch.timezone` 을 지우고 안내를 붙인다. 안내 글은 「한국 시간 기준」 처럼 칸 아래 보조 글로 둔다.
PR3 은 `format.ts`, `attention.ts`, 기한과 허락 목록의 `timeZone: "Asia/Seoul"` 을 이 모듈로 바꾼다. `attention.ts` 의 고정 9시간 차이는 `Intl.DateTimeFormat` 으로 서비스 시간대의 차이를 구하는 도우미로 바꾼다. `agent-memory-section.tsx`, `connection-load.ts`, `person-activity.tsx` 의 상수와 `briefing.ts` 의 `timezone` 칸도 고친다. 브라우저 시간대로 날짜를 그리는 사용량 화면의 포매터(`latency-section.tsx`, `breakdown-table.tsx`, `fingerprint-section.tsx`)에도 서비스 시간대를 준다. 서울 브라우저에서는 결과가 같다.

## 실패와 일관성

- **배포 순서.** PR1 은 화면과 서버를 함께 배포한다(스펙 DECISION7). 배포 전에 열어 둔 옛 화면이 서울이 아닌 시간대를 보내면 서버가 거절해 잘못된 순간이 저장되지 않는다(「옛 화면의 요청」). 옛 화면이 응답의 `timezone` 을 읽는 두 화면은 PR1 이 그 칸을 남겨 저장이 실패하지 않는다(「API」).
- **컬럼 삭제.** PR2 는 PR1 이 운영에 배포되고 정리 결과를 확인한 뒤 머지한다. PR2 의 마이그레이션이 돈 뒤 옛 PR1 프로세스가 남아 있으면 작업 조회·저장과 발화가 컬럼을 찾아 실패한다. 운영은 컨테이너 하나를 바꿔 띄우는 것으로 본다. 코디네이터가 PR2 배포 전에 운영 저장소의 배포 방식으로 확인한다.
- **되돌리기.** 엔티티 검증(`ddl-auto: validate`) 때문에 PR2 배포 뒤 PR1 이미지로 되돌리면 기동이 실패한다. 되돌릴 때는 컬럼을 다시 더하는 마이그레이션을 새로 만든다. 받아들인다.
- **PR2 전 확인.** PR2 머지 전에 코디네이터가 운영에서 `time_zone` 이 서비스 시간대와 다른 작업이 0 건인지 확인한다(스펙 DECISION10 의 「PR2 보다 먼저 끝난다」). 남았으면 PR1 정리기의 로그를 보고 원인을 고친 뒤 머지한다.
- **정리와 고치기의 경합.** 정리기와 작업을 고치는 요청은 같은 줄 잠금(`findByIdForUpdate`)으로 차례를 정한다. 같은 cron 을 보내며 제목만 고치는 요청이 먼저 잠그면 `next_fire_at` 과 `time_zone` 을 그대로 둔다. 정리기는 잠근 뒤 다시 읽어서 그 작업의 옛 일정을 서울 기준으로 맞춘다. 일정 변경이나 다시 켜기가 먼저 잠그면 서비스 시간대로 계산한 예정 시각과 시간대를 함께 저장한다. 정리기는 새 시간대를 확인하고 해당 작업을 건너뛴다. 정리기가 먼저 잠그면 제목을 고치는 요청은 정리된 두 값을 유지한다(rule-68).
- **정리 실패.** 한 작업에서 실패하면 예정 시각과 시간대가 함께 롤백된다. 실패한 작업을 로그에 남기고 다음 작업의 정리를 계속한다. 대상 조회부터 실패했으면 그 오류를 남긴다. 정리 시도를 마치면 발화기를 열되, `TaskFiring` 은 발화 후보를 조회할 때 `time_zone` 이 서비스 시간대와 다른 `CRON` 을 발화 후보에서 뺀다. 작업을 잠근 뒤에도 같은 조건을 확인해 옛 예정 시각을 앞당기거나 발화 기록을 만들지 않는다. 정리되지 않은 작업은 다음 기동에서 다시 시도한다. 이미 정리된 반복 작업과 한 번 실행 작업은 발화할 수 있다.
- **놓친 발화 규칙.** 옛 일정의 지난 시각은 서비스 시간대 일정의 놓친 발화가 아니다. 정리기가 서비스 시간대로 다시 계산하므로 놓친 발화 규칙은 그 뒤의 서비스 시간대 일정에만 걸린다.
- **새 항목 살펴보기의 하루.** 상태의 `day` 는 옛 시간대의 날짜일 수 있다. 서울 날짜와 다르면 `runsOn` 이 0 을 돌려 그날의 실행 수를 새로 센다. 배포한 날 하루 상한이 한 번 넉넉해질 수 있고, 받아들인다.
- **사용량 날짜 합계(PR3).** 질의는 실행 줄의 시작 시각과 합할 값을 돌려주고 서버가 서비스 시간대의 날짜로 묶는다. 질의에 시간대 차이를 인자로 넘기면 H2 가 `group by` 식을 `select` 식과 같다고 보지 않아 거절하기 때문이다. 한 사용자의 한 달 실행 줄을 읽는 양이다.

## 검증 전략

| ID | 경계 | 확인 |
| --- | --- | --- |
| REQ1 | 화면 단위 테스트와 브라우저 테스트 | 세 화면에 시간대 입력이 없고, 작업 폼의 시각과 cron 칸, 매일 깨우기 시각 칸에 「한국 시간」 안내가 보인다. 보내는 본문에 시간대 칸이 없다. 테스트의 시간대를 `Europe/London` 으로 두어도 `formatWhen` 과 `formatDateTime` 이 서울 07:00 을 07:00 으로 그린다 |
| REQ2 | backend 통합(고정 시계) | 예약 작업 만들기·고치기, 매일 깨우기, 새 항목 살펴보기에서 시간대 칸을 빼거나 `Asia/Seoul` 을 보내면 성공한다. 「매일 07:00」 예약 작업과 매일 깨우기의 `nextFireAt` 은 서울 07:00 이고 새 항목 살펴보기는 서울 날짜로 실행 수를 센다. 예약 작업의 `timeZone` 과 나머지 두 API 의 `timezone` 에 각각 `Europe/London` 을 보내면 400 이고 데이터는 바뀌지 않는다. PR3 뒤에도 옛 요청 본문으로 같은 결과를 확인한다 |
| REQ3 | backend 통합(고정 시계) | `Europe/London` 으로 넣은 CRON 작업은 정리 뒤 `next_fire_at` 이 서울 07:00 이고 `time_zone` 이 서비스 시간대다. 배포 중 옛 시각이 지난 발화 대기 작업도 정리 뒤 서울 07:00 이고 옛 일정으로 발화하지 않는다. 정리 시도가 끝나기 전에는 발화기가 돌지 않는다. 런던 ONCE 작업을 옛 화면처럼 `Europe/London` 과 함께 고치면 거절되고 `fire_at` 이 그대로다. 런던의 「12월 5일 07:00」 ONCE 작업은 `fire_at` 이 그대로고 응답 `fireAt` 이 `16:00` 이다. 그 값을 그대로 다시 저장해도 `fire_at` 이 같다. 정리를 두 번 돌려도 결과가 같다. 정리하지 못한 런던 ONCE 작업도 제목만 고치면 시각 검사를 다시 타지 않는다 |
| REQ3 | backend 통합(정리 실패 주입) | 대상 조회에 실패한 경우와 한 런던 CRON 작업의 정리 트랜잭션이 실패한 경우를 각각 만든다. 발화기가 열린 뒤 옛 예정 시각을 지나도 해당 작업의 발화 기록이 생기거나 예정 시각이 바뀌지 않는다. 서울 CRON 과 정리에 실패한 런던 ONCE 는 예정대로 발화한다. 다음 기동의 정리가 성공하면 해당 CRON 은 다시 계산한 서울 일정부터 발화한다 |
| REQ3 | backend 통합(줄 잠금 경합) | 런던의 매일 07:00 CRON 작업에서 제목을 고치는 요청이 줄 잠금을 먼저 얻는다. 제목을 저장한 직후에는 옛 시간대와 예정 시각이 함께 남는다. 뒤이어 정리하면 제목이 유지되고 시간대와 예정 시각이 함께 서울 기준으로 바뀐다. 정리기가 잠금을 먼저 얻는 순서에서도 제목과 서울 일정이 모두 남는다 |
| REQ4 | backend 단위와 통합(고정 시계) | 런던 시간대로 저장된 매일 깨우기가 서울 23시에 끝나면 푸시가 없고 14시면 있다. 옛 JSON(`timeZone: "Europe/London"`) 상태의 사건 감지가 서울 23시에 끝나면 미루고 07시 뒤 첫 확인에서 한 건을 낸다 |
| REQ5 | 저장소 테스트(`test/repo/`) | `backend/src/main/java`, `backend/src/main/resources` 와 `web/src` 의 테스트 밖 파일에서 `Asia/Seoul` 이 `application.yml` 과 `service-time.ts` 에만 있고, 두 값이 같다. 주석도 센다. 고정 차이(`9 hour`, `9 * 60`, `+09:00`)와 `KST` 도 같은 파일들에서 막는다. 이미 적용된 마이그레이션과 `db/comments` 는 고칠 수 없어 뺀다. 운영 설정이 값을 덮어쓴 경우는 이 테스트가 보지 못한다 |
| REQ6 | 기존 테스트 | 아침 브리핑, 할 일 기한, 「오늘만 허락」, 하루 구매 상한, 사용량, 관리 화면의 기존 테스트가 기대값을 고치지 않고 통과한다. 생성자나 인자가 바뀐 테스트는 준비 코드만 고친다. 사용량 날짜별 합계는 서울 자정 앞뒤 실행을 다른 날로 묶는 테스트를 더한다 |
| REQ7 | backend 단위 | 설정 값이 `Asia/Seoul` 일 때 작업 도구의 안내 글, 조회 글, 할 일 기한 글, 브리핑 지시의 지금 시각 글이 지금 글과 같다. 대화로 만든 「내일 9시」 작업의 `fire_at` 이 서울 9시다 |
| REQ8 | MySQL 마이그레이션 검사와 단위 테스트 | PR2 뒤 `task` 에 `time_zone` 이 없다(`MysqlMigrationTest` 스키마 대조). 상태 JSON 을 한 번 덮어쓰면 `timeZone` 키가 없다. 이미 적용된 마이그레이션 파일의 체크섬이 같다(`test/repo/migration-checksums.json`) |

배포 뒤 확인은 [먼저 살펴보기](../../proactive/proactive/README.md) 와 [예약 작업](../../proactive/schedule/README.md) 의 기능 묶음에 시간대를 고르지 않고 「매일 07:00」 을 만드는 문항이 있으면 그것으로 하고, 없으면 PR1 이 문항을 더한다. 조용한 시간의 푸시는 실제 기기에서만 보이므로 코디네이터가 한 번 확인한다.

## 다른 기능 문서

스펙 「범위」 가 넘긴 다른 기능의 규칙 변경과 고칠 파일이다. 결정 기록은 이 설계 PR 이, 지금 동작을 적는 문서는 그 동작을 바꾸는 구현 PR 이 고친다.

| 파일 | 고칠 것 | PR |
| --- | --- | --- |
| [ADR-20261201 / service-timezone](../../../adr/ADR-20261201-service-timezone.md) | 새로 만든다 | 설계 |
| [ADR-085](../../../adr/ADR-085-매일-깨우기는-기존-예약-작업-기능을-다시-쓰고-다섯-항목으로-된-보고를-지금-화면에-보인다.md) | "시각과 IANA 시간대를 고른다" 와 "사용자가 고른 시간대의 22시" 를 대체했다는 개정 줄 | 설계 |
| [ADR-20261105 / event-watch](../../../adr/ADR-20261105-event-watch.md) | 켤 때 시간대를 받지 않는다는 개정 줄 | 설계 |
| [ADR-20261016 / task-schedule-columns](../../../../backend/docs/adr/ADR-20261016-task-schedule-columns.md) | 시간대는 작업이 갖지 않는다는 개정 줄 | 설계 |
| [ADR-079](../../../../backend/docs/adr/ADR-079-예약-작업은-사용자당-10개-최소-간격-15분-하루-48번으로-제한한다.md) | 달력 하루를 기각한 까닭 가운데 「작업마다 시간대가 달라」 는 더는 맞지 않고, 24시간 창은 그대로라는 개정 줄 | 설계 |
| [먼저 살펴보기 스펙](../../proactive/proactive/spec.md) | REQ6 과 DECISION7 의 시간대가 서비스 시간대로 바뀌었다는 줄 | 설계 |
| [지금 화면의 판정 스펙](../../proactive/attention/spec.md) | REQ12 와 DECISION15 가 서비스 시간대로 바뀌었다는 줄 | 설계 |
| [`attention/design.md`](../../proactive/attention/design.md) | REQ12 행과 `push_settings` 의 `quiet.timeZone` 을 지운다. 알림 조용한 시간은 아직 만들지 않았다 | 설계 |
| [`proactive/design.md`](../../proactive/proactive/design.md) | REQ6, REQ7, 상태 칸, API 의 `timezone`, DECISION12 | PR1 |
| [`proactive.md`](../../proactive/proactive/README.md), [`schedule.md`](../../proactive/schedule/README.md) | 시간대 칸, 「그 작업의 시간대」, API 의 `timeZone` | PR1 |
| [`backend/docs/code-architecture.md`](../../../../backend/docs/code-architecture.md) | `shared/config` 에 서비스 시간대 설정을 더한다 | PR1 |
| [`backend/docs/data-schema.md`](../../../../backend/docs/data-schema.md) | `event_watch_state` 의 칸, BRIEFING 줄의 `time_zone`, `task.time_zone` 설명 | PR1(상태), PR2(컬럼) |
| [`service-timezone.md`](README.md) | 「요구」 를 지금 동작으로 바꾼다 | PR1, PR2, PR3 |

## 결정

| 결정 | 종류 | ADR 또는 필요 없음의 이유 | 현재 규칙의 원본 |
| --- | --- | --- | --- |
| 서비스 전체 시각을 설정 값 하나로 해석하고 작업별 시간대를 없앤다 | architecture | [ADR-20261201 / service-timezone](../../../adr/ADR-20261201-service-timezone.md). 컬럼을 지워 되돌리려면 스키마와 화면, API 를 함께 바꿔야 한다 | `ServiceTimeProperties`, `web/packages/shared/src/lib/service-time.ts` |
| 옛 작업을 기동 정리기로 맞춘다 | 필요 없음 | PR2 에서 지우는 한 번짜리 이행이다. 근거는 이 설계의 DECISION4 에 둔다 | 이 설계 |

| ID | 결정 | 답 | 누가 | 근거 |
| --- | --- | --- | --- | --- |
| DECISION1 | 서버 값의 자리 | `shared.config.ServiceTimeProperties`, 키 `assistant.service-time.zone`. 값은 `application.yml` 에만 두고 record 기본값을 두지 않는다. `assistant.task.default-time-zone` 은 PR1 에서 지운다 | 작성자 | 예약 작업만의 설정이 아니라 모든 기능이 읽는다. record 기본값을 두면 값이 두 곳이 된다(스펙 REQ5) |
| DECISION2 | 화면 값의 자리와 서버 값과의 일치 | `web/packages/shared/src/lib/service-time.ts` 상수. 화면이 서버에 묻지 않는다. 저장소 테스트가 저장소 안의 두 값이 같은지와 다른 자리에 값이 없는지 본다. 그래서 값을 바꾸려면 서버 설정과 화면 상수를 함께 바꿔 배포한다 | 작성자 | 표시 도우미가 동기 함수라 서버 값을 기다리면 모든 화면이 늦게 그려진다. 스펙 DECISION8 로 바꿀 일이 드물다. 운영 설정만 바꾸면 화면과 어긋나므로 ADR 의 "감당할 것" 에 적었다 |
| DECISION3 | 요청에 남은 시간대 칸(스펙 DECISION7) | PR1 부터 「옛 화면의 요청」 규칙을 적용한다. PR3 이후에도 그 절의 제거 조건을 만족할 때까지 검사한다 | 작성자 | 버리면 배포 전에 열어 둔 고치기 화면이 런던 시각을 서울 시각으로 바꿔 저장한다. 서울 작업은 옛 화면도 그대로 저장된다 |
| DECISION4 | 옛 반복 작업의 다음 실행 다시 계산(스펙 DECISION10) | Flyway 대신 PR1 의 기동 정리기가 발화기를 열기 전에 한다. 발화 대기 작업도 서비스 시간대의 지금 뒤 첫 시각으로 옮기고 시간대와 함께 저장한다. 정리 실패 뒤에도 발화기는 옛 반복 작업을 발화 대상에서 뺀다. PR2 에서 컬럼과 정리기, 발화 검사를 함께 지운다 | 작성자 | 마이그레이션은 설정 값과 cron 계산을 읽지 못해 서울을 다시 적어야 한다. 정리가 끝나기 전에 옛 일정이 발화하면 스펙 DECISION10 을 어긴다 |
| DECISION5 | 조용한 시간 판정 | `ProactiveQuietHours.quiet(Instant)` 를 시간대 인자 없는 인스턴스 메서드로 바꾸고, 정적 호출을 하던 `EventWatchNotices` 가 빈을 주입받는다. 아침 브리핑, 매일 깨우기, 새 항목 살펴보기가 같이 쓴다 | 작성자 | 판정 기준을 한 곳에 둔다. 지금 정적 메서드가 받는 시간대가 세 기능에서 서로 다르다 |
| DECISION6 | 사용량 날짜별 합계의 고정 9시간 | PR3 에서 질의는 줄을 돌려주고 서버가 서비스 시간대로 날짜를 묶는다 | 작성자 | 질의 안의 9시간도 시간대 값을 적은 자리다. 인자로 넘기면 H2 가 거절한다 |
| DECISION7 | 「한국 시간」 안내의 자리 | 작업 폼의 시각 칸과 cron 칸, 매일 깨우기 시각 칸 아래 보조 글. 새 항목 살펴보기는 시각 칸이 없어 두지 않는다 | 작성자 | 스펙 DECISION6 이 문구와 자리를 설계로 넘겼다 |
| DECISION8 | PR 나눔(스펙 DECISION9) | 스펙대로 셋으로 둔다. PR1 이 설정 record 와 화면 모듈을 만들고 시간대 계산을 서비스 시간대로 옮긴다. PR2 가 전환에 쓰던 컬럼과 정리기, 발화 검사를 지운다. PR3 이 나머지 상수를 설정으로 옮긴다. PR3 은 PR1 뒤라면 PR2 와 순서가 없다. PR1 이 크기 상한에 닿으면 화면 포매터와 문서 고치기를 뒤 단계 PR 로 나눈다 | 작성자 | PR3 은 스무 곳 가까운 파일을 고쳐 PR1 에 합치면 크기 상한에 닿는다. PR2 를 머지할 조건은 PR1 배포와 옛 일정 정리 결과다 |
| DECISION9 | Hermes 쪽 스킬 스크립트의 `Asia/Seoul` | 이 기능에서 바꾸지 않는다 | 작성자 | 스펙 REQ5 는 서버와 화면 코드를 센다. Hermes 스킬은 Control Plane 설정을 읽지 못한다 |
