# Phase 04. 살펴보기 결과 메시지를 만들어 기본 대화에 남긴다

**Execution profile**: standard

## 목표

살펴보기가 끝나면 회색 요약 줄 대신 결과 메시지를 기본 대화에 적는다. 줄은 설계의 "줄을 만드는 규칙" 대로 만들고, 다섯 칸이 모두 비면 적지 않는다.

**범위 외**: 승인 뒤 점검 자리에서 이어진 답(PR2). 화면은 phase 2 가 이미 그린다.

## 컨텍스트

**요구사항**: REQ2, REQ3, REQ5, REQ6, REQ7, REQ8, REQ9

**근거 문서**: `docs/features/proactive/check-result-message/design.md` 의 "결과 메시지를 남기는 때(PR1)", "출처 사실", "줄을 만드는 규칙", "할 일 제안 카드(PR1)", "승인 줄(PR1)"

- 지금은 `proactive/check/application/ProactiveCheckResults.answer` 가 `CheckRoomSummary` 를 만들고 `ProactiveCheckService.finish` 가 `RoomNotices.transfer` 로 적는다. 무소식과 예약 침묵이면 요약을 만들지 않는다.
- `ProactiveCheckService.runCheck` 의 `finally` 는 `finish` 뒤 `turns.close(handle)` 와 `spots.tryClose` 차례다. 결과 메시지는 잠금을 푼 뒤, 자리 정리 전에 적는다(설계 DECISION13).
- `ProactiveCheckService.java` 는 파일 길이 상한(500)에 닿아 있다. 결과 메시지를 만드는 일은 새 클래스로 둔다.
- 자세히 보기는 지금 점검 답의 렌더링(`CheckAnswerRenderer.render`)이다. 글 감싸기는 `CheckAnswerRenderer.escape` 다.

## 의도 메모

- `ProactiveCheckResults` 는 블록을 읽으면 재료(`CheckResultMaterial`: 새 발견의 제목, 원문 주소, 주제 키, 질문, 확인하지 못한 출처 글, 자세히 보기)를 늘 든다. 무소식과 예약 침묵 갈래도 재료를 든다. 그 두 갈래의 자세히 보기는 `renderer.render(block, judged)`(보고 없는 판)로 만들고, 판정 전에 돌아가는 무소식 갈래는 `judged` 를 `List.of()` 로 넘긴다. 점검 자리의 답, 무소식 알림 줄, 보고, 사건 알림 수 규칙은 바꾸지 않는다.
- 줄 만들기(`CheckResultLines`)는 저장소를 모르는 순수 함수로 두어 단위 테스트로 규칙을 본다. 사실 읽기와 쓰기(`CheckResultMessages`)는 그 밖에 둔다.
- 사실을 읽다 실패하면 그 사실 없이 만든다. 결과 메시지 전체를 버리지 않는다.
- 적는 조건은 하나다: turn 이 돌아왔고(`returned`), 멈춤 알림 줄을 내지 않았고, 브리핑이 아니며, 재료(`material`)가 null 이 아니다. 처음 채우기(`silentAnswer`)와 블록을 읽지 못한 실행은 재료가 없다.
- 모델 글의 길이 상한(공백을 한 칸으로 합친 뒤 코드 포인트 수): 발견 제목 80, 질문 120, 확인하지 못한 출처 글 80. 넘으면 상한 하나 앞에서 자르고 "…" 를 붙인다. 빈 제목은 "(제목 없음)".
- 결과 메시지는 잠금을 푼 뒤 같은 배경 작업에서 적힌다. 테스트는 잠금이 풀리기만 기다리지 말고 `TrackingBackgroundTasks.awaitIdle(WAIT_LIMIT)` 로 배경 작업이 끝나기를 기다린다(선례 `backend/src/test/java/com/bifos/assistant/chat/ResultDeliveryRetryUserLimitTest.java`).

## 작업 항목

### 1. 재료(`CheckResultMaterial`)와 `ProactiveCheckResults`

`summary` 칸과 `CheckRoomSummary` 를 지우고 `material` 을 둔다. `ProactiveCheckRun.summary()` 를 `material()` 로 바꾼다. `CheckRoomSummary.java` 와 `CheckRoomSummaryTest.java` 를 지운다.

### 2. 사실(`CheckResultFacts`)

재료와 사실은 값이라 구조 규칙(application 직하에는 빈만 둔다) 때문에 `proactive/check/application/dto/` 에 둔다.

성공한 플러그인(`connectorId`, 이름)의 처음 쓴 차례, 웹을 읽었는지, 실패만 한 플러그인, 웹이 읽은 주소, 사건 묶음(플러그인 id, 이름, 항목 이름, 새 항목 수, 입력 식별자), 제안 수, 기다리는 승인 수, 점검 자리의 공개 번호.

### 3. 줄 만들기(`CheckResultLines`)

설계 표의 차례(확인, 발견, 질문, 확인하지 못한 출처, 승인, 제안)와 규칙:

- 조사는 `KoreanParticles.attach` 로 붙인다(phase 3).
- 확인: 플러그인마다 "<이름>을 확인했어요", 웹 "웹을 확인했어요", 사건 "<이름> 새 <항목> N건을 확인했어요" 를 맨 앞. 셋을 넘으면 앞 두 줄과 "그 밖에 N곳을 확인했어요". 실패 줄에 든 플러그인은 뺀다(사건 줄은 그대로).
- 발견: 새 발견 3건까지, 제목은 공백을 합치고 상한에서 자른 평문, 원문 링크는 판정을 통과한 주소만. 아이콘은 사건 식별자, 웹 주소, 일반 차례. 넘으면 "외 N건".
- 질문: 3개까지, 넘으면 "외 N개".
- 확인하지 못한 출처: 실패만 한 플러그인 줄, 블록 글에 후보 플러그인 이름이 꼭 하나 든 줄, 나머지 경고 줄(링크 없음). 사건 플러그인이 잡히면 "<이름>의 일부를 확인하지 못했어요". 3줄까지, 넘으면 "외 N곳" 이고 `detail` 끝에 "확인하지 못한 출처 전체" 절을 더한다.
- 승인: "승인을 기다리는 일 N건" 과 `{kind: APPROVAL, conversationId}` 링크.
- 제안: "할 일 N건을 제안했어요".
- 남길지: 새 발견, 질문, 확인하지 못한 출처, 제안, 승인 다섯 칸이 모두 비면 빈 값.

### 4. 쓰기(`CheckResultMessages`)

`write(ProactiveCheckRun run, Long conversationId)`: 사실을 모으고(phase 3 의 조회들, `ConnectorToolNames`), 줄을 만들고, 에이전트 이름표(`code`, `name`, `icon`, `color`)와 `rootExecutionId`, `detail` 로 `RoomResult` 를 만들어 `RoomNotices.result` 로 적는다.

### 5. `ProactiveCheckService`

`finish` 에서 요약 줄을 적는 부분과 `agentName` 을 지운다. `runCheck` 의 `finally` 에서 `turns.close` 뒤, 위 "적는 조건" 을 채우면 `CheckResultMessages.write` 를 부르고 그다음 `spots.tryClose` 한다. 파일 길이 500 을 넘지 않게 한다.

### 6. 테스트

- `backend/src/test/java/com/bifos/assistant/proactive/check/application/CheckResultLinesTest.java`(단위): 셋을 넘는 곳, 실패 뒤 성공, 블록 글과 실패 호출의 겹침, 이름이 둘 든 출처 글, 발견 아이콘 차례, 사건 줄, 발견 4건, 질문 4개, 다섯 칸이 빈 경우, 모델 글의 Markdown 링크와 주소가 평문으로만 남는 것.
- `backend/src/test/java/com/bifos/assistant/proactive/CheckResultMessageTest.java`(통합, 가짜 Hermes 사건과 카탈로그 대역): Gmail 도구 성공 결과의 확인 줄과 플러그인 아이콘 정보, 웹 읽기 줄, 도구 없는 결과에 확인 줄 없음, 네이버 쇼핑 도구 실패 줄과 연결 화면 링크, 플러그인과 이어지지 않는 출처 글의 경고 줄, 제안 2건 줄과 `rootExecutionId`, 제안만 1건 낸 무소식 결과도 남음, 이미 알린 발견만 다시 본 단추 살펴보기는 기본 대화에 0건이고 "마지막 살펴보기" 시각은 갱신, 쓰기 허용 살펴보기의 승인 1건 줄.
- `ProactiveCheckTurnTest.transfersAnswerToRoomOnce`: 결과 메시지 머리와 JSON 을 본다. 실행 도우미와 `tearDown` 이 배경 작업을 기다린다.
- `CareerDailyPilotTest`, `ProactiveCheckStartTest`: 기본 대화 줄과 점검 자리 정리를 단언하기 전에 배경 작업을 기다린다. 요약 줄 기대값을 결과 메시지로 바꾼다.
- `EventWatchPollerTest`: 사건 실행의 결과 메시지 확인 줄에 사건 묶음의 플러그인 id 가 있다(phase 3 에서 옮김).
- `CheckResultMessageTest` 에 사람의 turn 뒤에 끼어든 결과 메시지가 다시 생성과 질문 묶음에서 빠지는 사례(`RoomLines.interjected`)를 하나 둔다.

## 검증

```bash
cd backend && HEAVY_SLOTS=2 orch slot heavy -- ./gradlew test --tests '*CheckResultLinesTest' --tests '*CheckResultMessageTest' --tests '*ProactiveCheckTurnTest' --tests '*ProactiveCheckEndTest' --tests '*ProactiveSuggestionStoreTest' --tests '*BriefingRunTest' --tests '*KnowledgeSeedRunnerTest' --tests '*CareerDailyPilotTest' --tests '*ProactiveCheckStartTest'
node scripts/checks/check-file-length.mjs
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/CheckRoomSummary.java` | 삭제 |
| `backend/src/test/java/com/bifos/assistant/proactive/check/application/CheckRoomSummaryTest.java` | 삭제 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/dto/CheckResultMaterial.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/dto/CheckResultFacts.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/CheckResultLines.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/CheckResultMessages.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckResults.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckRun.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckService.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/check/application/CheckResultLinesTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/proactive/CheckResultMessageTest.java` | 신규 |
| `backend/src/test/java/com/bifos/assistant/proactive/ProactiveCheckTurnTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/CareerDailyPilotTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/ProactiveCheckStartTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/EventWatchPollerTest.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/ProactiveTestSupport.java` | 수정 |
