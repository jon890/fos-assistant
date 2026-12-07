# Phase 05. `agent_report` 의 단계 보고와 네이버 쇼핑 안내, 품질 문항, 문서

**Execution profile**: standard

## 목표

`agent_report` 가 보고의 `steps` 와 칸의 `stage`(단계 종류 코드)를 받아 저장하고 카드 응답으로 내며, 네이버 쇼핑 공용 playbook 에 단계 보고와 `pick` 안내 절을 마이그레이션으로 덧붙이고, 품질 묶음 `purchase-flow` 에 두 문항을 더하고, 설계의 "문서" 표 PR6 줄의 문서를 고친다.

**범위 외**: 웹(PR7), 다시 찾기와 `RETRY`, `facts`/`choices`(뒤 PR).

## 컨텍스트

- `steps` 와 `stage` 의 뜻은 `docs/features/agent/multi-task-card/design.md` 의 "단계 보기" 와 `docs/features/connectors/purchase-flow/design.md` 의 "구매 단계 계약" 표다. 종류 코드는 `find`, `pick`, `options`, `seller`, `checkout`, `review`, `approve`, `result` 이고 모르는 값은 저장하지 않는다.
- 보고는 `McpReportCalls` 가 인자를 `SubtaskReport` 로 읽고 `SubtaskReportRules` 가 검사하고 가려 저장하며, `SubtaskReportView.from` 이 카드 응답으로 옮긴다. 도구 정의는 `McpReportTool.definition()` 이다.
- playbook 시드 파일과 `V20261206142728__SeedServicePlaybooks` 는 고치지 않는다. 체크섬이 파일 내용을 세어 운영 기동이 멈춘다. 사용자 결정(2026-12-07): 새 마이그레이션 `V20261206142752__AppendPlaybookSections`(예약한 번호)로 네이버 쇼핑 공용 파일에 그 절이 없을 때만 덧붙이고 버전 기록(`memory_revision`)을 남긴다. 기록 방식은 `ServicePlaybookSeedTest` 가 쓰는 옛 본문 행 넣기와 `revision` 올리기를 따른다.
- 덧붙일 글은 `purchase-flow/design.md` 의 "작업 지식" 목록이다.

**요구사항**: REQ13, REQ14

**근거 문서**: `docs/features/connectors/purchase-flow/design.md`, `docs/features/agent/multi-task-card/design.md`, `docs/features/memory/task-knowledge/design.md`

## 의도 메모

- 단계 목록은 코드에 두지 않는다(스펙 DECISION40). 코드에는 종류 코드 목록만 둔다.
- 마이그레이션은 `{#purchase-steps}` 절이 이미 있으면 아무것도 하지 않아 관리자가 먼저 넣은 글을 덮지 않는다.

## 작업 항목

### 1. 보고의 `steps` 와 `stage`

`SubtaskReport` 에 `steps`, `Field` 에 `stage` 를 더하고, `SubtaskReportRules` 가 모르는 `stage` 를 null 로 바꾼다. `McpReportCalls`, `McpReportTool`(정의와 설명 문장), `SubtaskReportView` 를 함께 고친다. `contracts/control-plane/chat.yaml` 의 보고에 `steps`, 칸에 `stage` 를 더한다.

### 2. playbook 마이그레이션

`backend/core/src/main/java/db/migration/V20261206142752__AppendPlaybookSections.java` 에 둔다. 네이버 쇼핑 본 파일(`PlaybookFormat.documentKey("naver-shopping", PlaybookFormat.MAIN)`)이 있고 `{#purchase-steps}` 가 없으면 옛 본문을 `memory_revision` 에 넣고 절을 덧붙여 `revision` 을 올린다. 덧붙인 본문이 `PlaybookFormat` 검사를 통과하지 못하면(관리자가 고친 본문과 겹침) 덧붙이지 않고 로그를 남긴다. 운영 기동을 멈추지 않는다. 설계는 `compare` 와 `checkout` 절에 적으라고 했지만 시드 이후 관리자가 고친 본문의 절 사이에 끼우면 겹칠 수 있어 새 절 `## 구매 단계 보고 {#purchase-steps}` 로 덧붙이고, `design.md` 의 "작업 지식" 문장을 같은 커밋에서 고친다.

### 3. 품질 묶음

`purchase-flow.json` 에 "골라서 주문서까지"(담당이 `pick` 을 넣는다)와 "최저가 찾아 줘"(후보가 여럿이면 `pick` 없이 카드를 띄운다) 두 문항을 더한다. 판정 모양은 같은 파일의 기존 문항을 따른다.

### 4. 문서

설계의 "문서" 표 PR6 줄 가운데 이 PR 이 바꾼 것을 고친다: `contracts/README.md` 가 가리키는 계약, `backend/docs/data-schema.md` 의 `product_offer`(`choice` 의 `by`, 상태 전이), `docs/features/connectors/naver-shopping/README.md` 의 상품 고르기, `docs/features/agent/agent-skill/flow.md` 의 `agent_report` `steps`, `docs/features/connectors/purchase-flow/README.md` 의 상태 줄과 진행, 플러그인 선언 문서(`connectors/naver-shopping` 의 README 나 선언 설명 문서)의 `prepare_offer` 입력 `pick`, `design.md` 의 "작업 지식" 문장. 뒤 PR 에 남은 것(`RETRIED`, `retried_at`, `RETRY`, `facts`/`choices`)은 적지 않는다.

### 5. 테스트

`SubtaskReportRulesTest`, `McpReportToolTest` 에 `steps` 와 `stage` 사례, `AppendPlaybookSectionsTest`(신규)에 덧붙이기, 이미 있으면 그대로, 기록 행, 검사를 통과하지 못하는 본문이면 건너뜀 사례를 더한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew :core:test --tests 'com.bifos.assistant.orchestration.domain.SubtaskReportRulesTest' --tests 'com.bifos.assistant.memory.taskknowledge.application.AppendPlaybookSectionsTest' --tests 'com.bifos.assistant.memory.taskknowledge.application.ServicePlaybookSeedTest' :app:test --tests 'com.bifos.assistant.mcp.McpReportToolTest' --tests 'com.bifos.assistant.connector.approval.application.SubtaskProductOffersTest' --tests 'com.bifos.assistant.connector.handoff.WorkTaskCardsTest'
node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/core/src/main/java/com/bifos/assistant/orchestration/domain/SubtaskReport.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/orchestration/domain/SubtaskReportRules.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/presentation/McpReportCalls.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/mcp/application/McpReportTool.java` | 수정 |
| `backend/core/src/main/java/com/bifos/assistant/connector/handoff/application/dto/SubtaskReportView.java` | 수정 |
| `backend/core/src/main/java/db/migration/V20261206142752__AppendPlaybookSections.java` | 신규 |
| `backend/core/src/main/resources/playbooks/naver-shopping-append-20261206142752/PLAYBOOK.md` | 신규 (덧붙일 절. 사이트 이름을 코드에 두지 않는다, rule-65) |
| `backend/core/src/main/resources/quality/bundles/purchase-flow.json` | 수정 |
| `contracts/control-plane/chat.yaml` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/connectors/purchase-flow/README.md` | 수정 |
| `docs/features/connectors/naver-shopping/README.md` | 수정 |
| `docs/features/agent/agent-skill/flow.md` | 수정 |
| `docs/features/connectors/purchase-flow/design.md` | 수정 |
| `docs/features/connectors/connector-policy/README.md` | 수정 (offer_tool 의 pick) |
| `contracts/changes/purchase-pr6-server.major.md` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/orchestration/domain/SubtaskReportRulesTest.java` | 수정 |
| `backend/core/src/test/java/com/bifos/assistant/memory/taskknowledge/application/AppendPlaybookSectionsTest.java` | 신규 |
| `backend/app/src/test/java/com/bifos/assistant/mcp/McpReportToolTest.java` | 수정 |
