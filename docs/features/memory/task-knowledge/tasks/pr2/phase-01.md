# Phase 01. 네이버 쇼핑 작업 지식과 실패 복구

**Execution profile**: standard

## 목표

비서가 네이버 쇼핑 요령을 필요한 절만 읽고, 전용 도구가 막히면 같은 일을 화면에서 안전하게 이어 간다.

**범위 외**: 작업 지식 남기기, 개인과 공용 항목, 다른 사이트의 playbook.

## 컨텍스트

**요구사항**: REQ1, REQ5, REQ8

**근거 문서**: `docs/features/memory/task-knowledge/spec.md`, `docs/features/memory/task-knowledge/design.md`

네이버 쇼핑 바인딩은 Control Plane MCP 가 있는 profile 에 플러그인 MCP 를 더한다. 대시보드의 플러그인 연결과 profile 생성 테스트에서 두 설정이 함께 유지되는 경로를 확인한다.

## 의도 메모

- playbook 본문은 MCP 응답에만 넣는다. 실행 지침에는 사이트 목록과 읽는 법을 넣는다.
- 도구가 실제로 다룬 사이트를 기록한다. 모델이 읽기 도구에 준 사이트 이름으로 방문을 기록하지 않는다.
- 금액과 주문서 검증은 기존 구매 흐름에 맡긴다. 안전 경계에 걸리면 화면으로 이어 가지 않는다.

## 작업 항목

### 1. 저장소 playbook 과 읽기 도구

파일의 앞머리와 절을 기동 때 검사하고 버전을 계산한다. 서명된 MCP 호출에 절 목록이나 절 본문을 내고 읽은 절의 참조를 실행에 기록한다. 화면 도구와 플러그인에서 실제 방문을 기록한다. 공통 지침과 작업 과정에 읽을 수 있는 사이트와 읽은 절을 각각 보인다.

### 2. 화면으로 이어 가기

네이버 쇼핑 스킬의 절차를 playbook 에 옮긴다. Control Plane 과 대시보드에서 복구 어휘를 받아들이고, 플러그인은 단계와 화면 폭만 전달한다. 상품 카드에서 시작한 준비가 실패하면 새 turn 에 원인을 전한다. 보안 거절과 금액 변경이 우회로 이어지지 않는 것을 확인한다. 품질 묶음과 실제 계정 확인 절차를 추가한다.

## 검증

```bash
cd backend && orch slot heavy -- ./gradlew test --tests '*RepoPlaybooksTest' --tests '*McpMemoryToolTest' --tests '*ExecutionContextSourceTest' --tests '*SharedInstruction*' --tests '*FinancialPrepareReplyTest' --tests '*HttpHermesConnectorGuardHttpTest' --tests '*TaskOutcome*'
cd connectors/naver-shopping && bun test
node scripts/checks/run-hermes-python-tests.ts test_fos_ctx.py test_connector_manifest.py test_connector_guard_transport.py test_connector_execute.py
orch slot heavy -- pnpm --dir web test:browser activity-panel.spec.ts admin-shared-instructions.spec.ts admin-quality.spec.ts
node --test test/repo/doc-files.test.ts
orch slot heavy -- node scripts/dev/check-local.ts --fast
```

## 변경 파일

| 파일 | 변경 |
| --- | --- |
| `AGENTS.md` | 수정 |
| `backend/src/main/resources/playbooks/**/*` | 신규/수정 |
| `backend/src/main/resources/quality/bundles/task-knowledge.json` | 신규 |
| `backend/src/main/java/com/bifos/assistant/memory/taskknowledge/**/*` | 신규/수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/**/*` | 신규/수정 |
| `backend/src/main/java/com/bifos/assistant/usage/**/*` | 신규/수정 |
| `backend/src/main/java/com/bifos/assistant/context/**/*` | 신규/수정 |
| `backend/src/main/java/com/bifos/assistant/connector/**/*` | 신규/수정 |
| `backend/src/main/java/com/bifos/assistant/hermes/**/*` | 신규/수정 |
| `backend/src/main/java/com/bifos/assistant/chat/**/*` | 신규/수정 |
| `backend/src/main/java/com/bifos/assistant/quality/**/*` | 신규/수정 |
| `backend/src/main/java/com/bifos/assistant/admin/**/*` | 신규/수정 |
| `backend/src/main/java/com/bifos/assistant/runtime/**/*` | 신규/수정 |
| `backend/src/test/java/com/bifos/assistant/**/*` | 신규/수정 |
| `hermes/plugins/**/*` | 신규/수정 |
| `hermes/tests/**/*` | 신규/수정 |
| `connectors/naver-shopping/**/*` | 신규/수정 |
| `test/repo/doc-files.test.ts` | 수정 |
| `test/repo/connector-neutral.test.ts` | 수정 |
| `web/src/**/*` | 신규/수정 |
| `web/test/**/*` | 신규/수정 |
| `docs/features/**/*` | 신규/수정 |
| `backend/docs/data-schema.md` | 수정 |
