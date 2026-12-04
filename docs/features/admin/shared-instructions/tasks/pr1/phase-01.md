# Phase 01. 절 목록과 그룹별 조립

**Execution profile**: standard

## 목표

공통 지침을 열한 절의 목록으로 나누고, 실행 조립이 요청자 그룹의 `INSTRUCTION.<열쇠>` 줄을 읽어 고친 절만 그 글로 바꾸게 한다.
줄이 없는 그룹의 결과는 지금 main 의 결과와 글자까지 같아야 한다.

**범위 외**: 저장, 이력, 되돌리기, 관리자 API, 기동 맞추기(phase-02). 문서(phase-03).

## 컨텍스트

**요구사항**: REQ2

**근거 문서**: `docs/features/admin/shared-instructions/spec.md`, `docs/features/admin/shared-instructions/design.md` 의 "절 목록", "조립", "저장"

- 지금 조립은 `ContextAssembler.withResponseInstructions(AssembledContext, InstructionScope)` 가 상수를 `ContextBudgetWriter.SEPARATOR`(`"\n\n"`)로 이어 붙인다. 순서는 답변 형식, 정리된 결과, 도구 호출, 도구 실패, 승인 카드(제목 셋), 이 서비스의 기능, 그다음 대화 실행이면 최신 정보와 출처와 확인을 마치고 답하기, `scope.remembers()` 면 기억이다.
- `ContextAssembler.java` 는 495줄이고 파일 길이 상한은 500줄이다. 조립 본문을 새 빈으로 옮겨 줄 수를 줄인다.
- 그룹 설정 선례: `memory.application.MemoryContextSettings`(그룹이 null 이면 기본값, 깨진 줄은 경고 뒤 기본값).
- JSON 은 Jackson 3(`tools.jackson`)이다. 스트리밍 선례는 `browser.login.application.dto.LoginValues.read`(`createParser`, `JsonToken.PROPERTY_NAME`, `currentName()`).
- 마이그레이션 번호는 `orch queue reserve` 로 `V20261201234844__group_setting_value_mediumtext.sql` 을 예약했다.
- main(5674fb57f)의 `withResponseInstructions(AssembledContext.empty(), scope).instructions()` UTF-8 SHA-256 은 아래다. 바꾸기 전 코드로 측정했다.

| 범위 | SHA-256 | 글자 수 |
| --- | --- | --- |
| `CONVERSATION` | `d017ddd5033daacc8de56715eb01ec26959a0048d1ab759950b938086062ff01` | 10160 |
| `SCHEDULED` | `2fc18250479df92ed4498044bcab2053854bcc57d03a37e0f3e6b9a7e31b9c33` | 8022 |
| `PROACTIVE` | `69a5569704828389a89a3cb1c2091343f3b41bc6b8e3af38d9492e61eabd8284` | 7448 |

## 의도 메모

- 그룹 없이 기본값으로 조립하는 운영 메서드를 남기지 않는다. 운영 호출이 그룹을 빠뜨리면 컴파일이 잡는다(설계 "검증 전략").
- 절 제목은 기본값 상수의 첫 줄에서 읽는다. 제목을 따로 적으면 상수와 어긋날 수 있다.
- 실행은 고친 절의 `body` 만 읽고 `versions` 앞에서 파싱을 멈춘다(설계 "조립").

## 작업 항목

### 1. 마이그레이션과 엔티티

- `backend/src/main/resources/db/migration/V20261201234844__group_setting_value_mediumtext.sql`: `ALTER TABLE group_setting MODIFY COLUMN setting_value MEDIUMTEXT NOT NULL COMMENT '설정 JSON 문자열. 형식과 버전은 Control Plane 이 저장할 때 검사한다';` 한 문장. COMMENT 는 `V20261031171503__group_setting_finish.sql` 의 것을 그대로 쓴다.
- `user/domain/GroupSetting.java`: `columnDefinition = "MEDIUMTEXT"`, 설정 종류 접두어 상수 `INSTRUCTION_PREFIX = "INSTRUCTION."` 를 더한다.

### 2. `GroupSettingStore` 와 저장소

- `GroupSettingRepository`: 한 그룹의 접두어 줄 목록(`findByIdGroupIdAndIdSettingKeyStartingWith`)과 접두어 줄이 있는 그룹 번호 목록(JPQL `select distinct s.id.groupId ... like concat(:prefix, '%')`)을 더한다.
- `GroupSettingStore.readByPrefix(Long groupId, String prefix)` 는 `Map<String, String>`(설정 종류 → 값)을, `groupsWithPrefix(String prefix)` 는 `List<Long>` 를 낸다. phase-02 의 기동 맞추기가 뒤의 것을 쓴다.
- `GroupSettingStore.write` 가 새 줄을 넣을 때 `saveAndFlush` 로 바로 INSERT 해 첫 저장 경합의 예외가 쓰기 트랜잭션 안에서 번역되게 한다.

### 3. 승인 카드 상수 나누기

`context/application/ApprovalCardInstructions.java` 의 `SECTION` 을 `SECTION`(승인 카드), `RELOGIN`(다시 로그인), `CONNECTION_CARD`(연결 카드) 셋으로 나눈다. 글은 바꾸지 않는다. `SECTION` 을 파일 맨 앞에 둔다(`test/e2e/unit/fake-hermes-controls.test.ts` 의 정규식이 첫 `SECTION = """` 를 찾는다).
`ContextAssembler.TOOL_CALL_INSTRUCTIONS` 는 package-private 으로 바꾼다.

### 4. 절 목록과 저장 모양

- `context/application/dto/InstructionSectionKey.java`(신규): 설계 "절 목록" 의 열한 열쇠를 조립 순서로 둔다. `settingKey()` 는 `INSTRUCTION.` 에 이름을 붙인다.
- `context/application/InstructionSections.java`(신규, package-private): 열쇠마다 기본값 상수, 제목(상수 첫 줄의 `# ` 뒤), 기본 본문(첫 `\n\n` 뒤), 넣는 실행(`InstructionScope` 판정), 경고 글(스펙 "범위" 표의 문구 그대로)을 갖는다. `render(title, body)` 는 `"# " + title + "\n\n" + body` 다.
- `context/application/InstructionRows.java`(신규, package-private 클래스와 중첩 record `Row`, `Version`. application 직하에 record 를 두지 않는 rule-70 때문이다): 설계 "저장" 의 JSON(`version`, `revision`, `body`, `baseDefault`, `versions`)을 `@JsonPropertyOrder` 로 순서를 고정해 읽고 쓴다. 실행용 `currentBody(String raw)` 는 스트리밍으로 `version` 과 `body` 만 읽고 `versions` 에서 멈춘다. 모르는 버전이나 깨진 JSON 은 비어 있음을 돌려준다.

### 5. `SharedInstructions` 와 조립 경로

- `context/application/SharedInstructions.java`(신규 `@Service`, 의존은 `GroupSettingStore` 하나): 실행 조립만 맡는다. 관리자 읽기와 쓰기는 phase-02 의 `SharedInstructionEditor` 가 맡아 이 생성자는 phase-02 에서 바뀌지 않는다. `compose(Long groupId, InstructionScope scope)` 가 그룹의 `INSTRUCTION.` 줄을 한 번 읽고, 범위에 드는 절마다 고친 글이나 기본 본문으로 `render` 해 `SEPARATOR` 로 연결한다. 그룹이 null 이면 줄을 읽지 않는다. 읽지 못한 줄은 그 절만 기본값으로 하고 그룹, 절만 넣은 경고 로그를 남긴다.
- `ContextAssembler`: 생성자에 `SharedInstructions` 를 더하고 `withResponseInstructions(AssembledContext context, CurrentUser user, InstructionScope scope)` 가 `compose(user.groupId(), scope)` 뒤에 기존처럼 `context.instructions()` 를 붙인다. Javadoc 을 고친다.
- 호출 세 곳 `chat/turn/application/ChatTurnRunner.java`, `orchestration/application/AgentRunner.java`, `proactive/check/application/ProactiveCheckInput.java` 가 이미 쥔 `CurrentUser` 를 넘긴다.

### 6. 테스트 고치기

- `testsupport/TestContextAssemblers.java`: 줄이 없는 저장소의 `SharedInstructions` 를 만드는 `sharedDefaults()` 를 두고 생성자 호출에 넣는다. `context/ContextAssemblerHybridTest.java`, `context/eval/MemoryEmbeddingEvalTest.java` 의 생성자 호출도 이 도우미를 쓴다.
- 새 인자에 맞춰 고친다: `context/ContextAssemblerTest.java`, `context/VerifyBeforeAnswerInstructionsTest.java`, `context/ResultBlockInstructionsTest.java`, `context/ServiceConceptsInstructionsTest.java`, `context/ToolFailureInstructionsTest.java`, `context/eval/MemoryJudgeEvalTest.java`, `connector/approval/application/FinancialOrderOpeningTest.java`, `orchestration/AgentRunnerSubmitFailureTest.java`, `orchestration/AgentRunnerConnectorContextTest.java`(mock 의 `thenCallRealMethod` 는 새 의존이 null 이다. `ReflectionTestUtils.setField(contextAssembler, "sharedInstructions", TestContextAssemblers.sharedDefaults())` 로 줄이 없는 `SharedInstructions` 를 넣고, stub 과 `verify` 는 세 인자로 고친다).
- `test/e2e/unit/fake-hermes-controls.test.ts`: (파일, 상수) 목록에 `[APPROVAL_CARD, "RELOGIN"]`, `[APPROVAL_CARD, "CONNECTION_CARD"]` 를 승인 카드 뒤에 더한다.

### 7. 이 phase 를 검증하는 테스트

- `context/application/SharedInstructionsEquivalenceTest.java`(신규): 줄이 없는 그룹으로 세 범위를 조립해 위 표의 SHA-256 과 글자 수가 같은지 본다. phase-03 에서 지운다.
- `context/application/SharedInstructionsComposeTest.java`(신규, 단위): mock `GroupSettingStore` 로 한 그룹에만 `INSTRUCTION.SERVICE_CONCEPTS` 줄을 준다. 그 그룹 대화 범위의 결과에 고친 본문이 같은 절 자리(`# 이 서비스의 기능\n\n` 뒤, `# 최신 정보와 출처` 앞)에 있고 다른 그룹 결과에는 없다. 깨진 JSON 과 모르는 `version` 은 그 절만 기본값이다. 범위별 절 수(11, 9, 8)와 제목 순서를 본다. 그룹이 null 이면 저장소를 부르지 않는다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.context.*' --tests 'com.bifos.assistant.orchestration.AgentRunnerSubmitFailureTest' --tests 'com.bifos.assistant.orchestration.AgentRunnerConnectorContextTest' --tests 'com.bifos.assistant.connector.approval.application.FinancialOrderOpeningTest' --tests 'com.bifos.assistant.architecture.*'
cd backend && ./gradlew compileJava compileTestJava checkstyleMain checkstyleTest
node --test test/e2e/unit/fake-hermes-controls.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/db/migration/V20261201234844__group_setting_value_mediumtext.sql` | 신규 |
| `backend/src/main/java/com/bifos/assistant/user/domain/GroupSetting.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/user/infra/GroupSettingRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/user/application/GroupSettingStore.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/ApprovalCardInstructions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/dto/InstructionSectionKey.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/context/application/InstructionSections.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/context/application/InstructionRows.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/context/application/SharedInstructions.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/context/application/ContextAssembler.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/orchestration/application/AgentRunner.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckInput.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/testsupport/TestContextAssemblers.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/ContextAssemblerHybridTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/eval/MemoryEmbeddingEvalTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/ContextAssemblerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/VerifyBeforeAnswerInstructionsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/ResultBlockInstructionsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/ServiceConceptsInstructionsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/ToolFailureInstructionsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/eval/MemoryJudgeEvalTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/connector/approval/application/FinancialOrderOpeningTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/AgentRunnerSubmitFailureTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/orchestration/AgentRunnerConnectorContextTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/application/SharedInstructionsEquivalenceTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/context/application/SharedInstructionsComposeTest.java` | 신규 |
| `test/e2e/unit/fake-hermes-controls.test.ts` | 수정 |
