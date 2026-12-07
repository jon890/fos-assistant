# Phase 03. 읽기와 쓰기 도구, 화면 도구의 방문 줄, 지침과 도구 설명 정리, 안내 글의 횟수

**Execution profile**: standard

## 목표

비서가 화면 도구를 쓰기 전에 공통 요령을 한 번에 읽게 하고, 같은 요령이 모델 입력의 다른 자리에 남지 않게 한다.

**범위 외**: 읽은 비율 판정(phase 04).

## 컨텍스트

**요구사항**: REQ2, REQ3, REQ4, REQ5, REQ6

**근거 문서**: `docs/features/browser/browser-playbook/design.md` 의 "읽기 도구", "지침 한 줄과 따르는 순서", "공통 지침 기본값에서 빼는 줄", "도구 설명에서 빼는 요령", "고침 제안"

- 읽기는 `backend/core/src/main/java/com/bifos/assistant/mcp/taskknowledge/application/McpTaskKnowledgeRead.java`, 쓰기 설명은 `McpTaskKnowledgeWrites.java` 다.
- 화면 도구는 `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` 와 `McpBrowserTabDefinitions.java` 다. 방문 줄은 `TaskKnowledgeTrail` 이 남긴다.
- 지침은 `backend/core/src/main/java/com/bifos/assistant/context/application/SharedInstructions.java`, `TaskKnowledgeInstructions.java`, `AnswerFormatInstructions.java`, `InstructionSections.java` 다.
- 서버 우회 안내는 `ConnectorActionResultSource`, 플러그인 우회 안내는 `connectors/naver-shopping/src/errors.ts` 다.

## 의도 메모

- 화면 도구 이름 목록은 `mcp.domain` 의 공개 상수 하나로 두고 phase 04 의 판정이 같은 상수를 읽는다.
- 실패 결과의 "다음 방법:" 줄과 `BrowserToolNotices` 의 안전 문장은 그대로 둔다.

## 작업 항목

### 1. 읽기와 쓰기

`site` 가 `browser` 면 개인 공통 요령(`browser--` key) 다음 공용 본문 전체를 내고 `#all` 참조를 `INLINE` 으로 남긴다. 두 도구 설명에 `browser` 쓰임을 더한다.

### 2. 방문 줄

화면 도구(탭 열기, 화면 읽기, 화면 사진, 누르기, 화면 조작)가 성공하면 같은 실행에 `TASK_SITE_VISIT` 줄을 `browser` 로 한 번 남긴다.

### 3. 지침과 설명

고정 줄 세 줄을 "# 작업 지식" 절의 코드가 붙이는 자리에 두고, 공용 playbook 사이트 목록에서 공통 항목을 뺀다. 기본값의 브라우저 요령과 "3번까지" 를 빼고, 도구 설명과 누르기 성공 글에서 화면 요령 문장을 뺀다. 짝 묶음에 `browser-playbook` 을 더한다.

### 4. 안내 글

서버와 네이버 쇼핑 플러그인 우회 안내에서 횟수를 뺀다. 플러그인 버전과 `CHANGELOG.md` 를 올린다.

### 5. 이 phase 를 검증하는 `backend/app/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java` 와 `backend/core/src/test/java/com/bifos/assistant/context/application/SharedInstructionsComposeTest.java`

읽기 도구(본문 전체, `#all` 참조, 개인 공통 요령 순서), 방문 줄과 제안 조건, 지침 조립(고친 그룹에도 고정 줄, 사이트 목록에 `browser` 없음, 기본값에 뺀 문장 없음), 도구 설명(뺀 문장 없음, 안전 문장 있음), 플러그인 안내 글에 횟수 없음.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*TaskKnowledge*' --tests '*SharedInstructions*' --tests '*McpBrowser*' :app:test --tests '*TaskKnowledge*' --tests '*SharedInstruction*'
cd connectors/naver-shopping && bun test
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/mcp/taskknowledge/application/McpTaskKnowledgeRead.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/taskknowledge/application/McpTaskKnowledgeWrites.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabDefinitions.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/context/application/SharedInstructions.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/context/application/TaskKnowledgeInstructions.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/context/application/AnswerFormatInstructions.java` | 수정 |
| `connectors/naver-shopping/src/errors.ts` | 수정 |
| `connectors/naver-shopping/CHANGELOG.md` | 수정 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpBrowserTabToolsTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/context/application/SharedInstructionsComposeTest.java` | 수정 |
| `connectors/naver-shopping/tests/human-hold.test.ts` | 수정 |
