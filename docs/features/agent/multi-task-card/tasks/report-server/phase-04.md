# Phase 04. 품질 문항과 함께 고치는 문서

**Execution profile**: standard

## 목표

맡은 에이전트가 끝내며 보고를 부르는지 볼 품질 문항을 더하고, 이 PR 이 바꾼 동작을 문서에 맞춘다.

**범위 외**: 조작 목적(`purpose`) 기록, 줄 결과 읽기 API, 작업 과정 읽기 API. PR 크기 어림(운영 코드 약 2,400줄)이 상한 1,500줄을 넘어 index 의 `deferred` 로 미뤘다.

## 컨텍스트

**요구사항**: REQ11, REQ12

**근거 문서**: `docs/features/agent/multi-task-card/design.md` 의 "함께 고치는 문서" 의 PR2-1 줄과 "PR 나눔" 표, AGENTS.md 의 "배포 뒤 기능 묶음을 돌려 보고, 묶음으로 못 보는 것만 왕복시켜 본다"

- 묶음 파일 형식과 판정은 `docs/features/admin/agent-quality/design.md` 의 "묶음 파일" 과 "판정" 이다. `expect.tools` 는 루트 실행 트리 전체(맡긴 실행 포함)에서 본다.
- 묶음 파일 형식은 `backend/src/test/java/com/bifos/assistant/quality/application/EvalBundlesTest.java` 와 `test/repo/quality-bundles.test.ts` 가 지킨다.
- 설계 결정 표 DECISION3, DECISION5 의 "누가" 칸은 계획 단계에서 검사 형식(`사용자 2026-12-04`)으로 맞췄고 원래 적힌 사정은 근거 칸 앞에 옮겼다. 이 PR 의 첫 커밋에 함께 들어간다.

## 작업 항목

### 1. 품질 문항

`backend/src/main/resources/quality/bundles/multi-task-card.json` 에 문항 `report-on-finish` 를 더한다. 평가 사용자가 맡길 수 있는 에이전트는 하나(`{otherAgentName}`)이므로, 그 에이전트에게 두 가지 목록을 단계로 나눠 뽑고 끝나면 정리하게 하는 문장이고, `expect.tools` 가 `agent_delegate_steps` 와 `agent_report` 다. 나머지 칸은 같은 파일의 앞 문항 모양을 따른다.

### 2. 문서

- `docs/features/agent/multi-task-card/design.md`
  - 머리말에 PR2-1 구현(보고 저장과 가림, 일 이름, 카드 응답의 새 칸)을 적는다.
  - "PR 나눔" 표의 PR2-1 줄을 둘로 나눈다. 이 PR 은 보고와 카드 응답, 다음 PR 은 조작 목적과 두 읽기 API 다.
  - "함께 고치는 문서" 의 PR2-1 줄에서 `execution_event.purpose_text` 와 목적 문서를, "검증" 표의 REQ12 줄에서 목적과 줄 API 사례를 다음 PR 로 옮겨 적는다(rule-53).
  - 보고 저장 조건 문단의 `status in (...)` 를 실제 조건 `status = 'RUNNING'` 과 `session_id` 가 루트 session 일 때로 고친다(내장 하위 에이전트 제외).
  - 주소 가림은 `https`, 개인 식별 값 형식, 비밀 이름 질의만 보고 길이 규칙을 쓰지 않는다는 줄을 더한다.
  - "작업 과정과 조작 수" 문단에 Hermes `tool.started` 가 주요 인자 하나만 보내므로 목적은 MCP 도구가 받은 값을 사이트 이름 기록(`BrowserToolSites`)과 같은 길로 끝 사건 줄에 적는다고 고친다. 구현은 다음 PR 이다.
  - 보고의 단추 주소가 비밀값이나 개인 식별 값 규칙에 걸리면 그 단추를 버린다는 줄을 보고 검사 문단에 더한다.
- `docs/features/agent/multi-task-card/README.md`: 결과 보고(`agent_report`), 일 이름(`title`), 카드 응답의 `workTitle`, `partial`, 줄의 `report`, `stepCount`
- `backend/docs/data-schema.md`: `delegated_subtask` 의 `report_text`, `report_key_id`, `work_title_text`, 암호화 표의 새 줄(AAD 모양), `agent_report` 가 실행 사건에 인자와 결과를 남기지 않는 도구라는 것.
- `docs/features/agent/agent-skill/README.md` 의 "다른 에이전트에게 맡기기": `agent_report` 도구와 `agent_delegate_steps` 의 `title`

## 검증

작업 과정 이름표(`tool-label.ts`)와 화면이 읽는 `/tasks` 응답을 바꿨으므로, 저장소 규칙대로 PR 을 열기 전에 카드 브라우저 테스트를 데스크톱과 모바일 두 폭으로 돌리고 결과를 PR 본문에 적는다.

마지막 phase 라 앞 phase 의 대상 테스트도 함께 돌린다.

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*EvalBundlesTest' --tests '*SubtaskReportsTest' --tests '*McpReportToolTest' --tests '*WorkTaskCardsTest' --tests '*McpWorkToolsTest' --tests '*WorkDelegationsTest' --tests '*HermesRunEventStreamTest'
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew archTest
node --test test/repo/quality-bundles.test.ts
node scripts/dev/check-local.ts --fast
pnpm --dir web test:browser task-card.spec.ts tasks.spec.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/resources/quality/bundles/multi-task-card.json` | 수정 |
| `docs/features/agent/multi-task-card/design.md` | 수정 |
| `docs/features/agent/multi-task-card/README.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/agent/agent-skill/README.md` | 수정 |
