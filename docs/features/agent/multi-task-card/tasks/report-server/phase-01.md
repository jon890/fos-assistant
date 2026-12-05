# Phase 01. 보고와 일 이름 칸, 가림 규칙, 보고 저장 서비스

**Execution profile**: standard

## 목표

하위 작업 줄에 마지막 보고(`report_text`)와 일 이름(`work_title_text`)을 둘 칸을 더하고, 보고를 검사하고 가려 암호화해 저장하는 서비스를 만든다. 다음 phase 의 MCP 도구와 카드 응답이 이 서비스를 쓴다.

**범위 외**: MCP 도구 `agent_report`(phase 2), 카드 응답(phase 3), 조작 목적의 저장과 읽기 API(index 의 `deferred`).

## 컨텍스트

**요구사항**: REQ12

**근거 문서**: `docs/features/agent/multi-task-card/spec.md` 의 REQ12, DECISION40, DECISION44, DECISION47, DECISION50, DECISION57, `docs/features/agent/multi-task-card/design.md` 의 "맡은 에이전트의 결과 보고(PR2)" 와 DECISION20, DECISION21

- 하위 작업 엔티티는 `backend/src/main/java/com/bifos/assistant/orchestration/domain/DelegatedSubtask.java` 다. 처음 저장 뒤 바뀌는 칸은 `updatable = false` 로 매핑하고 `DelegatedSubtaskRepository` 의 조건부 update 로만 바꾼다(rule-68).
- 이름과 지시의 암호화는 `orchestration/infra/SubtaskTexts.java` 가 한다. AAD 는 `delegated_subtask:<id>:<칸>:user:<user_id>`, KEK 가 없으면 평문이다. 같은 방식으로 `title` 과 `report` 칸을 더한다.
- 비밀값 가림은 `runtime/domain/ToolDetailRedactor.java` 다. 공개 메서드 `redact` 는 `{` 나 `[` 로 시작하는 글을 JSON 으로 읽고 실패하면 통째로 가리므로, 보고 글에는 쓰지 않는다. 글 하나에 비밀값 규칙(`redactText` 와 `redactAssignments`)만 거는 공개 메서드를 더한다.
- `orchestration/application/` 직하에는 클래스가 이미 30개라 상한(`architecture/PackageLayoutRules.java` 의 `APPLICATION_SIZE_LIMIT`)에 닿았다. 새 클래스를 그 자리에 두지 않는다. 검사와 정리는 `orchestration/domain` 의 순수 클래스, 저장 진입점은 이미 있는 `Subtasks`(436줄), 읽기는 `WorkViews`(154줄)에 둔다. 서비스가 밖에 내는 타입은 중첩하지 않고 `application/dto` 에 둔다(rule-25).
- 마이그레이션 번호는 예약해 두었다: `V20261204150008__subtask_report.sql`. 문자열 칸 정렬 규칙과 DDL 만 담는 규칙은 `backend/docs/data-schema.md` 의 "마이그레이션 작성 규칙" 이다.

## 의도 메모

- 보고 저장은 `where id = ? and current_execution_id = ? and status = 'RUNNING'` 조건부 update 다. 부른 실행이 그 하위 작업의 지금 실행일 때만 바뀐다. 손자(같은 `subtask_id` 를 물려받은 다른 실행)와 일이 아닌 실행은 0줄이라 저장되지 않는다(스펙 DECISION55, DECISION51).
- 칸 전후 값은 `sensitive` 이거나 비밀값 규칙 또는 개인 식별 값 형식에 걸리면 둘 다 버리고 `sensitive=true` 로 저장한다. 결과 한 줄, 기준, 알약 글, 단추 글, 사이트 이름, 칸 이름은 걸린 부분만 `[가림]` 으로 바꾼다(설계 DECISION21). 가림은 UUID 를 `[항목 N]` 으로 바꾸지 않는다(`ToolDetailRedactor` 의 `KEEP_IDENTIFIERS` 와 같은 처리). 단추 주소는 고칠 수 없으므로 `https` 가 아니거나, 개인 식별 값 형식이 있거나, 비밀 이름이 붙은 질의(`token=`, `password=` 처럼 `redactAssignments` 가 바꾸는 것)가 있으면 그 단추를 버린다. 주소에는 32자 이상 이어진 글자 규칙을 쓰지 않는다. Notion, Google 문서 주소의 긴 id 가 걸려 정상 단추가 사라지기 때문이다.
- 숫자 형식은 모두 앞뒤에 숫자가 붙지 않을 때만 잡는다(`(?<!\d)`, `(?!\d)`). 긴 주문 번호 안의 부분 문자열을 잡지 않기 위해서다.
- 주민등록번호는 앞 여섯 자리의 월(01에서 12)과 일(01에서 31)이 맞고 일곱째 자리가 1에서 8일 때다. 하이픈이나 빈칸으로 나눈 모양은 그것만으로 잡고, 13자리를 붙여 쓴 모양은 주민등록번호 검증 숫자까지 맞을 때만 잡는다. 바코드(`880...`)와 13자리 주문 번호를 잡지 않기 위해서다.
- 카드 번호는 4자리 넷 묶음이나 15에서 16자리 연속 숫자이면서 Luhn 검사를 통과할 때만, 계좌번호는 하이픈으로 나눈 3에서 4묶음에 숫자 합이 10에서 14자리일 때만 잡는다. 금액(`12,800원`)과 날짜(`2026-12-05`)는 잡지 않는다(스펙 DECISION57).
- 길이 상한은 설정 `assistant.delegation.report.*` 다. 넘는 글은 자르고 `…` 를 붙인다. 칸 수 상한(12)은 자르지 않고 거절한다(설계 "맡은 에이전트의 결과 보고(PR2)").
- 일 이름은 이름, 지시와 같은 `text_key_id` 로 감싼다. 그래서 `rewrite` 로 이름과 지시를 다시 감쌀 때 일 이름도 평문으로 받아 함께 다시 감싼다.

## 작업 항목

### 1. `backend/src/main/resources/db/migration/V20261204150008__subtask_report.sql`

DDL 만 둔다. 칸마다 `COMMENT` 를 단다.

- `delegated_subtask` 에 `report_text TEXT NULL`, `report_key_id BIGINT NULL`, `work_title_text VARCHAR(1024) NULL`

### 2. `backend/src/main/java/com/bifos/assistant/runtime/domain/PersonalDataPatterns.java`(신규)

`final` 유틸. `static boolean found(String text)` 와 `static String mask(String text)`(걸린 부분을 `[가림]` 으로). 형식은 이메일, 한국 휴대폰과 지역 번호(`010-1234-5678`, `01012345678`, `+82 10 ...`, `02-123-4567`), 주민등록번호, 카드 번호(Luhn), 계좌번호(셋 다 위 의도 메모의 경계와 검사). 안전 경계 목록이라 사이트별 분기 금지의 예외라고 주석에 적는다.

### 3. `backend/src/main/java/com/bifos/assistant/runtime/domain/ToolDetailRedactor.java`

`public static String redactPlain(String text)` 를 더한다. JSON 으로 읽지 않고 `redactAssignments(redactText(text, KEEP_IDENTIFIERS))` 만 건다(UUID 를 바꾸지 않는다). null 은 null.

### 4. `backend/src/main/java/com/bifos/assistant/orchestration/domain/DelegatedSubtask.java`

- 칸 `workTitleText`(`work_title_text`, length 1024), `reportText`(`report_text`, `insertable = false, updatable = false`), `reportKeyId`(`report_key_id`, 같은 매핑)
- `waiting(...)` 에 마지막 인자 `String workTitle` 을 더한다(비면 null)
- `sealTexts(String name, String task, String title, Long keyId)` 로 바꾼다
- `rewrite(String name, String task, String title, List<Long> dependsOn, String editKey)` 로 바꾼다. title 은 평문으로 받는다

### 5. `backend/src/main/java/com/bifos/assistant/orchestration/infra/SubtaskTexts.java`

- `seal` 이 `work_title_text` 도 `title` 칸 AAD 로 감싼다(null 이면 그대로 null)
- `title(DelegatedSubtask)` 를 더한다. 없거나 풀지 못하면 null 이다. "읽을 수 없는 메시지입니다." 를 돌려주면 고치기가 그 글을 일 이름으로 다시 감싸 굳히기 때문이다
- `sealReport(DelegatedSubtask, String json)` 은 `crypto.domain.SealedText` 를 돌려준다(평문이면 keyId 가 null), `openReport(DelegatedSubtask)` 는 `Optional<String>`. AAD 는 `delegated_subtask:<id>:report:user:<user_id>`. 풀지 못하면 빈 값과 경고 로그

### 6. `backend/src/main/java/com/bifos/assistant/orchestration/infra/DelegatedSubtaskRepository.java`

- `recordReport(id, executionId, text, keyId)`: `@Modifying` JPQL `update ... set reportText, reportKeyId where id = :id and currentExecutionId = :executionId and status = 'RUNNING'`
- `requeueAsNew` 의 set 절에 `s.reportText = null, s.reportKeyId = null` 을 더한다(설계 "대화로 고친 줄은 보고를 비운다"). `requeue` 와 `PAUSED` 에서 다시 줄 서는 쿼리는 바꾸지 않는다

### 7. `backend/src/main/java/com/bifos/assistant/orchestration/domain/SubtaskReport.java`(신규)와 `SubtaskReportRules.java`(신규)

- record `SubtaskReport(String kind, String basis, String summary, List<Field> fields, Link nextAction, Link view, Long executionId, Instant reportedAt)`. 중첩 record `Field(String name, String before, String after, String state, String waitLabel, boolean sensitive)`, `Link(String label, String url)`. 상수 `KINDS = List.of("profile", "resume", "shopping", "ledger", "schedule", "research")`, `STATES = List.of("applied", "waiting", "not_yet")`, `boolean pending()`(`applied` 가 아닌 칸이 있는가). 모델이 보낸 값도 같은 모양으로 받는다(`executionId`, `reportedAt` 은 비어 있다)
- `SubtaskReportRules`: 한도를 값으로 받는 record(설정 클래스에 기대지 않는다). `Optional<String> problem(SubtaskReport raw)` 는 고칠 방법 문구를, `SubtaskReport clean(SubtaskReport raw)` 는 자르고 가리고 주소를 검사한 값을 돌려준다(아래 9의 검사와 정리)

### 8. `backend/src/main/java/com/bifos/assistant/orchestration/config/SubtaskReportProperties.java`(신규)와 `backend/src/main/resources/application.yml`

`@ConfigurationProperties("assistant.delegation.report") @Validated` record. 기본값: `summary-max-chars` 200, `basis-max-chars` 120, `field-name-max-chars` 40, `field-value-max-chars` 300, `wait-label-max-chars` 20, `label-max-chars` 30, `url-max-chars` 2048, `max-fields` 12. 0 이하면 기동을 멈춘다. yml 의 `delegation:` 아래 `report:` 에 같은 값과 한 줄 주석을 둔다.

### 9. `backend/src/main/java/com/bifos/assistant/orchestration/application/dto/ReportOutcome.java`(신규)와 `Subtasks`, `WorkViews`

- `ReportOutcome` record(`Kind kind`, `String message`)와 enum `Kind`(`SAVED`, `NOT_SUBTASK`, `INVALID`). dto 패키지라 중첩 enum 을 둬도 된다
- `Subtasks.recordReport(Long userId, Long executionId, SubtaskReport raw)` → `ReportOutcome`. `@Transactional` 이고 `reportedAt` 은 `Clock` 으로 적는다
  - `SubtaskExecutionRepository.findSubtaskId(executionId)` 로 줄을 찾고, 주인과 지금 실행과 `RUNNING` 을 본다. 아니면 `NOT_SUBTASK`("결과는 답 글로 돌려준다")
  - 검사: `summary` 가 비었거나, 칸 이름이 비었거나, 모르는 `state`, 칸이 12개를 넘으면 `INVALID` 와 고칠 방법(예: "칸을 묶어 12개 안으로 다시 부른다", "state 는 applied, waiting, not_yet 가운데 하나다")
  - 정리: 모르는 `kind` 는 null, 글은 상한에서 자름, 가림(의도 메모), 주소 검사
  - JSON 으로 쓰고(`executionId`, `reportedAt` 포함) `SubtaskTexts.sealReport` 로 감싸 `recordReport` 를 부른다. 0줄이면 `NOT_SUBTASK`
- `WorkViews.report(DelegatedSubtask row)` → `Optional<SubtaskReport>`: 풀고 읽는다. 깨진 JSON 은 빈 값과 경고

### 10. 호출부 맞추기

- 일 이름은 단계마다의 값이 아니라 일의 값이다. `NewSubtask` 의 칸으로 두지 않고 `Subtasks.insertRows` 의 인자 `String workTitle` 로 받아 `DelegatedSubtask.waiting` 에 넘긴다. 지금 `insertRows` 를 부르는 곳은 null 을 넘기고, phase 3 이 `title` 을 넘기는 길을 연다
- `orchestration/application/WorkDelegations.java` 의 `row.rewrite(...)` 는 `texts.title(row)` 를 title 로 넘기고, `edit` 의 `insertRows` 호출은 `texts.title(first)` 를 같은 줄에서 넘긴다. 파일이 499줄이라 줄을 늘리지 않는다

### 11. 테스트

- `backend/src/test/java/com/bifos/assistant/runtime/domain/PersonalDataPatternsTest.java`(신규): 이메일, `010-1234-5678`, `01012345678`, `900101-1234567`, 검증 숫자가 맞는 13자리 주민등록번호, Luhn 이 맞는 카드 번호 `4111-1111-1111-1111` 과 `4111111111111111`, 계좌번호 `110-123-456789` 는 걸린다. `12,800원`, `2026-12-05`, `2026-12-05 14:30`, 14자리 주문 번호 `20261205123456`, 검증 숫자가 틀린 13자리 주문 번호, `880` 으로 시작하는 13자리 바코드, Luhn 이 틀린 16자리, 더 긴 숫자 안의 `01012345678` 은 걸리지 않는다. `mask` 는 걸린 부분만 바꾼다
- `backend/src/test/java/com/bifos/assistant/runtime/domain/ToolDetailRedactorTest.java`: `redactPlain` 이 `[해외] 주문` 같은 대괄호 글을 통째로 가리지 않고, UUID 를 바꾸지 않으며, `token=abc...` 는 가린다
- `backend/src/test/java/com/bifos/assistant/orchestration/domain/SubtaskReportRulesTest.java`(신규, 단위): `problem` 과 `clean` 의 규칙(아래 통합 테스트의 가림, `kind`, 주소 사례를 순수하게). Notion 처럼 32자 16진 id 가 든 `https` 주소와 UUID 가 든 주소의 단추는 남는다. `?token=` 이 붙은 주소의 단추는 버린다
- `backend/src/test/java/com/bifos/assistant/orchestration/SubtaskReportsTest.java`(신규, `@BackendIntegrationTest`): `SubtaskTestSupport` 로 일을 만들고 지금 실행을 붙인 뒤 `Subtasks.recordReport` 와 `WorkViews.report` 로
  - 정상 보고가 저장되고 `WorkViews.report` 로 같은 값이 읽힌다. 다시 부르면 바뀐다
  - `sensitive` 칸과 이메일, 전화번호, 카드 번호, 계좌번호, 주민등록번호가 든 칸은 전후가 비고 `sensitive=true`. 금액과 날짜가 든 칸은 그대로다. 결과 한 줄의 이메일은 그 부분만 `[가림]` 이다
  - 모르는 `kind` 는 null, `http://` 주소의 단추는 버려진다
  - 지금 실행이 아닌 실행 번호(손자)와 `subtask_id` 가 없는 실행은 `NOT_SUBTASK` 이고 저장되지 않는다
  - 칸 13개, 모르는 `state` 는 `INVALID` 이고 저장되지 않는다
  - `requeueAsNew` 뒤에는 보고가 비고, `resumePaused`(사람 손을 마친 이어 가기) 뒤에는 남는다
  - KEK 가 켜진 테스트 설정이면 `report_text` 원문에 요약 글이 그대로 보이지 않는다
- 이미 있는 `backend/src/test/java/com/bifos/assistant/orchestration/WorkDelegationsTest.java` 의 고치기 테스트가 그대로 통과한다(일 이름 다시 감싸기)

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*PersonalDataPatternsTest' --tests '*ToolDetailRedactorTest' --tests '*SubtaskReportRulesTest' --tests '*SubtaskReportsTest' --tests '*WorkDelegationsTest' --tests '*SubtaskWorksTest' --tests '*SubtaskSchedulerTest'
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew archTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261204150008__subtask_report.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/runtime/domain/PersonalDataPatterns.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/runtime/domain/ToolDetailRedactor.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/domain/DelegatedSubtask.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/domain/SubtaskReport.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/infra/SubtaskTexts.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/infra/DelegatedSubtaskRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/config/SubtaskReportProperties.java` | 신규 |
| `backend/src/main/resources/application.yml` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/domain/SubtaskReportRules.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/dto/ReportOutcome.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/WorkViews.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/Subtasks.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/WorkDelegations.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/runtime/domain/PersonalDataPatternsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/runtime/domain/ToolDetailRedactorTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/domain/SubtaskReportRulesTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/orchestration/SubtaskReportsTest.java` | 신규 |
