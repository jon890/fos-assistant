# Phase 02. 이전 살펴보기를 사용자와 에이전트로 읽고, 제안은 기본 대화에, 결과는 요약 알림 줄로 남긴다

**Execution profile**: standard

## 목표

자리가 살펴보기마다 새로 생겨도 입력, 중복 판정, 매일 깨우기 건너뛰기, 제안 상한과 쿨다운이 지금처럼 동작하고, 기본 대화에는 답 전문 대신 요약 알림 줄 하나가 남는다.

**범위 외**: 웹과 응답 모양(phase 03).

## 컨텍스트

**요구사항**: REQ6

**근거 문서**: `docs/features/chat/history-removal/design.md` 의 "대화 번호 대신 사용자와 에이전트로 읽는 것(PR1)", "살펴보기 제안의 자리(PR1)", "기본 대화의 요약 알림 줄(PR1)", "매일 깨우기 건너뛰기(PR1)"

- 새 질의는 이미 있는 인덱스 `idx_proactive_check_user_agent_started (user_id, agent_id, started_at)` 와 `idx_proactive_check_unopened_report (user_id, agent_id, report_opened_at)` 를 쓴다. 인덱스 마이그레이션은 없다.
- 요약 줄은 옛 옮긴 줄 형식(`RoomLines.transferred`, 머리 `[옮긴 결과] `)을 그대로 쓴다. 웹이 접힌 줄과 답장 집기를 이미 그 형식으로 그린다(`web/src/lib/room.ts`). 첫 줄이 한 줄 요약이고 본문은 Control Plane 이 결과 블록으로 만든 짧은 Markdown 이다.

## 의도 메모

- 제안을 세는 열쇠는 "제안을 낸 실행의 에이전트" 이고, 살펴보기 제안만 센다. 실행 줄의 대화 목적이 점검 종류인지로 고른다(대화 줄은 purge 뒤에도 남는다). 아침 브리핑은 기본 대화에서 돌아 세지 않는다(지금과 같다).
- needs 설계가 요약 줄에 근거 needs 칸을 더할 수 있게 요약 줄 조립을 `CheckRoomSummary` 한 클래스에 모으고, 칸을 순서대로 더하는 목록 꼴로 만든다.

## 작업 항목

### 1. 이전 살펴보기 읽기 (`ProactiveCheckRepository`, `ProactiveCheckInput`, `ProactiveCheckResults`, `ProactiveCheckService.hasUnreadReport`)

| 읽는 곳 | 바꾼 뒤 질의 |
| --- | --- |
| 지난 살펴보기 | `findFirstByUserIdAndAgentIdAndStatusNotAndSkippedReasonIsNullAndTriggerInOrderByIdDesc(user, agent, RUNNING, {MANUAL, SCHEDULED})` |
| 기억 경계 `since` | `findFirstByUserIdAndAgentIdAndStatusAndTriggerInOrderByIdDesc(user, agent, SUCCEEDED, {MANUAL, SCHEDULED})` |
| 최근 보고에서 알린 것, `announcedSince` | `findByUserIdAndAgentIdAndReportIsNotNullAndStartedAtAfterAndTriggerInOrderByIdDesc(user, agent, after, {MANUAL, SCHEDULED, EVENT})` |
| 열지 않은 보고 | `existsByUserIdAndAgentIdAndReportIsNotNullAndReportOpenedAtIsNullAndTriggerIn(user, agent, {MANUAL, SCHEDULED})` |
| 그 뒤 사용자 메시지 | 기본 대화(`RoomConversations.find(user)`)의 사용자 메시지 수. 없으면 0개. 입력 문구를 "그 뒤 사용자가 기본 대화에 보낸 메시지" 로 바꾼다 |

쓰지 않게 된 대화 번호 질의는 지운다.

### 2. 제안의 자리 (`FollowUpSuggestions`, `FollowUpService`, `McpFollowUpTools`, `FollowUpRepository`)

- `FollowUpSuggestions.propose`: 실행의 대화가 점검 종류면 그 사용자의 기본 대화(`RoomConversations.findOrCreate`)를 넣는다. 만들 수 없으면 모두 `INVALID`.
- `McpFollowUpTools.save`: 같은 판단으로 기본 대화를 넣는다. 판단은 `FollowUpService.homeConversationOf(owner, conversationId)` 하나에 모은다.
- 상한(`openProposalCount`), 거절 쿨다운(두 길), 입력의 최근 제안(`recent`)은 부른 실행이 점검 종류 대화의 실행이면 "그 사용자, 같은 에이전트의 점검 종류 실행이 낸 줄" 로 센다. `FollowUpRepository` 에 `agent_execution`, `conversation` 을 연결하는 native 질의 셋을 더한다. 사람 대화의 제안은 지금 질의 그대로다.
- 결과 블록 제안의 대화 번호를 점검 자리로 남기는 길이 없는지 `FollowUpSuggestionPurge` 를 읽어 확인한다.

### 3. 요약 알림 줄 (`CheckRoomSummary`, `ProactiveCheckResults`, `ProactiveCheckRun`, `ProactiveCheckService`)

- `ProactiveCheckResults.answer` 가 답을 남기는 갈래에서 새로 알릴 발견 제목, 질문, 확인하지 못한 출처로 `CheckRoomSummary` 값을 만든다.
- 첫 줄: `"{에이전트}" 이 살펴봤어요` 뒤에 칸마다 ` · 확인해 보시는 게 좋겠어요: {첫 제목}{ 외 N건}`, ` · 물어볼 것 {N}개`, ` · 확인하지 못한 출처 {N}곳`. 제목은 한 줄로 합치고 40자에서 자른다.
- 본문: "확인해 보시면 좋을 것" 제목 최대 3개, "물어보고 싶은 것" 질문 전문 최대 3개, "확인하지 못한 출처" 이름 최대 3개. 모델 글은 `CheckAnswerRenderer.escape` 로 이스케이프한다. 본문 전체 1000자 상한.
- `ProactiveCheckService.finish` 의 `roomNotices.transfer(userId, transferLine(run), answer)` 를 `roomNotices.transfer(userId, summary.firstLine(), summary.body())` 로 바꾸고 `transferLine` 을 지운다.

### 4. 테스트

- `ProactiveCheckInputTest`: 앞 살펴보기가 알린 발견을 다음 살펴보기가 받고, 다른 에이전트와 아침 브리핑의 줄은 받지 않는다.
- `ProactiveCheckServiceTest`: 열지 않은 보고가 있으면 매일 깨우기를 건너뛰고 자리가 지운 것이다.
- `FollowUpSuggestionsMysqlTest`, `FollowUpServiceTest`: 두 길 모두 제안 줄의 대화가 기본 대화, 상한이 같은 에이전트의 살펴보기 제안만 센다.
- `CheckRoomSummaryTest`: 발견, 질문, 출처 각각에서 첫 줄과 본문, 이스케이프, 상한.
- 무소식과 실패 뒤에는 기본 대화에 줄이 0개(기존 `ProactiveCheckServiceTest` 사례 갱신).

## 검증

```bash
cd backend && ./gradlew test --tests '*ProactiveCheck*' --tests '*FollowUp*' --tests '*CheckRoomSummary*' --tests '*McpFollowUp*' --tests '*RoomNotices*'
```

## 변경 파일

| 파일 | 변경 |
|---|---|
| `backend/src/main/java/com/bifos/assistant/proactive/check/infra/ProactiveCheckRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckInput.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckResults.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckRun.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/ProactiveCheckService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/CheckRoomSummary.java` | 신규 |
| `backend/src/main/java/com/bifos/assistant/proactive/check/application/CheckAnswerRenderer.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/followup/application/FollowUpSuggestions.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/followup/application/FollowUpService.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/followup/infra/FollowUpRepository.java` | 수정 |
| `backend/src/main/java/com/bifos/assistant/mcp/application/McpFollowUpTools.java` | 수정 |
| `backend/src/test/java/com/bifos/assistant/proactive/check/application/CheckRoomSummaryTest.java` | 신규 |
