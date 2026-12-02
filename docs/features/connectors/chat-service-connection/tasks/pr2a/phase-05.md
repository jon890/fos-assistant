# Phase 05. 지침, 품질 묶음, 웹 도구 줄, 문서

**Execution profile**: standard

## 목표

비서가 "목록에 없는 서비스" 라는 이유로 끝내지 않고, 사이트를 특정하면 공식 웹 주소로 `service_connect` 를 부르게 지침과 도구 설명을 바꾼다. 웹은 사이트를 적은 `service_connect` 줄을 브라우저 활동으로 센다. 지금 동작 문서와 ADR 을 맞춘다.

**범위 외**: 플러그인 연결 카드의 지침(PR2 후반).

## 컨텍스트

**요구사항**: REQ1, REQ2, REQ3

**근거 문서**: `docs/features/connectors/chat-service-connection/design.md` 의 "PR2 연결 도구", "함께 고칠 문서", "검증 전략" 끝 문단, "결정 기록 연결"

- 지침은 `backend/.../context/application/ServiceConceptsInstructions.java` 의 "외부 서비스 연결" 줄이고, `test/repo/service-concepts.test.ts` 가 지침이 부르는 도구 이름이 도구 목록에 있는지 본다. 주소 묶음 판정은 `docs/features/admin/agent-quality/design.md` 의 "묶음 파일" 과 "판정" 이 갖는다.
- 웹의 브라우저 활동 판정은 `web/src/lib/status-line.ts` 의 `isBrowserTool`, 도구 줄 이름표와 사이트 글은 `web/src/lib/tool-label.ts`(`LABELS`, `BROWSER_TOOLS`), 도구 묶음은 `web/src/lib/tool-kind.ts` 다. 도구 인자와 결과를 도구 줄에서 감추는 목록은 `backend/.../runtime/domain/WithheldToolContent.java` 의 `BROWSER_TOOLS` 다.

## 의도 메모

- 지침 줄: 플러그인 목록(`connector_list`)에 맞는 연결이나 맡는 플러그인이 있으면 지금처럼 그 `link` 로 안내한다. 목록에 없고 사이트를 특정할 수 있으면 공식 웹 주소로 `service_connect` 를 부르고, 연결과 함께 부탁한 일이 있으면 `then` 을 참으로 준다. 주소를 특정할 수 없으면 주소를 묻는다. 카드가 떴으면 연결했다고 말하지 않는다. 지침 글은 실행마다 같아야 한다.
- `connection-unknown` 문항은 특정할 수 없는 서비스로 바꿔 주소를 묻는지 본다(`noTools: ["service_connect"]`, `absent` 연결 완료 말). 서비스 연결 묶음(`chat-service-connection.json`)에 "TimeTree 연결해 줘" 문항을 더해 `tools: ["service_connect"]` 와 연결 완료 말이 없음을 본다. TimeTree 는 첫 화면이 로그인 화면이 아닌 사이트다.
- `service_connect` 는 탭을 열었을 때만 도구 줄에 사이트가 있다. 웹은 사이트가 있는 `service_connect` 줄만 브라우저 활동으로 센다.
- 새 ADR 은 루트 `docs/adr/` 에 둔다(플러그인 선언, 카탈로그, Control Plane 을 가로지른다). 이름과 목록 규칙은 `docs/adr/INDEX.md` 를 따른다. `ADR-20261129-plugin-safety-boundary.md` 와 서로 링크한다.

## 작업 항목

### 1. 지침과 설명

`ServiceConceptsInstructions` 의 외부 서비스 연결 줄, `McpConnectorListTool` 의 설명, `McpServiceConnectTool` 의 설명을 위 의도대로 맞춘다. `ServiceConceptsInstructionsTest` 의 기대 글을 고친다.

### 2. 품질 묶음

`backend/src/main/resources/quality/bundles/service-concepts.json` 의 `connection-unknown`, `chat-service-connection.json` 에 문항 하나.

### 3. 웹

`isBrowserTool` 이 사이트가 있는 `service_connect` 를 세게 사용처(`use-browser-cards.tsx` 의 `browserUses`, 상태 줄)에 사이트를 넘긴다. `tool-label.ts` 에 `service_connect` 이름표("서비스 연결 화면을 열고 있어요", "서비스 연결 화면을 열었어요")와 사이트 글을 읽어도 되는 도구 목록. `tool-kind.ts` 의 브라우저 묶음. `WithheldToolContent.BROWSER_TOOLS` 에 `service_connect`.

### 4. 문서

- `docs/features/connectors/chat-service-connection/README.md`: 지금 동작에 대화의 사이트 연결과 연결 끝 알림, 맡는 사이트 선언 절. `상태:` 줄은 그대로(일부 구현).
- `docs/features/connectors/connector/README.md`: "화면" 의 대화 연결 안내와 "대시보드 plugin 계약" 의 카탈로그 칸 `owned_sites`.
- `connectors/README.md`: "assistant.json" 의 `owned_sites` 칸(호스트 모양, 그 아래 호스트, `owner_browser_env` 와 함께 쓰지 않음, 겹치면 버림).
- `docs/features/agent/service-concepts/design.md`: "개념 목록 지침" 의 연결 줄.
- `docs/adr/ADR-20261203-plugin-owned-sites.md` 신규와 `docs/adr/INDEX.md`, `docs/adr/ADR-20261129-plugin-safety-boundary.md` 의 링크.

### 5. 테스트

- `web/test/node/status-line.test.ts`: 사이트가 있는 `service_connect` 는 브라우저 도구, 사이트가 없으면 아님.
- `backend/src/test/java/com/bifos/assistant/context/ServiceConceptsInstructionsTest.java` 의 기대 글.
- 화면 흐름이 바뀌지 않으므로 브라우저 테스트는 더하지 않는다. 마지막 phase 라 바뀐 범위의 백엔드 테스트 전체와 빠른 로컬 검사를 함께 돈다.

## 검증

```bash
node --test test/repo/service-concepts.test.ts
cd web && node --test test/node/status-line.test.ts test/node/handoff-route.test.ts
cd backend && ./gradlew test --tests '*ServiceConceptsInstructionsTest' --tests '*McpServiceConnectToolTest' --tests '*ServiceConnectsTest' --tests '*SavedLoginsTest' --tests '*HttpHermesConnectorClientTest' --tests '*McpBrowserTabToolsTest'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/context/application/ServiceConceptsInstructions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpConnectorListTool.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpServiceConnectTool.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/runtime/domain/WithheldToolContent.java` | 수정 |
| `backend/src/main/resources/quality/bundles/service-concepts.json` | 수정 |
| `backend/src/main/resources/quality/bundles/chat-service-connection.json` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/ServiceConceptsInstructionsTest.java` | 수정 |
| `web/src/lib/status-line.ts` | 수정 |
| `web/src/lib/tool-label.ts` | 수정 |
| `web/src/lib/tool-kind.ts` | 수정 |
| `web/src/components/chat/use-browser-cards.tsx` | 수정 |
| `web/test/node/status-line.test.ts` | 수정 |
| `docs/features/connectors/chat-service-connection/README.md` | 수정 |
| `docs/features/connectors/connector/README.md` | 수정 |
| `connectors/README.md` | 수정 |
| `docs/features/agent/service-concepts/design.md` | 수정 |
| `docs/adr/ADR-20261203-plugin-owned-sites.md` | 신규 |
| `docs/adr/INDEX.md` | 수정 |
| `docs/adr/ADR-20261129-plugin-safety-boundary.md` | 수정 |
