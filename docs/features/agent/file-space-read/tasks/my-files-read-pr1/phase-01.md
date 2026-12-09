# Phase 01. 내 파일 읽기 도구와 작업 폴더 단락

**Execution profile**: standard

## 목표

비서가 "내 파일" 링크로 파일 하나의 글을 읽는 MCP 도구 `file_space_read` 와, 대화 turn 의 실행 입력에 "작업 폴더" 단락을 더한다.

**범위 외**: 찾기 도구의 동작(설명 문장만 바꾼다), 맡긴 일 결과물 읽기(`work_tree_read`, `MessageFileTexts`), 그룹 공개 에이전트의 읽기, 엑셀과 PDF 해석.

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ3, REQ4, REQ5, REQ6, REQ7, REQ8

**근거 문서**: `docs/features/agent/file-space-read/spec.md`, `docs/features/agent/file-space-read/design.md`, `backend/docs/adr/ADR-20261209-delegated-file-read.md`, `hermes/docs/contract/sandbox.md` 의 "큰 도구 결과의 저장"

- 찾기 도구 `mcp/filespace/application/McpFileSpaceSearch.java` 와 인자 검사 `mcp/presentation/McpFileSpaceCalls.java` 가 따를 틀이다. 쓸 수 있는 에이전트 판정(`allowed`)과 제목 규칙(`displayTitle`)을 그대로 쓴다
- 보관 행 찾기는 `ChatArtifactRepository.findByIdAndVaultUserIdAndVaultBundleIdIsNullAndDeletedAtIsNull`, 본문 풀기는 `ArtifactVaultBodies.open`, 제목과 설명 풀기는 `ArtifactVaultMeta.open` 이다. `ArtifactVaultService` 는 파일 길이 상한(500줄)에 닿아 있어 고치지 않는다
- `McpController`(499줄)와 `ChatTurnRunner`(500줄)도 상한에 닿아 있다. 줄을 늘리지 않게 고친다
- 바깥 글 판정은 `McpCaptureJudge.INTERNAL_TOOLS` 에 이름을 넣지 않는 것으로 된다. 고칠 코드가 없다
- 실패 결과는 `McpToolService.jsonFailure(fields, next, true)` 로 감싼다. 지금 패키지 안 메서드라 공개한다

## 의도 메모

- 본문을 메타 JSON 칸에 넣지 않는다. Hermes 가 `{"result": 글}` 로 한 번 더 감싸 따옴표가 두 번 이스케이프된다(설계 DECISION3)
- 크기 셈은 Python `json.dumps(ensure_ascii=False)` 와 같다. `"`, `\`, `\b\f\n\r\t` 는 2자, 그 밖의 C0 제어 문자는 6자, 나머지 코드 포인트는 1자, 감싸기 `{"result": ""}` 는 14자다. 테스트의 기대 길이는 Python 으로 잰 값을 고정한다
- 한 답의 이어 읽기 세 번은 도구 설명만 갖고 서버는 세지 않는다(설계 DECISION4)
- `ChatTurnRunner` 는 `artifacts.agentPreamble(conversation, sandboxed)` 대신 `WorkFolderNotice.preamble(...)` 을 불러 줄 수를 늘리지 않는다. 결과물 폴더 단락은 그대로 두고 그 뒤에 작업 폴더 단락을 붙인다

## 작업 항목

### 1. 글 풀기 `chat/artifact/domain/VaultTextDecoding.java`

`static Optional<String> decode(byte[] body)`: UTF-8 BOM 제거 뒤 UTF-8, 아니면 엄격한 UTF-8, 실패하면 엄격한 CP949(`x-windows-949`), 둘 다 실패하면 빈 값. 푼 글은 `\r\n`, `\r` 을 `\n` 으로 맞추고 `\n`, `\t` 밖의 C0 제어 문자를 지운다.

### 2. 보관 글 읽기 `chat/artifact/application/VaultFileTexts.java` 와 `dto/VaultFileText.java`

`VaultFileText text(Long ownerUserId, Long id)`: 주인 확인 조회(없으면 `ARTIFACT_NOT_FOUND` 의 `ApiException`), 메타 풀기, 형식 판정(`html`, `md`, `txt`, `csv`, `tsv`, `css` 만 글), 글 형식이면 `ArtifactVaultBodies.open` 으로 풀고 `VaultTextDecoding` 과 HTML 이면 `HtmlText.of`. 결과 record 는 `path`, `title`, `description`, `format`(확장자, 표에 없으면 null), `readable`, `text`(못 푼 글이면 null), `decoded` 여부. 읽기 자리 `Semaphore(2)` 를 10초 기다리고 못 잡으면 `UNAVAILABLE` 로 알 수 있게 한다.

### 3. MCP 도구 `mcp/filespace/application/McpFileSpaceRead.java`

`read(McpCaller, long itemId, int offset)` 와 `definition()`, 크기 맞추기 `mcp/filespace/domain/ToolResultSize.java`(Hermes 셈). 상태: `NOT_ALLOWED`, `NOT_FOUND`, `INVALID_LINK`, `UNSUPPORTED_FORMAT`, `UNREADABLE_TEXT`, `UNAVAILABLE`. 성공 결과는 메타 JSON 한 줄, `---`, 본문을 `ExternalData.wrap` 으로 감싼다. 본문 40,000자와 결과 전체 48,000자 안에서 앞 2,000자 안의 줄바꿈에서 자른다.

### 4. 연결

- `McpFileSpaceCalls.read`: 인자 `link`(필수 글), `offset`(선택 0 이상 정수). 링크 해석(`/files?item=<숫자>`, 서비스 주소가 앞에 붙어도 받음)은 꼴이 아니면 `INVALID_LINK` 결과
- `McpController`: 도구 표와 `CHECK_TREE_TOOLS` 에 `McpFileSpaceCalls.READ`
- `McpToolCatalog`: 목록에서 찾기 뒤에 읽기 정의, `ENGLISH_LEADS` 에 영어 요지
- `McpFileSpaceSearch`: `FOUND` 문장과 설명을 "파일 내용은 주지 않는다. 내용은 file_space_read 에 link 를 넘겨 읽는다" 로
- `web/packages/shared/src/lib/tool-label.ts`, `tool-kind.ts` 에 `file_space_read`

### 5. 작업 폴더 단락

- `AgentToolService.fileTools(Agent)` 가 켜진 toolset 을 한 번 읽어 `AgentFileTools(boolean sandboxed, Boolean workFolder)` 를 돌려준다(읽지 못하면 `sandboxed=false`, `workFolder=null`). `runsInSandbox` 는 이 메서드를 쓴다
- `chat/artifact/application/WorkFolderNotice.java`: `preamble(Conversation, Long requesterId, Agent, boolean noWorkFolder)` 가 결과물 폴더 단락 뒤에 설계 표대로의 단락을 붙인다. 요청자 혼자 쓰는 에이전트(`acceptsAttachmentsFrom`)만 받는다. `ChatTurnRunner` 가 하루 정리, 프로필 처음 나누기, 비서 제안 트리면 `noWorkFolder` 를 참으로 준다
- `ChatTurnRunner` 는 `boolean sandboxed = ...` 줄과 그 주석 줄을 지우고 `artifacts.agentPreamble(...)` 자리에 `workFolder.preamble(...)` 를 부르며, `agentTools` 옆에 필드 하나와 import 하나를 더해 줄 수를 그대로 둔다
- 설계는 `chat.turn.application` 에 두라고 했지만 그 패키지가 클래스 상한(30개)에 닿아 결과물 폴더 단락을 가진 `chat.artifact.application` 에 둔다. `chat.artifact` 는 `chat.turn` 을 모르므로 turn 종류 대신 참거짓을 받는다. 설계 문서의 자리도 같은 PR 에서 고친다

### 6. 테스트

- `VaultTextDecodingTest`(core 단위): BOM, UTF-8, CP949, 둘 다 아닌 바이트, 줄바꿈과 제어 문자
- `ToolResultSizeTest`(core 단위): 따옴표만 40,000자, 따옴표 CSV, 제어 문자, 닫는 표시 든 글의 결과가 48,000자 이하이고 Python 으로 잰 길이와 같음
- `McpFileSpaceReadToolTest`(app 통합): 설계 "검증 전략" 의 REQ1, REQ2, REQ3, REQ4, REQ5, REQ6 사례와 25MiB CP949 CSV 읽기와 힙 측정
- `McpMemoryRememberToolTest`, `McpFollowUpDirectToolTest` 에 `mcp__fos_assistant__file_space_read` 를 부른 대화의 경우
- `WorkFolderNoticeTurnTest`(app 통합): 파일 도구, 셸만, 둘 다 꺼짐, toolset 못 읽음, 그룹 공개 에이전트의 입력
- `McpToolCatalogTest` 목록 순서와 영어 요지
- e2e 시나리오 `test/e2e/scenarios/file-space-read-mcp.ts`: 가짜 Hermes 가 결과물을 넣고 새 대화에서 찾기 다음 읽기로 답한다

### 7. 문서와 품질 묶음

- `backend/core/src/main/resources/quality/bundles/file-space-read.json`
- `docs/features/platform/mcp/flow.md`, `docs/features/agent/workspace/design.md`, 기능 README 상태와 covers

## 검증

```bash
cd backend && ./gradlew :core:test --tests '*VaultTextDecodingTest' --tests '*ToolResultSizeTest' --tests '*McpToolCatalogTest'
cd backend && ./gradlew :app:test --tests '*McpFileSpaceReadToolTest' --tests '*McpFileSpaceSearchToolTest' --tests '*WorkFolderNoticeTurnTest' --tests '*SandboxFileSpaceTurnTest' --tests '*McpMemoryRememberToolTest' --tests '*McpFollowUpDirectToolTest'
cd backend && ./gradlew :app:test --tests '*McpMemoryToolTest'
cd backend && ./gradlew checkstyleMain checkstyleTest spotlessCheck
cd web && pnpm test:node
node --test test/repo/tool-label-coverage.test.ts
node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ1 | 아빠의 비공개 에이전트 실행, 넣은 CSV 와 지운 파일 | `McpFileSpaceReadToolTest` 로 찾기 결과 링크로 읽고, 지운 파일 링크로 읽는다 | CSV 글이 오고, 지운 파일은 `NOT_FOUND` | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ2 | 형식마다 파일, 엑셀과 그림 | 같은 테스트로 형식마다 읽는다 | 글 형식은 글, 엑셀과 그림은 글 없이 `UNSUPPORTED_FORMAT` 과 제목, 설명 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ3 | 120,000자 CSV, 따옴표 CSV | 첫 결과와 `next_offset` 으로 이어 읽기, 크기 셈 단위 테스트 | 결과를 Hermes 셈으로 잰 길이가 48,000자 이하이고 이어 붙이면 원문과 같다 | H2 통합 테스트, core 단위 테스트 | worker | 없음 | PR 전 |
| REQ4 | 그룹 공개 에이전트, 남의 파일, 맡긴 실행 | 같은 테스트 | 그룹 공개와 그 맡긴 실행은 `NOT_ALLOWED`, 남의 파일은 `NOT_FOUND`, 혼자 쓰는 에이전트에게 맡긴 실행은 글 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ5 | 읽기 도구 시작 줄이 있는 대화 | 감싸기 확인, `McpMemoryRememberToolTest`, `McpFollowUpDirectToolTest` 의 추가 사례 | 결과가 `<external-data>` 로 감싸이고, 기억에 바깥 글 표시, 할 일 상태는 그대로 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ6 | 실패 사례 | 같은 테스트 | 실패 결과에 status 와 까닭, 글 없음 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ7 | 가짜 Hermes, 넣은 가계부 | e2e 시나리오 `file-space-read-mcp.ts` 와 `McpToolCatalogTest` | 찾기 다음 읽기가 불리고 답에 가계부 값이 있다. 도구 설명에 쓰임 문장 | 가짜 Hermes e2e(CI) | worker | 없음 | PR 뒤 |
| REQ8 | toolset 조합마다 에이전트 | `WorkFolderNoticeTurnTest` | 혼자 쓰는 에이전트만 단락을 받고 켜짐과 꺼짐 문장이 다르며, 못 읽으면 없다 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ4 | 예약 작업, 먼저 살펴보기, 비서 제안, 하루 정리 실행 | `McpFileSpaceReadToolTest` 의 트리 사례 | 예약 작업과 먼저 살펴보기는 글, 비서 제안과 하루 정리는 거절 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ1, REQ6 | 서비스 주소가 붙은 링크, 꼴이 아닌 링크, 이어 읽기 사이에 지운 파일, 형식 표에 없는 옛 보관본 | `McpFileSpaceReadToolTest` | 붙은 링크는 글, 꼴이 아니면 `INVALID_LINK`, 지운 뒤는 `NOT_FOUND`, 옛 보관본은 `UNSUPPORTED_FORMAT` | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ2 | BOM, CP949 CSV, HTML | `VaultTextDecodingTest` 와 `McpFileSpaceReadToolTest` 의 CP949, HTML 사례 | 한글이 깨지지 않고 HTML 은 태그 없는 글 | core 단위, H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ8 | 맡긴 실행 | 설계대로 맡긴 실행 입력에는 단락이 없다. 파일 도구로 실제로 읽는지는 가짜 Hermes 가 실행 공간을 돌리지 못해 입력 단락 검사와 품질 묶음의 작업 폴더 문항으로 대신한다 | 단락 없음 | H2 통합 테스트 | worker | 없음 | PR 전 |
| REQ7, REQ8 | 운영 배포 | 품질 묶음 `file-space-read` 를 돌린다 | 묶음 문항 통과 | 운영 평가 사용자 | 코디네이터 | 배포 | PR 뒤 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/chat/artifact/domain/VaultTextDecoding.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/VaultFileTexts.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/dto/VaultFileText.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/filespace/application/McpFileSpaceRead.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/filespace/domain/ToolResultSize.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpFileSpaceCalls.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpToolCatalog.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpToolService.java` | 수정 (jsonFailure 공개) |
| `backend/core/src/main/java/com/bifos/assistant/mcp/filespace/application/McpFileSpaceSearch.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/agent/application/AgentToolService.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/agent/application/dto/AgentFileTools.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/WorkFolderNotice.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/turn/application/ChatTurnRunner.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/chat/artifact/domain/VaultTextDecodingTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/filespace/domain/ToolResultSizeTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpFileSpaceReadToolTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpMemoryRememberToolTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpFollowUpDirectToolTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/chat/WorkFolderNoticeTurnTest.java` | 신규 |
| `backend/core/src/main/resources/quality/bundles/file-space-read.json` | 신규 |
| `web/packages/shared/src/lib/tool-label.ts` | 수정 |
| `web/packages/shared/src/lib/tool-kind.ts` | 수정 |
| `web/test/unit/tool-kind.test.ts` | 수정 (필요하면) |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpMemoryToolTest.java` | 수정 (도구 목록) |
| `docs/features/agent/file-space-read/design.md` | 수정 (WorkFolderNotice 의 자리) |
| `test/e2e/scenarios/file-space-read-mcp.ts` | 신규 |
| `test/e2e/run.ts` | 수정 |
| `test/e2e/fake-hermes/run-routes.ts` | 수정 |
| `test/e2e/fake-hermes/scenario-fixtures.ts` | 수정 |
| `docs/features/platform/mcp/flow.md` | 수정 |
| `docs/features/agent/workspace/design.md` | 수정 |
| `docs/features/agent/file-space-read/README.md` | 수정 |
