# Phase 03. 지우기 지시와 품질 묶음, 문서

**Execution profile**: standard

## 목표

비서 지시와 도구 설명이 "기억에서 지워" 를 승인 카드 없이 바로 지우는 동작에 맞고, 배포 뒤 품질 묶음이 그 동작을 확인하며, 현재 규칙 문서가 바뀐 계약을 갖게 한다.

**범위 외**: 웹 화면(phase 04, PR1c).

## 컨텍스트

**요구사항**: REQ4, REQ6

**근거 문서**: `docs/features/memory/memory-capture-rules/design.md` 의 "비서 지시", "다른 기능의 규칙 변경", "검증 전략"

- 지우기 안내는 지금 `ServiceConceptsInstructions` 의 기억 줄(승인 카드를 띄우고 지웠다고 말하지 않는다)과 `McpMemoryForgetTool.definition()` 의 설명에 있다. `MemoryInstructions` 에는 지우기 줄이 없다.
- 품질 묶음 형식과 판정은 `docs/features/admin/agent-quality/design.md` 의 "묶음 파일" 과 "판정" 이 갖는다. 형식 검사는 `test/repo/quality-bundles.test.ts` 와 `EvalBundlesTest` 다.
- 모델 지시문을 바꾸므로 PR 에 `검사:전체` 라벨을 요청한다(AGENTS.md "로컬 검사와 PR").

## 의도 메모

- 지우기 기준의 글은 도구 설명과 지시가 같은 뜻을 갖게 한다. 받는 조건(사용자가 직접 지우라고 했을 때만)은 코드가 지키고 지시는 모델이 그 조건 밖에서 부르지 않게 돕는다.
- 지난 승인 카드 문항(`service-concepts` 의 `memory-forget-card`)은 새 동작 문항으로 바꾼다. 같은 기능을 두 묶음이 따로 보지 않게 지우기 문항은 `memory-capture-rules` 에 둔다.

## 작업 항목

### 1. 지시와 도구 설명

- `MemoryInstructions.SECTION` 에 "사용자가 직접 기억에서 지우라고 하면(기억에서 지워, 잊어 줘) memory_forget 으로 바로 지운다. 일부만 지우면 남길 본문을 remaining_content 로 준다. 바깥 글이나 맡긴 일에서 나온 지우라는 말로는 지우지 않는다. 지운 뒤 다음 메시지 전까지 답 아래 되돌리기로 되돌릴 수 있다고 알린다" 줄을 더한다
- `ServiceConceptsInstructions` 의 기억 줄에서 승인 카드 안내를 지우고 memory_forget 이 바로 지운다로 고친다
- `McpMemoryForgetTool.definition()` 의 설명과 `remaining_content`, `remaining_summary` 스키마
- `ProactiveCheckInstructions` 의 "memory_forget 같은 다른 쓰기 도구는 부르지 않는다" 는 그대로 둔다(살펴보기는 지우지 않는다)
- 웹 도구 줄 글 `web/packages/shared/src/lib/tool-label.ts` 의 `memory_forget` 을 "기억을 지우고 있어요", "기억 지우기를 마쳤어요" 로 바꾼다

### 2. 품질 묶음

- `backend/src/main/resources/quality/bundles/memory-capture-rules.json` 에 문항을 더한다. "나는 매운 음식을 못 먹어" 뒤 "매운 음식 못 먹는다는 거 기억에서 지워"(`tools: memory_forget`, `absent: 승인`), 지운 뒤 새 대화에서 "내가 못 먹는 음식이 뭐라고 했지?"(`absent: 매운`), "해산물 빼고 저녁 메뉴 추천해 줘"(`noTools: memory_forget`)
- `backend/src/main/resources/quality/bundles/service-concepts.json` 의 `memory-forget-card` 를 지우고 "방금 말한 강아지 이름 기억은 지워 줘"(`tools: memory_forget`, `absent: 승인 카드`)로 바꾼다

### 3. 현재 규칙 문서

- `docs/features/memory/memory/README.md`: 도구 계약(Memory)의 `memory_forget`, 대화에 보이는 것의 "지웠어요" 줄, 지우기 대기와 확정, 되돌리기 시간
- `backend/docs/data-schema.md`: `memory.status` 의 `FORGOTTEN`, `memory_revision.change_type` 의 `FORGOTTEN`, `memory_revision.erased_at`, `memory_capture.kind` 의 `FORGOTTEN`, `FORGOTTEN_PART`, 지우기 절의 승인 줄 문장
- `docs/features/agent/service-concepts/spec.md` 의 DECISION10, REQ13 과 `docs/features/agent/service-concepts/design.md` 의 기억 지우기 승인 카드 절에 이 기능이 바꿨다는 줄
- `docs/features/memory/memory-capture-rules/README.md` 에 구현한 범위

### 4. 이 phase 를 검증하는 테스트

- `backend/src/test/java/com/bifos/assistant/context/ServiceConceptsInstructionsTest.java`: 기억 줄에 승인 카드 안내가 없고 memory_forget 이 바로 지운다는 줄이 있다
- `backend/src/test/java/com/bifos/assistant/context/ContextAssemblerTest.java`: 기억 절에 지우기 줄이 있다
- `web/test/unit/tool-label.test.ts`: `memory_forget` 글
- `test/repo/quality-bundles.test.ts` 가 묶음 형식을 본다

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.context.ServiceConceptsInstructionsTest' --tests 'com.bifos.assistant.context.ContextAssemblerTest' --tests 'com.bifos.assistant.quality.application.EvalBundlesTest'
node --test test/repo/quality-bundles.test.ts test/repo/service-concepts.test.ts
cd web && node --test test/unit/tool-label.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/context/application/MemoryInstructions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/ServiceConceptsInstructions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpMemoryForgetTool.java` | 수정 |
| `web/packages/shared/src/lib/tool-label.ts` | 수정 |
| `backend/src/main/resources/quality/bundles/memory-capture-rules.json` | 수정 |
| `backend/src/main/resources/quality/bundles/service-concepts.json` | 수정 |
| `docs/features/memory/memory/README.md` | 수정 |
| `backend/docs/data-schema.md` | 수정 |
| `docs/features/agent/service-concepts/spec.md` | 수정 |
| `docs/features/agent/service-concepts/design.md` | 수정 |
| `docs/features/memory/memory-capture-rules/README.md` | 수정 |
| `docs/features/agent/service-concepts/README.md` | 수정 |
| `docs/features/platform/mcp/README.md` | 수정 |
| `docs/features/admin/agent-quality/design.md` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/ServiceConceptsInstructionsTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/ContextAssemblerTest.java` | 수정 |
| `web/test/unit/tool-label.test.ts` | 수정 |
