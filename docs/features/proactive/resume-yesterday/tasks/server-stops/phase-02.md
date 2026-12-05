# Phase 02. 브리핑 입력에 멈춘 일을 주고, 답의 맨 앞에 그 줄을 보장하고, 짚은 일을 적는다

**Execution profile**: standard

## 목표

`proactive` 가 `task` 에게서 받은 멈춘 일 목록으로 입력 구역과 지시를 더하고, 답을 저장하기 전에 결과 블록을 고쳐 멈춘 일 줄을 맨 앞에 두며, 답을 남긴 브리핑이면 `resume_items` 를 적는다.

**범위 외**: 멈춘 일을 모으는 일(phase 03, 04), 발화와 연결 없는 브리핑(phase 05).

## 컨텍스트

**요구사항**: REQ1, REQ3

**근거 문서**: `docs/features/proactive/resume-yesterday/design.md` 의 "브리핑 입력", "답 고치기", "짚은 일 기록", 설계 DECISION2, DECISION13

- 브리핑 입력은 `ProactiveCheckRun.briefingInput` 이 `BriefingInput.sections` 를 붙여 만든다. 지시는 `ProactiveCheckInstructions.briefing(BriefingContext)` 다
- 답은 `ProactiveCheckRun.answer` 가 브리핑이면 `ProactiveCheckResults.briefingAnswer` 를 부른다. 지금은 빈 답과 `[SILENT]` 를 플러그인 줄(참고 표시가 없는 것)로 채운다
- 줄 저장은 `ProactiveCheckRun.record` 가 하고, `ProactiveCheckService.finish` 가 turn 이 돌아온 뒤 부른다. 실패는 `recordFailure` 라 적지 않는다
- 코드로 확인한 것: 살펴보기 turn(브리핑 포함)은 답 조각을 화면에 흘리지 않는다(`ChatRunEvents.forward` 의 `check == null` 조건). 저장한 답만 보인다. 다시 만들기(`ChatTurnRouting.regenerableQuestion`)는 결과 전달 turn 만 빼므로, 브리핑 답 바로 앞이 답 없이 끝난 내 글이면 드물게 다시 만들어질 수 있다. PR1 은 저장한 첫 버전에 줄을 보장하는 것으로 충분하고, PR2 의 API 가 항목을 찾을 때 첫 버전을 본다고 `ProactiveCheckResults` 주석에 남긴다
- 해석은 앞 PR 의 `com.bifos.assistant.chat.reply.domain.AnswerBlocks` 를 쓴다(`blocks`, `parseResult`, `ITEM`, `attributes`, `escape`, `text`, `MAX_ITEMS`, `MAX_LABEL`, `MAX_NOTE`)
- 같은 패키지만 쓰는 정적 도우미는 package-private 으로 둔다(구조 규칙 "application 직하에는 빈만 둔다")

## 의도 메모

- 서버가 멈춘 일만 담은 카드를 늘 따로 두는 안은 기각했다(설계 DECISION2). 모델 블록이 틀렸거나 줄 목록 모양 블록이 없을 때만 새 블록을 만든다
- 값이 든 블록(영수증 모양)에는 넣지 않는다. PR2 의 단추가 없는 모양이라서다

## 작업 항목

### 1. `backend/src/main/java/com/bifos/assistant/proactive/check/application/dto/BriefingContext.java` 수정

`stops` 칸(`List<Stop>`)을 더한다. `Stop(String id, String name, String place, Instant stoppedAt, boolean defaultChat, List<String> keys, String lead, Long conversationId, String work)`. 지금 세 칸 생성자는 `stops` 를 비운 것으로 남기고 `withStops(List<Stop>)` 를 더한다. `EMPTY` 도 비운다.

### 2. `backend/src/main/java/com/bifos/assistant/proactive/check/application/BriefingInput.java` 수정

`sections` 에 시간대(`ZoneId`)를 받아 `stops` 가 있으면 "멈춘 일" 구역을 더한다. 줄은 `- r1 | 이름 후보: … | 멈춘 자리: … | 멈춘 때: 2026-12-04 15:02 (Asia/Seoul) | 기본 대화` 이고 구역 전체를 `ExternalData.wrap` 으로 감싼다(rule-57). `ProactiveCheckRun.briefingInput` 의 호출을 바꾼다.

### 3. `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckInstructions.java` 수정

`briefing` 이 `stops` 가 있을 때만 지시를 더한다: 멈춘 일은 사용자가 시킨 일이 사람을 기다리다 멈춘 것, 모두 결과 블록 맨 앞 항목으로 넣고 `resume` 속성에 받은 번호를 그대로 적기, 이름은 짧은 일 이름이고 note 는 무엇을 기다리다 멈췄는지 한 문장, 그 일을 대신 이어 하거나 그 일로 도구를 부르거나 맡기지 않기, 이 구역이 있으면 `[SILENT]` 로 답하지 않기.

### 4. `backend/src/main/java/com/bifos/assistant/proactive/check/application/BriefingStopLines.java` 신규

package-private `final class`, `static String apply(String output, List<Stop> stops, String pluginFallback)`. 설계 "답 고치기" 1~5:

1. 코드 블록 밖의 맞는 결과 블록(`AnswerBlocks.blocks`)을 찾는다
2. 그 블록들의 항목 줄에서 `resume` 을 읽는다. 입력 번호면 그 일의 줄로 쓰고 자리에서 뺀다(같은 번호 둘째 줄은 버린다). 모르는 번호면 속성만 지운다. 항목이 0개가 된 블록은 통째로 지운다
3. 남은 항목에 값 칸이 없는 첫 블록을 둘 블록으로 고르고 그 여는 줄 바로 뒤에 멈춘 일 줄을 입력 순서로 둔다. 모델 줄의 `value` 는 지운다. 모델 줄이 없으면 `<item emoji="⏸" note="<멈춘 자리>에서 멈췄어요" resume="r1">이름 후보</item>` 를 쓴다. 이름 120자, note 160자에서 코드 포인트로 자른다
4. 둘 블록이 없으면 제목 "멈춘 일" 의 새 블록을 모델 첫 줄 뒤(첫 줄이 블록이면 맨 앞)에 둔다. 답이 비었거나 `[SILENT]` 면 "어제 멈춘 일이 있어요." 와 그 블록, `pluginFallback` 이 있으면 그 글을 뒤에 붙인다
5. 둘 블록의 항목이 50개를 넘으면 멈춘 일이 아닌 뒤 항목을 뺀다. 속성 값과 정해 둔 줄의 이름(이름 후보)은 줄바꿈을 공백으로 바꾼 뒤 `AnswerBlocks.escape` 로 쓴다

### 5. `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckResults.java` 수정

`briefingAnswer` 가 `stops` 가 있으면 지금 규칙보다 먼저 `BriefingStopLines.apply(output, stops, fallback)` 로 답을 만들고 결과를 `FINDINGS` 로 둔다. 없으면 지금 그대로다.

### 6. `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckRun.java` 와 `ProactiveCheckService.java` 수정

- `Deps` 에 `TransactionTemplate transactions` 를 더하고 `ProactiveCheckService.deps()` 가 채운다. 이 파일은 길이 상한(500줄)까지 14줄 남아 이 한 줄만 더하고, 기록 로직은 `ProactiveCheckRun` 에 둔다
- `record(delegations)` 가 브리핑이고 멈춤 알림을 내지 않았고 결과가 `FINDINGS` 이고 `stops` 가 있으면 줄 저장과 같은 트랜잭션에서 `checks.recordResumeItems(check.id(), items)` 를 부른다. 항목은 `stops` 마다 `id`, `keys`, `lead`, `conversationId`, `work`, `stoppedAt` 을 옮기고 `resumedAt` 은 null, `released` 는 빈 목록이다

### 7. 이 phase 를 검증하는 테스트

#### `backend/src/test/java/com/bifos/assistant/proactive/check/application/BriefingStopLinesTest.java` 신규

`BriefingStopLines.apply` 의 표 테스트: 모델이 지킨 답은 그대로, 멈춘 일 줄이 뒤에 있음, 빠뜨림, 블록 없음, 코드 블록 안의 블록만 있음, 모르는 번호, 같은 번호 둘, 50개 넘음, 특수 문자(`&`, `"`, `<`), 멈춘 일 줄만 있던 블록이 비는 경우, 첫 블록이 값이 든 영수증 모양, 빈 답과 `[SILENT]` 에 플러그인 글. 고친 답을 `AnswerBlocks.blocks` 로 다시 읽어 첫 줄 목록 블록의 첫 항목들이 입력 순서의 멈춘 일인지 본다. `BriefingInput.sections` 가 멈춘 일 구역을 `<external-data>` 안에 넣는지도 함께 본다.

#### `test/fixtures/result-block.json` 수정

정해 둔 멈춘 일 줄(`emoji="⏸"`, `resume`, 이스케이프한 이름)이 든 블록 사례 하나를 더해 서버가 쓴 줄을 웹 `parseResult` 도 같게 읽는지 본다(웹 `result-block-fixture.test.ts` 가 함께 읽는다).

#### `backend/src/test/java/com/bifos/assistant/proactive/BriefingStopRecordTest.java` 신규

`BriefingRunTest` 틀(`EventWatchTestSupport`, 가짜 Hermes)로 `ProactiveCheckService.startBriefing` 에 `BriefingContext.EMPTY.withStops(...)` 를 넘긴다.
- 가짜 Hermes 가 멈춘 일을 빠뜨린 답을 내면 저장된 답의 첫 결과 블록 첫 항목이 그 일이고 브리핑 줄 `resume_items` 에 그 열쇠가 있다
- 가짜 Hermes 가 실패하면 `resume_items` 가 비어 있다

## 검증

```bash
(cd backend && ./gradlew test --tests 'com.bifos.assistant.proactive.check.application.BriefingStopLinesTest' --tests 'com.bifos.assistant.proactive.BriefingStopRecordTest' --tests 'com.bifos.assistant.proactive.BriefingRunTest' --tests 'com.bifos.assistant.chat.AnswerBlocksTest')
(cd web && node --test test/unit/result-block-fixture.test.ts)
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/dto/BriefingContext.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/BriefingInput.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckInstructions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/BriefingStopLines.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckResults.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckRun.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckService.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/check/application/BriefingStopLinesTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/proactive/BriefingStopRecordTest.java` | 신규 |
| `test/fixtures/result-block.json` | 수정 |
