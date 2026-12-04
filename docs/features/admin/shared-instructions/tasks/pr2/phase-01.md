# Phase 01. 실행 종류별 미리보기 API 와 절마다의 짝 묶음

**Execution profile**: standard

## 목표

관리자 API 에 실행 종류별 전체 미리보기(`GET /api/v1/admin/shared-instructions/preview?scope=`)와 읽기 결과의 `qualityBundles` 칸을 더한다. 화면(뒤 phase)이 이 두 가지를 읽는다.

**범위 외**: web 의 서버 라우트와 화면(phase 02 부터 04).

## 컨텍스트

**요구사항**: REQ12, REQ13

**근거 문서**: `docs/features/admin/shared-instructions/spec.md`, `docs/features/admin/shared-instructions/design.md` 의 "관리자 API", "절 목록"(짝 묶음 칸), "실패와 일관성"(읽지 못한 줄), 결정 DECISION9, DECISION10

- 실행 조립은 `backend/src/main/java/com/bifos/assistant/context/application/SharedInstructions.java` 의 `compose(Long groupId, InstructionScope scope)` 다. 그룹의 `INSTRUCTION.` 줄을 `GroupSettingStore.readByPrefix` 로 한 번 읽고, 읽지 못한 줄은 그 절만 기본값으로 조립한다.
- 관리자 읽기는 `SharedInstructionEditor` 다. `list(CurrentUser)` 가 읽지 못한 줄을 만나면 `decode` 가 500 `SHARED_INSTRUCTION_UNREADABLE` 을 던진다.
- 설계는 미리보기를 "실행 조립과 같은 함수" 로 만든다(DECISION9). 읽지 못한 줄이 있으면 목록 읽기처럼 500 으로 올린다. 근거는 설계 "실패와 일관성" 의 읽지 못한 줄 항목이다.
- 절 목록은 `InstructionSections`(package-private). 짝 묶음은 설계 "절 목록" 표의 마지막 칸이다. `ANSWER_FORMAT`: `answer-quality`, `RESULT_BLOCK`: `warm-companion`, `TOOL_FAILURE`: `answer-quality`, `APPROVAL_CARD`: `service-concepts`, `CONNECTION_CARD`: `in-chat-login`, `SERVICE_CONCEPTS`: `service-concepts`, `SEARCH`: `answer-quality`, `VERIFY`: `answer-hard`. 나머지 절은 빈 목록이다.
- 묶음 파일은 `backend/src/main/resources/quality/bundles/<id>.json` 이고 `quality.application.EvalBundles`(빈)의 `find(id)` 로 찾는다. `context` 는 `quality` 를 import 하지 않는다(층 방향). 짝 묶음은 문자열 id 로만 둔다.
- 지금 절 수는 14 다. 범위별 절 수는 `CONVERSATION` 14, `SCHEDULED` 11, `PROACTIVE` 8 이다(설계 검증 전략의 11, 9, 8 은 11절 때의 값).

## 의도 메모

- 미리보기 응답 모양은 설계대로 `{text, chars}` 하나다. 절마다 나눈 모양은 두지 않는다. 화면은 글과 글자 수만 그린다.
- 경로 `/preview` 는 `/{key}` 와 같은 깊이다. Spring 은 리터럴 경로를 먼저 고르므로 `preview` 를 열쇠로 읽지 않는다. 테스트로 확인한다.
- `scope` 를 enum 으로 받으면 모르는 값이 400 이 된다. 그대로 둔다(열쇠와 달리 404 로 구분할 까닭이 없다).

## 작업 항목

### 1. `SharedInstructions.java` 의 조립 함수 나누기

`compose(Long groupId, InstructionScope scope)` 의 본문을 package-private `static String compose(Long groupId, Map<String, String> rows, InstructionScope scope)` 로 옮기고 공개 메서드는 줄을 읽어 그 함수를 부른다. 실행 경로의 결과는 그대로다.

### 2. `InstructionSections.java` 에 짝 묶음

`Section` record 에 `List<String> qualityBundles` 를 더하고 `put(...)` 에 인자를 더해 위 짝을 넣는다.

### 3. `SharedInstructionEditor.java` 에 `preview(CurrentUser admin, InstructionScope scope)` 와 `qualityBundles`

- `preview` 는 `requireAdmin` 뒤 `settings.readByPrefix(groupId, INSTRUCTION_PREFIX)` 로 줄을 읽고, 절마다 `decode` 로 읽을 수 있는지 확인한 뒤(읽지 못하면 500 `SHARED_INSTRUCTION_UNREADABLE`) `SharedInstructions.compose(groupId, rows, scope)` 의 글을 돌려준다.
- `view(...)` 가 `SharedInstructionSection` 에 `section.qualityBundles()` 를 넣는다.

### 4. `context/application/dto/SharedInstructionSection.java` 에 `List<String> qualityBundles` 칸

Javadoc 에 "절과 짝인 품질 묶음 id. 없으면 빈 목록" 을 적는다. 생성자 호출은 `SharedInstructionEditor.view` 하나다.

### 5. `SharedInstructionAdminController.java` 와 `SharedInstructionAdminDtos.java`

- `@GetMapping("/preview") PreviewView preview(@RequestParam InstructionScope scope)` 를 더한다. `PreviewView(String text, int chars)` 이고 `chars` 는 `text.length()` 다.
- `SectionView` 에 `List<String> qualityBundles` 칸을 더한다. 목록과 한 절 응답 모두에 넣는다.

### 6. 테스트

- `backend/src/test/java/com/bifos/assistant/admin/instruction/SharedInstructionAdminTest.java`: 고친 절이 없는 그룹의 세 범위 미리보기 글이 `shared.compose(groupId, scope)` 와 같고 `# ` 제목 줄 수가 14, 11, 8 인지. `SERVICE_CONCEPTS` 를 저장한 뒤 세 범위 모두에 고친 글이 있는지. 줄 하나를 깨진 JSON 으로 넣으면 미리보기가 `SHARED_INSTRUCTION_UNREADABLE` 인지. MEMBER 는 `FORBIDDEN` 인지. 모든 절의 `qualityBundles` id 가 `EvalBundles.find(id)` 로 찾아지는지(빈을 주입한다).
- `backend/src/test/java/com/bifos/assistant/admin/instruction/SharedInstructionAdminControllerTest.java`: `GET /preview?scope=PROACTIVE` 가 200 이고 `chars` 가 `text` 길이와 같은지, `scope=NOPE` 가 400 인지, 목록의 `SERVICE_CONCEPTS` 줄에 `qualityBundles[0]` 이 `service-concepts` 인지.
- `backend/src/test/java/com/bifos/assistant/chat/SharedInstructionRunTest.java`: 저장 뒤 실행에서 가짜 Hermes 가 받은 `instructions` 가 `editor.preview(adminA, InstructionScope.CONVERSATION)` 의 글을 담는지(같은 함수인지 확인, 설계 검증 전략 REQ12).

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*SharedInstructionAdminTest' --tests '*SharedInstructionAdminControllerTest' --tests '*SharedInstructionRunTest' --tests '*SharedInstructionsComposeTest'
cd backend && ./gradlew checkstyleMain checkstyleTest spotlessCheck
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/context/application/SharedInstructions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/InstructionSections.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/SharedInstructionEditor.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/dto/SharedInstructionSection.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/instruction/presentation/SharedInstructionAdminController.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/admin/instruction/presentation/SharedInstructionAdminDtos.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/admin/instruction/SharedInstructionAdminTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/admin/instruction/SharedInstructionAdminControllerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/chat/SharedInstructionRunTest.java` | 수정 |
