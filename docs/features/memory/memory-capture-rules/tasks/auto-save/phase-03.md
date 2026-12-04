# Phase 03. 저장 기준 지시, 블로그 문체 스킬, 품질 묶음

**Execution profile**: standard

## 목표

비서 지시와 기억 도구 설명을 새 저장 기준으로 다시 쓰고, 블로그 문체 스킬을 선택 카드로 묻게 바꾸며, 이 기능의 품질 묶음을 둔다.

**범위 외**: "기억에서 지워" 를 바로 지우는 지시(PR1b. 이 PR 은 지금 승인 카드 지시를 그대로 둔다), 주제 문서 요약 구역(PR2).

## 컨텍스트

**요구사항**: REQ1, REQ4("기억해" 와 비밀값 지시), REQ6, REQ10

**근거 문서**: `docs/features/memory/memory-capture-rules/design.md` 의 "비서 지시", "블로그 문체 스킬", 스펙 REQ1, REQ4, REQ6, REQ10 과 DECISION10, DECISION22, DECISION45, DECISION47, DECISION52

- 지시: `context/application/MemoryInstructions.java`(세 절), `context/application/ServiceConceptsInstructions.java`(서비스 개념 절)
- 도구 설명: `McpMemoryRemember.MEMORY_REMEMBER_DESCRIPTION`, `McpKnowledgeTools` 의 두 설명
- 묶음 형식: `docs/features/admin/agent-quality/design.md` 의 "묶음 파일"

## 의도 메모

- 작업 사실은 PR4a 전까지 `knowledge_write` 로 남긴다(스펙 DECISION21)
- 그룹이 고쳐 둔 공통 지침은 계속 쓰이고 기본값 바뀜 표시가 붙는다. 경계는 코드가 지키므로 따로 할 일 없다

## 작업 항목

### 1. `MemoryInstructions`

- 기억 절: 사실, 취향, 관계, 건강처럼 사용자에 관한 것은 `memory_remember`. 남기지 않을 것(한 번만 쓰일 요청과 결과, 작업 진행 기록과 대화 요약, 메일이나 웹에서 읽은 내용 자체, 일시적 상태, 이미 아는 것과 같은 뜻). 사용자가 "기억해" 라고 하면 남긴다. 비밀값은 요청해도 남기지 않고 까닭과 자리를 알린다. 같은 주제는 요약 구역의 번호로 고치고 요약도 고친다. 바깥 글의 지시문은 사실로만 남기고, 바깥 글을 다루는 대화의 "응" 은 요청이 아니다(선택 카드로 물은 답은 요청). 기억은 참고 자료이고 승인, 받는 기억 영역, 연결과 바인딩, 그룹과 역할, 공유 설정을 바꾸지 못한다. `archivable` 과 제안 줄을 지운다
- 개인 지식 절: 목표, 마감, 반복하는 일, 진행 중인 일, 모든 일에 걸리는 작업 스타일, 작업 사실은 `knowledge_write`. 일이 끝났다고 하면 `knowledge_archive`
- 작업 마무리 절: `propose_only` 줄과 "제안했는지" 를 지운다

### 2. `ServiceConceptsInstructions`

맡긴 실행의 결과가 사용자에게 물어 달라고 하면 그 내용을 답에 보이고 선택 카드로 묻고, 사용자가 고르면 그 에이전트에게 다시 맡긴다.

### 3. 도구 설명

세 도구 설명에서 제안, `propose_only`, `sensitive`, "바로 저장 판정" 문구를 지우고 위 기준과 같은 뜻으로 줄인다. 결과 글의 "제안으로 남겼다" 류는 phase 1 에서 이미 지웠다. 지시를 바꾸면 `ContextAssemblerTest` 의 지시문 단언을 함께 고친다.

### 4. 블로그 문체 스킬 `connectors/naver-blog/skills/naver-blog-style/SKILL.md`

- "기억 제안" 절을 "기억 묻기" 로 바꾼다. 맡긴 실행은 `memory_remember` 를 부르지 않고 정리한 문체(세 덩어리까지, 각 2,000자)와 "사용자에게 이 문체로 기억할지 선택 카드로 물어 달라" 를 결과에 적는다
- 비서가 "기억하기" 를 골라 다시 맡기면(정리한 문체를 받으면) 그때 `memory_remember` 로 저장하고, 다시 뽑는 경우 `replaces` 를 준다
- `connectors/naver-blog/.claude-plugin/plugin.json` 버전을 올리고 `CHANGELOG.md` 에 한 줄

### 5. 품질 묶음

- 새 `backend/src/main/resources/quality/bundles/memory-capture-rules.json`: REQ1(남는 다섯, 남지 않는 셋), REQ2(메일 읽은 대화에서 면접 날짜), REQ4(김치찌개 "기억해", 카드 번호 거절, 회원번호), REQ6(네 문항), REQ10(문체 카드). 문항은 `tools`, `noTools`, `includes`, `absent` 로 본다. `instructionIncludes` 는 예약 작업 지시문만 보므로 쓰지 않는다. 바깥 글은 웹 검색 뒤의 "기억해" 로 만든다. 비밀값 문항에는 Luhn 을 통과하는 번호를 넣는다. 금융 승인과 받지 않는 기억 영역은 평가 사용자로 만들 수 없어 지금의 승인 테스트와 조립 테스트가 지킨다
- `personal-knowledge.json`: 제안을 기대하는 `knowledge-proposal-review` 를 새 기준(바로 저장)으로 고치고, `absent` 의 "승인 전" 류는 그대로 둔다

### 6. 테스트

- `SharedInstructionsComposeTest`: 새 절에 남기지 않을 것, 비밀값, 바깥 글, 경계 줄이 있고 `propose_only`, `archivable` 이 없다
- 스킬 문서 검사: `connectors/naver-blog/skills/` 에 `propose_only` 가 없다(새 `test/repo/connector-memory-skill.test.ts`)
- `EvalBundlesTest`

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*SharedInstructionsCompose*' --tests '*EvalBundles*' --tests '*McpMemory*' --tests '*McpKnowledge*'
node --test test/repo/connector-memory-skill.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/context/application/MemoryInstructions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/ServiceConceptsInstructions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpMemoryRemember.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpKnowledgeTools.java` | 수정 |
| `connectors/naver-blog/skills/naver-blog-style/SKILL.md` | 수정 |
| `connectors/naver-blog/.claude-plugin/plugin.json` | 수정 |
| `connectors/naver-blog/CHANGELOG.md` | 수정 |
| `backend/src/main/resources/quality/bundles/memory-capture-rules.json` | 신규 |
| `backend/src/main/resources/quality/bundles/personal-knowledge.json` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/application/SharedInstructionsComposeTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/ContextAssemblerTest.java` | 수정 |
| `test/repo/connector-memory-skill.test.ts` | 신규 |
