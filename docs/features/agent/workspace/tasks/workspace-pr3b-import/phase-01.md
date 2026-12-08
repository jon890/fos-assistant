# Phase 01. 작업 폴더에서 내 파일로 가져오기 서버

**Execution profile**: standard

## 목표

요청자가 자기 작업 폴더의 파일 하나를 "내 파일" 에 넣는 `POST /api/v1/workspace/import` 를 만든다. REQ21 의 서버 쪽이다.

**범위 외**: 화면의 단추와 "작업 폴더에서 가져옴" 표시(PR3c).

## 컨텍스트

**요구사항**: REQ21

**근거 문서**: `docs/features/agent/workspace/spec.md`(REQ21, DECISION24, DECISION25, DECISION27), `docs/features/agent/workspace/design.md`("작업 폴더에서 가져오기(PR3b, PR3c)")

- 넣기는 `ArtifactVaultService.keep` 이 한다. 실행 공간 읽기는 `WorkspaceSandboxFiles.read`(같은 패키지 `workspace.application`)를 주인 키 `u<사용자 번호>` 로 부른다.
- `chat_artifact.conversation_id` 는 `NOT NULL` 이다. 가져온 행만 비운다.
- 보관 본문과 제목의 암호문 자리(`ArtifactVaultBodies.aad`, `ArtifactVaultMeta.aad`)는 대화 번호를 쓴다. 대화가 없으면 `workspace-import` 자리를 쓴다.
- `workspace` 는 층 순서에서 `chat` 위라 `chat.artifact` 를 쓸 수 있다(`TopLevelPackageOrder`).

## 의도 메모

- 너무 큰 파일은 새 오류 `WORKSPACE_IMPORT_TOO_LARGE`(413)로 나눈다. 화면이 크기 안내를 고르게 하려는 것이다. 받지 않는 형식은 기존 `ARTIFACT_VAULT_UNSUPPORTED` 다.
- `fromWorkspace` 는 `IMPORT_WORKSPACE` 행만 참이다. 넣기 도구가 실행 공간에서 넣은 `PUT_WORKSPACE` 는 대화가 있어 대화 자리를 그대로 보인다.
- 지운 가져온 파일의 지우기 이력은 남기지 않는다. 가져오기는 늘 사용자가 고른 것이라 다시 만든다(DECISION25).

## 작업 항목

### 1. 마이그레이션 `V20261206142803__chat_artifact_workspace_import.sql`

`conversation_id` 를 NULL 허용으로, `vault_origin` 주석에 `IMPORT_WORKSPACE` 를 더한다. 엔티티 `ChatArtifact.conversationId` 의 `nullable` 을 푼다.

### 2. 보관 서비스

- `VaultOrigin.IMPORT_WORKSPACE` 를 더하고 `StoredEnumNamesTest` 에 올린다.
- 새 `ArtifactVaultImports.importFromWorkspace(ownerUserId, path, bytes)` 와 `maxFileBytes()` 를 둔다. `ArtifactVaultService` 가 파일 길이 상한(500줄)에 닿아 따로 둔다. 지문은 대화 번호 없이 `/workspace/` 경로로 만든다.
- `ArtifactVaultFinder.one` 은 대화 번호가 null 인 행에서도 열린다(`List.of(null)` 을 쓰지 않는다).
- `ArtifactVaultTitles.unique` 는 대화가 없으면 그 사용자의 가져온 행 제목과 겹침을 본다(새 `ArtifactImportedVaults.findImportedVaultTitles`).
- 목록 행(`ArtifactVaultRow`)에 `vaultOrigin` 을 더하고 `ArtifactVaultEntry` 와 `VaultItemView` 에 `fromWorkspace` 를 더한다.

### 3. 작업 폴더 API

- `WorkspaceImportService` 가 경로를 검사하고 읽어 넣는다. `WorkspaceController` 에 `POST /import` 를 더한다.
- `EntryView.importable` 을 더한다. 파일이고 읽을 수 있고 `VaultFileType` 이 받는 확장자일 때만 참이다.
- 계약 `contracts/control-plane/agent.yaml`, `chat.yaml`, `common.yaml`, `openapi.yaml` 과 변경 조각 `contracts/changes/workspace-pr3b-import.minor.md`.

### 4. 테스트 `backend/app/src/test/java/com/bifos/assistant/workspace/presentation/WorkspaceImportTest.java`

## 검증

```bash
cd backend && ./gradlew :app:test --tests '*WorkspaceImportTest' --tests '*WorkspaceControllerTest' --tests '*McpFileSpaceSearchToolTest' --tests '*McpFileSpacePutToolTest' --tests '*StoredEnumNamesTest' --tests '*ArtifactVault*'
node scripts/dev/check-local.ts --fast
```

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ21 | 요청자 작업 폴더의 CSV | 가져오기 API 를 부르고 내 파일 목록과 본문, 작업 폴더를 본다 | 목록에 제목이 파일 이름이고 `fromWorkspace` 가 참인 줄이 있고 본문이 같다. 원본이 남는다. 다시 부르면 `already` 가 참이다 | H2 통합 테스트 `WorkspaceImportTest` | worker | 없음 | PR 전 |
| REQ21 | 스크립트 파일, 폴더, 링크, 25MiB 넘는 파일 | 각각 가져오기 API 를 부른다. 작업 폴더 목록을 본다 | 422, 404, 404, 413 이고 아무것도 들어가지 않는다. 목록의 `importable` 은 CSV 만 참이다 | H2 통합 테스트 `WorkspaceImportTest` | worker | 없음 | PR 전 |
| REQ21 | 다른 사용자의 작업 폴더 파일 | 요청자로 `../u<다른 번호>/` 경로와 같은 이름 경로를 부른다 | 다른 사용자의 파일은 들어가지 않는다 | H2 통합 테스트 `WorkspaceImportTest` | worker | 없음 | PR 전 |
| REQ21 | 가져온 행 | 내 파일 목록의 대화 필터와 낱말 찾기, `file_space_search`, 지우기와 다시 가져오기를 부른다 | 깨지지 않고, 지운 뒤 다시 가져오면 새 줄이다 | H2 통합 테스트 `WorkspaceImportTest` | worker | 없음 | PR 전 |

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/resources/db/migration/V20261206142803__chat_artifact_workspace_import.sql` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/artifact/` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/workspace/` | 수정 (신규 `WorkspaceImportService` 포함) |
| `backend/core/src/main/java/com/bifos/assistant/shared/error/ErrorCode.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/workspace/presentation/WorkspaceImportTest.java` | 신규 |
| `contracts/control-plane/` | 수정 |
| `contracts/changes/workspace-pr3b-import.minor.md` | 신규 |
| `docs/features/agent/workspace/design.md` | 수정 |
