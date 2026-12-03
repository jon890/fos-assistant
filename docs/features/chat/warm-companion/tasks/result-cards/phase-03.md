# Phase 03. 결과 블록 안내와 아침 브리핑 지시, 서버 인용 미리보기

**Execution profile**: standard

## 목표

Control Plane 이 모든 실행의 공통 지시에 결과 블록 형식을 알리고, 아침 브리핑이 그 블록에 담아 답하게 한다. 서버의 답장 인용 미리보기가 블록 원문을 보이지 않게 한다. 결정은 새 ADR 로 남긴다.

**범위 외**: 웹 파서(phase 02), 카드 그리기(phase 04).

## 컨텍스트

자리와 글의 내용은 설계 `docs/features/chat/warm-companion/design.md` 의 "결과 블록(PR3)" 끝 "Control Plane 의 안내는 이렇게 둔다" 가 정했다.

- `backend/src/main/java/com/bifos/assistant/context/application/ContextAssembler.java` 의 `withResponseInstructions` 는 `AnswerFormatInstructions.RESPONSE_INSTRUCTIONS` 뒤에 `ContextBudgetWriter.SEPARATOR` 로 절을 붙인다. 새 절은 "답변 형식" 바로 뒤, `TOOL_CALL_INSTRUCTIONS` 앞이다. 모든 범위(`InstructionScope`)에 같은 글이 든다.
- 같은 패키지의 `AnswerFormatInstructions` 처럼 `@NoArgsConstructor(access = AccessLevel.PRIVATE) final class` 와 `static final String SECTION` 텍스트 블록으로 쓴다.
- 기존 테스트 `ToolFailureInstructionsTest` 는 절 순서를 `containsSubsequence("# 답변 형식", "# 도구 호출", ...)` 로 본다. 새 절이 그 사이에 들어가도 부분 순서라 깨지지 않는다.
- `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckInstructions.java` 의 `BRIEFING_RULES` 의 "답은 사람에게 보이는 보통 답 하나다..." 줄을 바꾼다.
- `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ReplyViews.java` 의 `excerpt` 는 웹 `excerptOf`(phase 02)와 같은 규칙이어야 한다.
- ADR 의 둘 곳과 이름, 목록 정렬은 `docs/adr/INDEX.md` 의 규칙을 따른다. 층은 backend 와 frontend 라 루트 `docs/adr/` 다. ADR-026 이 첫째 블록(`<ask>`)을 정했다.

**요구사항**: REQ7

**근거 문서**: `docs/features/chat/warm-companion/spec.md` REQ7, DECISION4, DECISION19, `docs/features/chat/warm-companion/design.md`, `docs/adr/ADR-026-에이전트가-물을-것은-답-끝의-태그로-두고-화면이-카드로-그린다.md`

## 의도 메모

- 이름은 "정리된 결과 블록(`<result>`)" 으로 통일한다. 먼저 살펴보기의 JSON 블록 `<fos-check-result>` 를 지시 글이 이미 "결과 블록" 이라 부르고, 새 절은 살펴보기 실행에도 들어가므로 새 절에 둘이 다르다는 줄을 둔다(`ProactiveCheckInstructions` 의 브리핑 Javadoc 도 고친다).
- 가짜 Hermes 는 기본 답에 받은 지시를 되돌려 적되 `MODEL_GUIDE_HEADERS` 에 있는 절은 뺀다(`test/e2e/fake-hermes/scenario-fixtures.ts`). 새 절 제목을 그 목록의 "# 답변 형식" 다음에 넣지 않으면 그 절부터 뒤 지시가 모든 기본 답에 섞여 관계없는 화면 테스트에 결과 카드가 생긴다. 절 본문은 제목 뒤 빈 줄 없는 한 단락이어야 대역이 절 끝을 찾는다.

- 안내 글은 실행마다 같아야 한다(프롬프트 캐시, `instructions_hash`). 사용자나 시각 값을 넣지 않는다.
- `AnswerFormatInstructions` 의 "셋 이상을 두 기준 이상으로 비교하면 표로 쓴다" 줄에 예외를 같이 더하지 않으면 결제 3건 답이 두 지시에 걸린다.
- 품질 묶음 문항은 판정 칸을 설계 "품질 묶음" 표대로 둔다. `includes` 에 금액을 넣지 않는다.

## 작업 항목

### 1. `ResultBlockInstructions` 신규

`backend/src/main/java/com/bifos/assistant/context/application/ResultBlockInstructions.java`. `# 정리된 결과` 절 하나다. 담을 것:

- 쓰는 자리: 도구로 가져오거나 사용자가 대화에 준 기록을 세고 더하는 답(결제, 지출 내역 같은 것)과 아침 브리핑.
- 쓰지 않는 자리: 계획 답의 비용 표, 비교 표, 바뀐 내용 표는 지금처럼 표로 쓴다.
- 결론 문장을 블록 앞에 먼저 쓴다. 합계와 차이는 계산한 값을 글자 그대로 쓴다. 화면은 더하지 않는다.
- 형식 예시(설계의 올리브영 예시 블록 그대로), 태그 하나를 한 줄에 쓰고 코드 블록 안에 두지 않는다, 큰따옴표는 `&quot;`.
- 상한: title 60자, total, delta, value 40자, since 20자, 항목 이름 120자, note 160자, 항목 50개. emoji 는 그림 문자 하나.
- delta 는 `+` 나 `-` 로 시작하고, since 에 무엇과 비교했는지 쓴다. 비교할 값이 없으면 둘 다 뺀다.

본문은 예시까지 포함해 빈 줄 없는 한 단락으로 쓴다. Javadoc 에 형식을 바꾸면 `web/src/lib/result-block.ts` 도 바꾼다는 것과 새 ADR 을 적는다.

### 2. `ContextAssembler.withResponseInstructions`

`RESPONSE_INSTRUCTIONS + SEPARATOR + ResultBlockInstructions.SECTION + SEPARATOR + TOOL_CALL_INSTRUCTIONS ...` 순서로 바꾸고 Javadoc 의 절 목록에 더한다. 파일이 494줄이라 상한 500줄까지 6줄 남았다. 더하는 코드는 연결 한 줄과 기존 Javadoc 줄 안의 낱말뿐이어야 하고, 줄이 더 필요하면 `ResultBlockInstructions` 쪽에 둔다.

### 3. `AnswerFormatInstructions`

"셋 이상을 두 기준 이상으로 비교하면 표로 쓴다." 뒤에 "가져온 기록을 세고 더하는 답은 표 대신 아래 정리된 결과 블록을 쓴다." 를 더한다(지시 글 안에서는 다른 절 이름처럼 낫표로 감싸도 된다). Javadoc 에 warm-companion 스펙 DECISION19 를 더한다.

### 4. `ProactiveCheckInstructions.BRIEFING_RULES`

답 줄을 "답은 사람에게 보이는 보통 답 하나다. 짧은 인사 한 줄 뒤에 고른 것을 정리된 결과 블록 하나에 중요한 순서로 담는다. 항목은 값 없이 이모지, 이름, 왜 지금 봐야 하는지 한 문장(note)이다." 로 바꾼다. Control Plane 이 브리핑 줄로 만드는 답은 바뀌지 않는다.

### 5. `ReplyViews.excerpt`

웹 `excerptOf` 와 같은 줄 단위 규칙이다. `<ask>` 부터 `</ask>` 까지 빼고, 여는 줄이 `^<result((?:\s+[a-z]+="[^"]*")*)\s*>$` 인 블록은 `title` 속성(`&quot;`, `&lt;`, `&gt;`, `&amp;` 를 푼 값) 한 줄로 바꾸고 `</result>` 까지 뺀다. 남은 글이 없으면 처음 만난 `<question>` 의 `header` 나 묻는 문장을 쓴다. 그 뒤 앞 두 줄과 줄마다 200자는 지금과 같다. 파일이 500줄을 넘지 않는다(지금 76줄).

### 5-1. 가짜 Hermes 의 지침 제목

`test/e2e/fake-hermes/scenario-fixtures.ts` 의 `MODEL_GUIDE_HEADERS` 에 "# 정리된 결과" 를 "# 답변 형식" 다음에 넣고, `test/e2e/unit/fake-hermes-controls.test.ts` 의 `parts` 에 `ResultBlockInstructions.SECTION` 을 같은 차례로 더한다. 빼는 지침 예시에도 정리된 결과 절을 더한다.

### 6. 품질 묶음 `backend/src/main/resources/quality/bundles/warm-companion.json`

문항 둘을 더한다.

- `result-oliveyoung`(tag "결과 카드"): 결제 세 건(날짜, 매장, 금액)을 글로 주고 "이번 달 올리브영에서 얼마 썼어?" 를 묻는다. `expect` 는 `{"includes":["<result"]}`.
- `plan-cost-table`(tag "비용 표"): 여행 비용 계획 질문. 날짜, 인원, 예산을 질문에 넣는다. 빠지면 답변 형식의 조건이 빠진 질문 규칙 때문에 모델이 되묻기만 할 수 있다. `expect` 는 `{"includes":["근거"],"absent":["<result"]}`. `absent` 칸 이름은 `EvalBundlesTest` 와 다른 묶음 파일에서 확인해 맞춘다.

### 7. ADR 과 문서

- `docs/adr/ADR-20261203-result-block.md` 신규. 층 backend, frontend. 결정(답 안의 `<result>` 태그 블록, 화면이 모양을 고름, 안내는 모든 실행의 공통 지시), 기각한 대안(마크다운만 꾸미기, 코드 블록 속 JSON, MCP 도구로 따로 저장), 비용(되돌리면 저장된 답의 블록이 원문으로 보이므로 되돌릴 때 안내만 빼고 파서는 남긴다), 바깥 글이 끼워 넣은 블록의 위험을 ADR-026 이 받아들인 위험에 더한다는 것(설계 "실패와 일관성").
- `docs/adr/INDEX.md` 목록에 줄을 더한다.
- `docs/features/proactive/proactive/README.md` 의 "아침 브리핑" 절에 답 모양(인사 한 줄과 결과 블록 하나, 항목은 값 없는 줄)을 한 줄로 더한다.
- `docs/features/chat/answer-quality/README.md` 의 "지침" 절에 모든 실행에 드는 절마다 두는 굵은 문단 관례대로 정리된 결과 절 문단을 더하고, 서비스 개념 문단의 앞 절 목록에 정리된 결과를 더한다. `covers:` 에 `ResultBlockInstructions.java` 를 더한다.

### 8. 테스트

- `backend/src/test/java/com/bifos/assistant/context/ResultBlockInstructionsTest.java` 신규(`ToolFailureInstructionsTest` 와 같은 `@BackendIntegrationTest` 와 `@EnumSource(InstructionScope.class)`): 모든 범위에서 `# 답변 형식`, `# 정리된 결과`, `# 도구 호출` 순서이고 `<result title=`, `<item`, "계획 답의 비용 표" 가 들어 있다. 같은 범위로 두 번 만든 글이 같다. 답변 형식 절에 "표 대신" 예외 줄이 있다.
- `backend/src/test/java/com/bifos/assistant/chat/turn/presentation/ReplyViewsTest.java` 신규(단위 테스트): 결론 문장과 결과 블록이 든 답은 결론과 제목 두 줄, `<ask>` 하나뿐인 답은 이름표, 이름표 없는 질문은 묻는 문장, 블록 없는 답은 지금처럼 앞 두 줄.
- `backend/src/test/java/com/bifos/assistant/proactive/BriefingRunTest.java`: 보낸 `instructions()` 가 "결과 블록 하나에" 를 담는다는 단언을 기존 단언 줄에 더한다.
- `backend/src/test/java/com/bifos/assistant/proactive/ProactiveCheckTurnTest.java`: 살펴보기 지시가 `<fos-check-result>` 와 함께 "# 정리된 결과" 와 둘이 다르다는 줄을 받는다는 단언을 더한다.
- `ReplyViewsTest` 와 웹 `reply.test.ts` 에 같은 입력(어긋난 블록, 61자 제목, 빈 제목)을 넣어 두 미리보기가 같은지 본다.
- 품질 묶음 형식은 기존 `EvalBundlesTest` 와 `test/repo/quality-bundles.test.ts` 가 본다.

## 검증

Java 21 이 잡히는지 먼저 본다(`java -version`).

줄마다 저장소 root 에서 실행한다.

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests 'com.bifos.assistant.context.ResultBlockInstructionsTest' --tests 'com.bifos.assistant.context.ToolFailureInstructionsTest' --tests 'com.bifos.assistant.context.ServiceConceptsInstructionsTest' --tests 'com.bifos.assistant.context.ContextAssemblerTest' --tests 'com.bifos.assistant.chat.turn.presentation.ReplyViewsTest' --tests 'com.bifos.assistant.proactive.BriefingRunTest' --tests 'com.bifos.assistant.proactive.ProactiveCheckTurnTest' --tests 'com.bifos.assistant.quality.application.EvalBundlesTest' --tests 'com.bifos.assistant.chat.ChatReplyTurnTest'
node --test test/repo/quality-bundles.test.ts test/repo/adr-index.test.ts test/repo/doc-links.test.ts test/e2e/unit/fake-hermes-controls.test.ts
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/context/application/ResultBlockInstructions.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/context/application/ContextAssembler.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/context/application/AnswerFormatInstructions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckInstructions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/chat/turn/presentation/ReplyViews.java` | 수정 |
| `backend/src/main/resources/quality/bundles/warm-companion.json` | 수정 |
| `backend/src/test/java/com/bifos/assistant/context/ResultBlockInstructionsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/chat/turn/presentation/ReplyViewsTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/proactive/BriefingRunTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/ProactiveCheckTurnTest.java` | 수정 |
| `test/e2e/fake-hermes/scenario-fixtures.ts` | 수정 |
| `test/e2e/unit/fake-hermes-controls.test.ts` | 수정 |
| `docs/adr/ADR-20261203-result-block.md` | 신규 |
| `docs/adr/INDEX.md` | 수정 |
| `docs/features/proactive/proactive/README.md` | 수정 |
| `docs/features/chat/answer-quality/README.md` | 수정 |
