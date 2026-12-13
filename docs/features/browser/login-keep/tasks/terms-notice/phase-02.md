# Phase 02. 브라우저 도구 결과의 site_terms 와 품질 묶음

**Execution profile**: standard

## 목표

비서가 `terms` 절이 있는 사이트를 열거나 읽으면 도구 결과에 `site_terms` 를 넣어, 대화에서는 비서가 첫 답에 안내하고 계속하겠다는 답을 기억에 남기게 한다. 품질 묶음 문항과 문서를 고친다.

**범위 외**: 답 끝 줄과 기록(phase-01).

## 컨텍스트

**요구사항**: REQ5

**근거 문서**: `docs/features/browser/login-keep/design.md` 의 "약관 안내", `docs/features/admin/agent-quality/design.md` 의 "묶음 파일"

- `mcp/application/McpBrowserTabTools.java` 의 `openPage` 성공 본문과 `readPage` 성공 본문이 `site_terms` 를 받는다. 넣는 판단은 새 `mcp/browser/application/BrowserSiteTerms.java` 가 한다.
- 사람이 없는 실행은 `SessionOwnerResolver.unattendedTree(caller.originExecution())` 로 정한다.
- 대화의 앞 답 확인은 `AnswerTexts` 에 최근 비서 답에 글이 있는지 묻는 메서드를 더해 한다(최근 답 100개까지).

## 의도 메모

- 지시 글은 `browser-image` 의 도구 글 원본(`browser-tools.json` 생성 원본)에 넣지 않는다. Control Plane 만 쓰는 글이라 `backend/core/src/main/resources/mcp/site-terms.json` 에 둔다.
- 한 실행에서 사이트마다 한 번은 프로세스 안 표(최근 1000건)로 센다. 재기동 뒤 한 번 더 넣을 수 있으나 해가 없다.
- 도구 결과 만들기가 실패해도 도구는 성공 결과를 그대로 돌려준다.

## 작업 항목

### 1. `BrowserSiteTerms`

`Optional<Map<String, Object>> forHost(McpCaller caller, String host)`. `terms` 절이 없으면 빈 값. 같은 실행과 사이트는 한 번. 사람이 연 대화에서 그 대화의 최근 답에 안내 문장이 있으면 빈 값. 결과는 `{"site", "notice", "instruction"}` 이고 사람 없는 실행은 `notice` 없이 `instruction` 만.

### 2. `McpBrowserTabTools` 연결과 지시 글 자원

`openPage` 의 성공 본문(`site` 다음)과 `readPage` 의 성공 본문(`site` 다음)에 `site_terms` 칸으로 넣는다. 지시 글은 `mcp/site-terms.json` 의 `attended`, `unattended` 두 키다. `BrowserSiteTerms.forHost` 가 실패를 삼켜 빈 값을 돌려준다.

### 3. 품질 묶음 `backend/core/src/main/resources/quality/bundles/login-keep.json`

쿠팡 첫 일에 안내 문장, 같은 대화 두 번째 쿠팡 일에 없음, "계속할게" 뒤 `memory_remember` 성공.

### 4. 문서

- `docs/features/browser/browser-playbook/README.md` 공용 파일 꼴에 `terms` 절 key 한 줄
- `docs/features/browser/login-keep/design.md` 개정 줄(방문 기록 출처, 지시 글 자리, 최근 답 범위), README 와 `flow.md` 의 PR2 상태

### 5. 테스트

- `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/BrowserSiteTermsTest.java`: 대화와 사람 없는 실행의 글, 한 실행 한 번, 앞 답에 문장이 있으면 빈 값, 절이 없으면 빈 값.
- `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpBrowserPageReadTest.java`: 약관 사이트를 읽으면 결과에 `site_terms` 가 있고 다른 사이트는 없다. 생성자를 쓰는 다른 테스트도 새 인자를 받는다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests '*BrowserSiteTermsTest' --tests '*McpBrowserPageReadTest' --tests '*McpBrowserActGrantTest' --tests '*PageReadSurrogateTest' --tests '*EvalBundlesTest' :app:test --tests '*Architecture*'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/mcp/browser/application/BrowserSiteTerms.java` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpBrowserTabTools.java` | 수정 |
| `backend/core/src/main/resources/mcp/site-terms.json` | 신규 |
| `backend/core/src/main/java/com/bifos/assistant/chat/conversation/application/AnswerTexts.java` | 수정 |
| `backend/core/src/main/resources/quality/bundles/login-keep.json` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/quality/application/EvalBundlesTest.java` | 수정 (마지막 차례 기대를 쓰는 묶음 목록) |
| `backend/core/src/test/java/com/bifos/assistant/mcp/browser/application/BrowserSiteTermsTest.java` | 신규 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpBrowserPageReadTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/mcp/application/McpBrowserActGrantTest.java` | 수정 (생성자 인자) |
| `backend/core/src/test/java/com/bifos/assistant/browser/application/PageReadSurrogateTest.java` | 수정 (생성자 인자) |
| `docs/features/browser/browser-playbook/README.md` | 수정 |
| `docs/features/browser/login-keep/design.md` | 수정 |
| `docs/features/browser/login-keep/README.md` | 수정 |
| `docs/features/browser/login-keep/flow.md` | 수정 |
