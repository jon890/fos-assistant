# Phase 01. file_space_search 도구와 통합 테스트

**Execution profile**: standard

## 목표

에이전트가 요청자의 내 파일을 낱말, 종류, 기간으로 찾아 링크를 받는 MCP 도구를 만든다.

**범위 외**: 작업 폴더에서 가져오기(REQ21), 화면 변경, 실행 입력의 파일 공간 단락.

## 컨텍스트

**요구사항**: REQ19, REQ20

**근거 문서**: `docs/features/agent/workspace/spec.md`, `docs/features/agent/workspace/design.md` 의 "PR3: 찾기 도구와 작업 폴더에서 가져오기"

- 넣기 도구 `McpFileSpaceTools`, `McpFileSpaceCalls` 가 같은 모양을 갖는다. 컨트롤러 분기는 `McpController` 의 `FILE_SPACE_PUT` 줄을 따른다
- 찾기는 `ArtifactVaultFinder.page` 를 그대로 쓴다. 본문을 읽지 않는 projection 이라 부수 효과가 없다
- 결과 감싸기와 인자 날짜 파싱은 `McpWorkTreeTools` 를 따른다. 날의 시간대는 `ServiceTimeProperties.zone()`
- 쓸 수 있는 에이전트는 `Agent.acceptsAttachmentsFrom(userId)` 다

## 의도 메모

- cursor 는 두지 않는다(설계 DECISION19). 출처 판정 내부 도구에 넣지 않는다(DECISION21)

## 작업 항목

### 1. `ArtifactVaultQuery` 에 넣은 시각 범위

`since`(포함), `until`(제외) 두 `Instant` 칸을 더하고 기존 5인자 생성자를 남긴다. `ArtifactVaultFinder.page` 가 `row.getCreatedAt()` 으로 필터링한다.

### 2. 새 `McpFileSpaceSearch` 와 정적 정의

`NAME = "file_space_search"`. 넣기의 `INVALID_CONTEXT`(대화 없는 실행 거절)는 따르지 않는다. 지운 에이전트도 거절한다. 제목 없는 이름은 `web/src/lib/my-files.ts` 의 `displayName` 규칙이다. `kind` 는 소문자, `savedOn` 은 `YYYY-MM-DD`. origin 실행의 에이전트 판정, `NOT_ALLOWED` 실패, 20개와 `more`, 파일마다 `title`(없으면 표시 이름), `description`, `kind`, `savedOn`, `conversation`, `link`. 결과는 `ExternalData.wrap`.

### 3. `McpFileSpaceCalls.search`, `McpController`, `McpToolCatalog`

인자 `query`, `kind`, `from`, `to` 검사. 컨트롤러 분기와 `CHECK_TREE_TOOLS`. `McpController` 는 파일 길이 상한(500줄)에 닿아 있으므로 새 줄을 만들지 않고 `FILE_SPACE_PUT` 분기 줄과 `CHECK_TREE_TOOLS` 의 기존 줄에 더한다. 목록에 정의와 `ENGLISH_LEADS`(80자 이하). `McpMemoryToolTest` 의 도구 목록도 고친다.

### 4. 테스트

`backend/app/src/test/java/com/bifos/assistant/mcp/McpFileSpaceSearchToolTest.java`: 낱말, 종류, 기간, 빈 결과, 본문 없음, 링크, 제목 없는 이름, 그룹 공개 에이전트 거절, 다른 사용자 파일 없음. `McpToolCatalogTest` 의 목록 순서. 제목 없는 이름은 `McpFileSpaceSearchTest` 단위 테스트, 기간 경계와 대화 없는 실행, 지운 에이전트, 인자 오류는 통합 테스트.

## 인수 검증 계획

| 요구사항 | 준비 조건 | 실행 절차 | 기대 결과 | 실행 환경 | 실행 담당 | 선행 조건 | 시점 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| REQ19 | 요청자가 주인인 비공개 에이전트, 제목에 고양이가 든 그림과 다른 파일 | 서명한 `/mcp` 호출로 `file_space_search` 를 query 고양이로 부른다 | 그 그림만 나오고 링크가 `/files?item=<번호>` 이며 결과에 본문이 없다 | H2 통합 테스트 `McpFileSpaceSearchToolTest` | worker | 없음 | PR 전 |
| REQ20 | 그룹 공개 에이전트, 다른 사용자의 같은 제목 파일 | 같은 호출을 그룹 공개 에이전트의 실행으로 부른다. 비공개 에이전트에서도 다른 사용자 파일이 나오는지 본다 | `NOT_ALLOWED` 실패와 빈 결과, 다른 사용자 파일은 어느 결과에도 없다 | H2 통합 테스트 `McpFileSpaceSearchToolTest` | worker | 없음 | PR 전 |
| REQ19 | 링크로 들어온 내 파일 | 이미 있는 `web/test/browser/my-files.spec.ts` 의 링크로 들어오기 테스트 | 종류에 맞는 탭과 그 파일이 열린다 | 브라우저 테스트(CI 정기 실행) | worker | 없음 | PR 전 |
| REQ19, REQ20 | 배포된 운영 | 품질 묶음 `workspace` 를 돌린다(찾아 링크 붙이기, 없는 파일은 없다고 답하기) | 두 문항 통과 | 운영 품질 화면 | 코디네이터 | 배포 | PR 뒤 |

## 검증

```bash
cd backend && ./gradlew test --tests '*McpFileSpaceSearchToolTest' --tests '*McpFileSpaceSearchTest' --tests '*McpToolCatalogTest' --tests '*McpMemoryToolTest' --tests '*ArtifactVaultListTest'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/dto/ArtifactVaultQuery.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/chat/artifact/application/ArtifactVaultFinder.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpFileSpaceSearch.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpFileSpaceSearchTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpMemoryToolTest.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpFileSpaceCalls.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpToolCatalog.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpFileSpaceSearchToolTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 |
