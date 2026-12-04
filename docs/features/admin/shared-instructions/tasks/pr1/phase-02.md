# Phase 02. 저장, 이력, 관리자 API

**Execution profile**: standard

## 목표

관리자가 자기 그룹의 공통 지침 절을 읽고, 저장하고, 이력의 버전이나 기본값으로 되돌리고, 기본값 바뀜을 처리하는 API 를 만든다.
배포로 고친 글이 새 기본값과 같아진 절은 기동 때 기본값 상태로 바꾼다.

**범위 외**: MySQL 검사를 로컬에서 돌리는 것(같은 맥의 다른 worker 와 부딪쳐 PR CI 의 `backend-mysql` 로 본다). preview API 와 `qualityBundles`, 화면(PR2). 문서(phase-03).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ3, REQ4, REQ5, REQ6, REQ7

**근거 문서**: `docs/features/admin/shared-instructions/spec.md`, `docs/features/admin/shared-instructions/design.md` 의 "저장", "쓰기 규칙", "관리자 API", "실패와 일관성"

- phase-01 이 만든 `InstructionSections`, `InstructionRows`, `InstructionSectionKey` 에 더한다. `SharedInstructions`(실행 조립)는 고치지 않는다. 관리자 읽기와 쓰기는 새 빈 `SharedInstructionEditor` 가 맡는다. 한 빈에 모으면 파일 길이 상한(500줄)에 닿고, 조립 빈의 생성자를 쓰는 테스트 도우미가 흔들린다.
- 관리자 API 선례: `admin/memory/presentation/MemorySettingAdminController.java` 와 `MemoryAdminDtos.java`, 서비스 쪽 권한 확인은 `MemoryContextSettings.save` 의 `user.isAdmin()` 이다.
- 첫 저장 경합 선례: `followup/application/FollowUpAgentRequests.openNow` 가 `TransactionTemplate` 바깥에서 `DataIntegrityViolationException | PessimisticLockingFailureException` 을 잡는다.
- 사용자 이름: `user/application/UserDisplayNameService.namesInGroup(groupId)`. 지운 사용자는 맵에 없어 이름이 null 이다.
- 기동 작업 선례: `chat/attachment/application/AttachmentCleaner` 의 `@EventListener(ApplicationReadyEvent.class)`.
- 경합 검사 선례: `agent/AgentVisibilityLockTest`(`@MysqlCase(MysqlCase.Reason.ROW_LOCK)`, `CountDownLatch`).
- 실행 통합 테스트 선례: `chat/EmptyConversationTest`(평가 사용자 표시 뒤 `ChatService.send`, `StubHermesRunsClient.received()`).

## 의도 메모

- 상태는 저장하지 않고 읽을 때 정한다. 줄이 없거나 `body` 가 null 이면 `DEFAULT`, `baseDefault` 가 지금 기본값과 같으면 `MODIFIED`, 다르면 `DEFAULT_CHANGED` 다.
- 서비스 메서드도 `isAdmin()` 을 확인한다. 컨트롤러의 `requireAdmin` 하나에만 기대지 않는다.
- 저장 로그에는 그룹, 절, `revision` 만 남기고 본문은 남기지 않는다.
- 사람이 아닌 쓰기를 화면이 구분하도록 버전마다 `reason` 을, 목록에는 마지막 버전의 `reason` 을 응답에 넣는다. 설계의 응답 칸 목록에 이 칸을 phase-03 이 더한다.

## 작업 항목

### 1. 오류 코드

`shared/error/ErrorCode.java` 에 `SHARED_INSTRUCTION_BLANK`(400), `SHARED_INSTRUCTION_CONFLICT`(409), `SHARED_INSTRUCTION_UNKNOWN`(404), `SHARED_INSTRUCTION_VERSION_NOT_FOUND`(404), `SHARED_INSTRUCTION_UNREADABLE`(500)을 한국어 Javadoc 과 함께 더한다.

### 2. 서비스 dto

`context/application/dto/` 에 `SharedInstructionState`(`DEFAULT`, `MODIFIED`, `DEFAULT_CHANGED`), `DefaultChangeAction`(`ADOPT`, `KEEP`), `SharedInstructionVersion`(revision, body, savedBy, savedByName, savedAt, restoredFrom, reason), `SharedInstructionSection`(key, title, scopes, warning, body, defaultBody, state, revision, baseDefault, lastSavedByName, lastSavedAt, lastReason, versions)을 둔다. `InstructionSectionKey.parse(String)` 는 모르는 열쇠에 `SHARED_INSTRUCTION_UNKNOWN` 을 던진다.

### 3. `SharedInstructionEditor` 의 읽기와 쓰기

- `list(CurrentUser)`, `section(CurrentUser, InstructionSectionKey)`: 관리자만, 그 그룹의 줄만 읽는다. 읽지 못한 줄이 있으면 `SHARED_INSTRUCTION_UNREADABLE` 이다.
- `save(admin, key, body, revision)`, `restore(admin, key, toRevision, revision)`, `changeDefault(admin, key, action, revision)`: 본문 정규화(`\r\n`, `\r` 을 `\n` 으로, 끝 공백과 빈 줄 제거, 설계 DECISION6) 뒤 빈 글이면 `SHARED_INSTRUCTION_BLANK`. 한 `TransactionTemplate` 안에서 `readForUpdate` 로 잠그고 `revision` 을 비교한 뒤 설계 "쓰기 규칙" 표대로 쓰고, 바깥에서 `DataIntegrityViolationException | PessimisticLockingFailureException` 을 `SHARED_INSTRUCTION_CONFLICT` 로 바꾼다. 쓰지 않는 경우도 `revision` 은 먼저 비교한다.
- `context/application/SharedInstructionEditor.java`(신규 `@Service`): 의존은 `GroupSettingStore`, `UserDisplayNameService`, `PlatformTransactionManager`(`TransactionTemplate` 을 만든다), `Clock` 이다.
- `InstructionRows` 에 버전 더하기(20개 유지, `revision` + 1, `baseDefault` 갱신), 기본값 표시 버전, `KEEP` 의 기준 옮기기를 둔다.
- `catchUpDefaults()`(`@EventListener(ApplicationReadyEvent.class)`): `groupsWithPrefix` 의 그룹마다 `body` 가 지금 기본값과 같은 절에 `savedBy` null, `reason` `DEFAULT_CAUGHT_UP` 인 기본값 표시 버전을 같은 잠금과 `revision` 으로 더한다. 실패는 경고 로그만 남기고 기동을 멈추지 않는다.

### 4. 관리자 API

`admin/instruction/presentation/SharedInstructionAdminController.java` 와 `SharedInstructionAdminDtos.java`(신규): 설계 "관리자 API" 의 `GET` 목록, `GET {key}`, `PUT {key}`, `POST {key}/restore`, `POST {key}/default-change`. 경로 변수는 문자열로 받아 `InstructionSectionKey.parse` 로 바꾼다. 요청의 `revision` 은 `@NotNull` 이다. 목록 응답에는 `versions` 를 넣지 않고 `baseDefault` 는 `DEFAULT_CHANGED` 일 때만 넣는다.

### 5. 이 phase 를 검증하는 테스트

- `admin/instruction/SharedInstructionAdminTest.java`(신규, `@BackendIntegrationTest`, 다른 테스트가 쓰지 않는 그룹 번호):
  - REQ1: 줄이 없는 그룹의 목록이 열한 절 모두 `DEFAULT` 이고 `body` 와 `defaultBody` 가 같다. `MEMBER` 는 서비스 호출이 `FORBIDDEN` 이다. 다른 그룹 관리자의 목록에는 이 그룹의 저장이 보이지 않는다. 모르는 열쇠는 `SHARED_INSTRUCTION_UNKNOWN` 이다.
  - REQ3: 공백만 보내면 `SHARED_INSTRUCTION_BLANK` 이고 줄이 생기지 않는다. 고친 절에 공백을 보내도 이력과 지금 글이 그대로다. 기본값 세 배 길이 글이 저장된다. 본문 안의 빈 줄과 `#` 줄이 그대로 남는다. 끝 줄바꿈만 다른 기본값 글은 `DEFAULT` 로 남는다.
  - "쓰기 규칙" 표의 줄마다: 지금 글과 같은 저장, `DEFAULT` 에 기본값 글, 고친 절에 기본값 글(기본값 표시 버전), 이력 되돌리기(지금 글과 같아도 버전이 늘고 `restoredFrom` 이 있다), 기본값 표시 버전으로 되돌리기와 본문이 지금 기본값과 같은 버전으로 되돌리기(둘 다 기본값 표시 버전), 이미 기본값인 절의 이력 되돌리기, `ADOPT` 두 경우, `KEEP` 두 경우.
  - 이력에 없는 번호로 되돌리면 `SHARED_INSTRUCTION_VERSION_NOT_FOUND` 다. 쓰지 않는 요청(같은 글 저장, `KEEP`, `ADOPT`)도 오래된 `revision` 이면 `SHARED_INSTRUCTION_CONFLICT` 다.
  - REQ4: 21번 저장하면 이력이 20개이고 첫 저장본이 없으며 버전마다 저장한 사람 이름과 때가 있다. 저장한 사용자를 지우면 이름이 null 이다.
  - REQ5: 버전 3 으로 되돌리면 지금 글이 버전 3 본문이고 이력 맨 위에 새 버전이 있으며 `SharedInstructions.compose` 의 그 절도 버전 3 본문이다. 기본값으로 되돌리면 목록의 마지막 저장 칸이 되돌린 관리자와 때이고 조립은 기본값이다.
  - REQ6: `baseDefault` 를 다른 글로 둔 JSON 줄을 직접 쓰면 `DEFAULT_CHANGED` 이고 `baseDefault` 와 지금 기본값이 함께 온다. `KEEP` 뒤 `MODIFIED`, 다른 관리자의 `KEEP` 뒤 같은 `revision` 의 `ADOPT` 는 기본값이 된다. 조립은 고친 글을 그대로 쓴다.
  - REQ7: 같은 `revision` 으로 두 번 저장하면 두 번째가 `SHARED_INSTRUCTION_CONFLICT` 이고 이력은 하나만 늘었다.
  - 기동 맞추기: 지금 기본값과 같은 `body` 의 줄에 `catchUpDefaults()` 를 부르면 `DEFAULT` 이고 맨 위 버전의 `reason` 이 `DEFAULT_CAUGHT_UP` 이다.
  - 읽지 못한 줄: 깨진 JSON 줄이 있는 그룹의 목록과 그 절의 저장이 `SHARED_INSTRUCTION_UNREADABLE` 이고 줄은 그대로다.
  - 64KB 를 넘는 글을 저장하고 다시 읽는다. 메서드에 `@MysqlCase(MysqlCase.Reason.MIGRATION_DDL)` 을 단다. H2 는 엔티티로 스키마를 만들어 마이그레이션을 증명하지 못한다.
  - 첫 저장 경합: 줄이 없는 절에 `revision` 0 저장 둘을 동시에 보내면 하나는 성공하고 하나는 `SHARED_INSTRUCTION_CONFLICT` 이며 이력은 하나다. 메서드에 `@MysqlCase(MysqlCase.Reason.ROW_LOCK)` 을 단다.
- `admin/instruction/SharedInstructionAdminMysqlTest.java`(신규): `@MysqlIntegrationTest` 로 위 클래스를 상속해 `@MysqlCase` 사례를 PR CI 의 MySQL 검사(`backend-mysql`)에서 돌린다(선례 `agent/AgentVisibilityMysqlLockTest`). 로컬에서는 MySQL 검사를 돌리지 않는다.
- `chat/SharedInstructionRunTest.java`(신규, REQ2): 한 그룹에 "이 서비스의 기능" 절을 문장 하나 더해 저장한 뒤 그 그룹 사용자와 다른 그룹 사용자가 대화를 보내면, 가짜 Hermes 가 받은 앞 실행의 `instructions` 에서 `# 이 서비스의 기능\n\n` 다음 절 본문에 그 문장이 있고 뒤 실행에는 없다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.admin.instruction.*' --tests 'com.bifos.assistant.chat.SharedInstructionRunTest' --tests 'com.bifos.assistant.context.*' --tests 'com.bifos.assistant.architecture.*'
cd backend && ./gradlew checkstyleMain checkstyleTest
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/shared/error/ErrorCode.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/dto/SharedInstructionState.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/context/application/dto/DefaultChangeAction.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/context/application/dto/SharedInstructionVersion.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/context/application/dto/SharedInstructionSection.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/context/application/dto/InstructionSectionKey.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/SharedInstructionEditor.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/context/application/InstructionRows.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/InstructionSections.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/instruction/presentation/SharedInstructionAdminController.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/admin/instruction/presentation/SharedInstructionAdminDtos.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/admin/instruction/SharedInstructionAdminTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/admin/instruction/SharedInstructionAdminMysqlTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/chat/SharedInstructionRunTest.java` | 신규 |
