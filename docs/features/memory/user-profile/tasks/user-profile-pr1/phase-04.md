# Phase 04. 대화 도구와 기억 저장 기준

**Execution profile**: standard

## 목표

`user_profile_read`, `user_profile_update` 도구와 사람 turn 경계를 만들고, 비서가 프로필 칸을 기억으로 남기지 않게 한다.

**범위 외**: 하루 정리 지시(기억 저장 기준 PR2 뒤), 가림이 있는 기억의 고침(PR2).

## 컨텍스트

**요구사항**: REQ3, REQ8

**근거 문서**: `docs/features/memory/user-profile/design.md` 의 "대화로 바꾸기: 두 도구", "기억 저장 기준의 변경"

- 사람 turn 판정은 `McpCaptureJudge` 의 `UNATTENDED` 와 같은 기준이다
- 저장 지시 줄은 공통 지침 "# 기억" 절(그룹이 고치는 글)이 아니라 프로필 구역에 둬 꺼진 사용자는 옛 글을 받는다
- 비슷한 주제 검사는 `MemoryTopicSimilarity` 에 칸 설명 가상 후보를 더하고 `McpSimilarTopics` 가 `status=profile_field` 로 돌려보낸다

## 의도 메모

- `mcp/application` 은 패키지 클래스 상한(30)에 닿아 도구는 `mcp/userprofile/application` 에 둔다. `McpController` 는 파일 길이 상한(500줄) 안에서 처리 표에 두 줄만 더하고 인자 검사는 `McpUserProfileTools.accepts` 가 맡는다

## 작업 항목

### 1. 두 도구와 디스패치, 읽기 도구 목록, 실행 사건 가림

### 2. 저장 지시 줄과 도구 설명, 가상 후보, 고치기 경로 검사

### 3. 테스트와 문서

`McpUserProfileToolTest`, `McpProfileFieldSimilarityTest`, 도구 목록 기대값, 웹 도구 이름표(저장소 검사 `tool-label-coverage` 가 요구), `docs/features/memory/memory-capture-rules/design.md` 의 개정 줄.

## 검증

```bash
cd backend && ./gradlew :app:test --tests '*McpUserProfile*' --tests '*McpProfileField*' --tests '*McpMemoryTool*' --tests '*McpCallerInvariant*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/mcp/userprofile/application/McpUserProfileTools.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpToolCatalog.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpController.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpCaptureJudge.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/runtime/domain/WithheldToolContent.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpSimilarTopics.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpMemoryRemember.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpKnowledgeTools.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/memory/application/MemoryTopicSimilarity.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/usage/execution/application/ExecutionMemoryRefs.java` | 수정 |
| `web/packages/shared/src/lib/tool-label.ts` | 수정 (도구 이름표) |
| `web/packages/shared/src/lib/tool-kind.ts` | 수정 (도구 종류) |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpUserProfileToolTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpProfileFieldSimilarityTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpMemoryToolTest.java` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpCallerInvariantTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/McpContentDraftSnapshotsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpToolCatalogTest.java` | 수정 |
| `docs/features/memory/memory-capture-rules/design.md` | 수정 |
| `docs/features/memory/user-profile/design.md` | 수정 |
